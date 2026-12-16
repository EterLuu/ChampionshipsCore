package ink.ziip.championshipscore.games.frostbiteconquest.model;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot;

import java.util.*;
import java.util.function.Consumer;

/** The round clock uses elapsed server ticks, including at the last reinforcement boundary. */
public final class ConquestRound {
    public record Timing(int seal, int core, int fast, int limit, int overtime) {
        public Timing(GamesConfigSnapshot.FrostbiteConquestRules rules, int seconds) {
            this(
                    rules.sealSeconds() * 20,
                    rules.coreSeconds() * 20,
                    rules.fastSeconds() * 20,
                    seconds * 20,
                    rules.overtimeSeconds() * 20);
        }

        public double borderRadius(double start, int tick) {
            if (tick >= limit) return Math.min(10, start);
            if (tick <= seal) return start;
            int pivot = Math.clamp(fast, seal, limit);
            double progress =
                    (Math.clamp(tick - seal, 0, pivot - seal) + 2.0 * Math.max(0, tick - pivot))
                            / (pivot - seal + 2.0 * (limit - pivot));
            return start + (Math.min(10, start) - start) * progress;
        }
    }

    private static final GamesConfigSnapshot.FrostbiteConquestRules DEFAULT_RULES =
            GamesConfig.defaults().frostbiteConquest().rules();
    private static final Timing DEFAULTS =
            new Timing(DEFAULT_RULES, DEFAULT_RULES.roundLimitSeconds());
    public final Timing timing;
    public static final int HYPOTHERMIA_TICKS = 100;
    private static final int RESPAWN_HEAT_TICKS = 80, THAW_HEAT_TICKS = 20;

    public enum State {
        ACTIVE,
        FROZEN,
        QUEUED,
        OUT
    }

    public static final class Seat {
        public final int team;
        private State state = State.ACTIVE;
        private int coldDeadline, protectionUntil, itemHeatUntil;
        private boolean connected, finalReturnUsed;
        private int returns;

        public int returns() {
            return returns;
        }

        Seat(int team) {
            this.team = team;
        }

        public State state() {
            return state;
        }

        public boolean cooling() {
            return coldDeadline != 0;
        }

        public int coldRemaining(int now) {
            return Math.max(0, coldDeadline - now);
        }

        private void startCooling(int tick) {
            if (!cooling()) coldDeadline = tick + HYPOTHERMIA_TICKS;
        }

        public boolean heated(int now) {
            return connected
                    && state == State.ACTIVE
                    && (now < protectionUntil || now < itemHeatUntil);
        }

        public boolean canCapture(int now) {
            return canAct(now) && now >= itemHeatUntil;
        }

        public boolean canAct(int now) {
            return connected && state == State.ACTIVE;
        }
    }

    public record Control(int team, int rate) {}

    private final Map<UUID, Seat> roster = new LinkedHashMap<>();
    private final int[] scores, starts;
    private final boolean[] outer = new boolean[8], halls = new boolean[4], sides = new boolean[4];
    private int finishAt = Integer.MAX_VALUE;
    private boolean overtime;

    public ConquestRound(List<List<UUID>> teams, List<Integer> teamIds) {
        this(teams, teamIds, DEFAULTS);
    }

    public ConquestRound(List<List<UUID>> teams, List<Integer> teamIds, Timing timing) {
        this.timing = timing;
        int n = teams.size();
        if (n < 2 || n > 16) throw new IllegalArgumentException("2–16 teams required");
        scores = new int[n];
        starts = new int[n];
        for (int t = 0; t < n; t++) {
            if (teams.get(t).isEmpty() || teams.get(t).size() > 4)
                throw new IllegalArgumentException("1–4 players per team required");
            for (UUID id : teams.get(t))
                if (roster.put(Objects.requireNonNull(id), new Seat(t)) != null)
                    throw new IllegalArgumentException("Duplicate player");
        }
        boolean[] used = new boolean[16];
        for (int i = 0; i < n; i++) {
            int pad = Math.floorMod(teamIds.get(i) - 1, 16);
            while (used[pad]) pad = (pad + 1) % 16;
            used[pad] = true;
            starts[i] = pad;
            int sector = pad / 2;
            outer[sector] = outer[(sector + 1) % 8] = true;
            halls[sector / 2] = true;
            sides[sector / 2] = true;
        }
    }

    public Seat seat(UUID id) {
        return roster.get(id);
    }

    public int start(int team) {
        return starts[team];
    }

    public int score(int team) {
        return scores[team];
    }

    public boolean overtime() {
        return overtime;
    }

    public int remaining(int tick) {
        return Math.max(
                0,
                (Math.min(finishAt, overtime ? timing.limit() + timing.overtime() : timing.limit())
                                - tick
                                + 19)
                        / 20);
    }

    // A death already consumed a return. Losing the connection during its presentation
    // must not consume another one or move the heat deadline.
    public void connectDuringRespawn(UUID id, boolean online) {
        seat(id).connected = online;
    }

    public void connect(UUID id, boolean online, int tick) {
        Seat s = seat(id);
        s.connected = online;
        if (!online) s.coldDeadline = 0;
        if (online && s.state == State.QUEUED) respawn(s, tick);
        if (!online && s.state != State.OUT && s.state != State.QUEUED) {
            if (tick >= timing.seal() && s.finalReturnUsed) s.state = State.OUT;
            else s.state = State.QUEUED;
        }
    }

    public void freeze(UUID id, int tick) {
        Seat s = seat(id);
        if (s.canAct(tick) && !s.heated(tick)) {
            s.state = State.FROZEN;
            s.startCooling(tick);
        }
    }

    public void warm(UUID id, int until) {
        Seat seat = seat(id);
        if (seat.connected && seat.state == State.ACTIVE) {
            seat.itemHeatUntil = until;
            seat.coldDeadline = 0;
        }
    }

    public void updateExposure(UUID id, boolean outside, int tick) {
        Seat s = seat(id);
        if (s.canAct(tick)) {
            if (outside && !s.heated(tick)) s.startCooling(tick);
            else s.coldDeadline = 0;
        }
    }

    public boolean rescue(UUID id, int tick) {
        Seat s = seat(id);
        if (!s.connected || !s.cooling() || tick >= s.coldDeadline) return false;
        s.state = State.ACTIVE;
        s.coldDeadline = 0;
        s.protectionUntil = tick + THAW_HEAT_TICKS;
        return true;
    }

    public void forfeit(UUID id) {
        var s = seat(id);
        s.state = State.OUT;
        s.coldDeadline = 0;
    }

    public void lose(UUID id, int tick) {
        Seat s = seat(id);
        if (s.state == State.ACTIVE || s.state == State.FROZEN) respawn(s, tick);
    }

    private void respawn(Seat s, int tick) {
        s.coldDeadline = 0;
        if (tick >= timing.seal() && s.finalReturnUsed) {
            s.state = State.OUT;
            return;
        }
        if (tick >= timing.seal()) s.finalReturnUsed = true;
        s.state = State.ACTIVE;
        s.returns++;
        s.itemHeatUntil = 0;
        s.protectionUntil = tick + RESPAWN_HEAT_TICKS;
    }

    public void advance(int tick) {
        advance(tick, ignored -> {});
    }

    /** Reports each expired cold deadline once, after updating its seat. */
    public void advance(int tick, Consumer<UUID> onColdLoss) {
        int aliveTeams = 0;
        for (var entry : roster.entrySet()) {
            Seat s = entry.getValue();
            if (s.cooling() && tick >= s.coldDeadline) {
                respawn(s, tick);
                onColdLoss.accept(entry.getKey());
            }
            if (s.connected && s.state != State.OUT) aliveTeams |= 1 << s.team;
        }
        if (tick >= timing.seal()) {
            int alive = Integer.bitCount(aliveTeams);
            if (alive <= 1) finishAt = Math.min(finishAt, tick + (alive == 0 ? 0 : 200));
            else finishAt = Integer.MAX_VALUE;
        }
    }

    public static double borderRadius(double start, int tick) {
        return DEFAULTS.borderRadius(start, tick);
    }

    public static int radius(int site) {
        return site < 8 ? 4 : site == 12 ? 7 : 5;
    }

    public boolean mobile(int team) {
        return roster.values().stream()
                .anyMatch(s -> s.team == team && s.connected && s.state == State.ACTIVE);
    }

    public boolean open(int point, int tick) {
        if (point < 8) return tick < timing.seal() && outer[point];
        if (point == 12) return tick >= timing.core();
        return tick >= timing.core() ? sides[point - 8] : tick >= timing.seal() && halls[point - 8];
    }

    public Control capture(int point, int[] counts, int tick) {
        int first = 0, second = 0, leader = -1;
        for (int t = 0; t < counts.length; t++) {
            int value = counts[t];
            if (value > first) {
                second = first;
                first = value;
                leader = t;
            } else second = Math.max(second, value);
        }
        int margin = Math.min(2, first - second);
        if (margin == 0 || !open(point, tick)) return new Control(-1, 0);
        boolean side = tick >= timing.core() && point != 12;
        int rate = side ? 1 : margin * (point == 12 ? 2 : 1);
        boolean halfRate = side && scores.length > 8;
        if (!halfRate || (tick / 20) % 2 == 0) scores[leader] += rate;
        return new Control(leader, rate);
    }

    public boolean finished(int tick) {
        if (tick >= finishAt || tick >= timing.limit() + timing.overtime()) return true;
        if (tick < timing.limit()) return false;
        int best = Arrays.stream(scores).max().orElseThrow();
        if (Arrays.stream(scores).filter(s -> s == best).count() == 1) return true;
        overtime =
                roster.values().stream()
                        .anyMatch(
                                s -> s.connected && s.state != State.OUT && scores[s.team] == best);
        return !overtime;
    }
}
