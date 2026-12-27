package ink.ziip.championshipscore.games.frostbite.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.start.StartAllocation;

import java.util.*;

/** One round's authoritative roster, freeze attribution and kill ledger; server tick time only. */
public final class FrostbiteRound {
    public record Seat(int team, int arena) {}

    public record Freeze(UUID attacker, int until) {}

    private final Map<UUID, Seat> seats;
    private final Map<UUID, Freeze> frozen = new HashMap<>();
    private final Map<UUID, Integer> heat = new HashMap<>();
    private final Map<UUID, Integer> kills = new HashMap<>();
    private final Set<UUID> disconnected = new HashSet<>();
    private final Set<UUID> departed = new HashSet<>();

    public FrostbiteRound(List<List<UUID>> teams, int round) {
        this(
                teams,
                round,
                List.of(0, 1, 2, 3)
                        .subList(0, Math.max(1, StartAllocation.contestedArenas(teams, 4))));
    }

    public FrostbiteRound(List<List<UUID>> teams, int round, List<Integer> selectedArenas) {
        if (selectedArenas.isEmpty()
                || selectedArenas.stream().anyMatch(index -> index < 0 || index >= 4)
                || new HashSet<>(selectedArenas).size() != selectedArenas.size()) {
            throw new IllegalArgumentException(
                    MessageConfig.logText("logs.games.FrostbiteShowdown.round.invalid-arenas"));
        }
        if (teams.size() < 2 || teams.size() > 16 || round < 0 || round > 3)
            throw new IllegalArgumentException(
                    MessageConfig.logText(
                            "logs.games.FrostbiteShowdown.round.invalid-team-count-or-round"));
        Map<UUID, Seat> result = new LinkedHashMap<>();
        for (int team = 0; team < teams.size(); team++) {
            var members = teams.get(team).stream().sorted().toList();
            if (members.isEmpty() || members.size() > 4)
                throw new IllegalArgumentException(
                        MessageConfig.logText(
                                "logs.games.FrostbiteShowdown.round.invalid-team-size"));
            for (int member = 0; member < members.size(); member++) {
                UUID id = Objects.requireNonNull(members.get(member));
                // GF(4) yields every opposing pairing once over four rounds for four teams.
                int position = member ^ multiply(team % 4, round);
                // Rotate the surplus seat between teams when the field does not divide four.
                if (4 % selectedArenas.size() != 0) position += team;
                int arena = selectedArenas.get(position % selectedArenas.size());
                if (result.put(id, new Seat(team, arena)) != null)
                    throw new IllegalArgumentException(
                            MessageConfig.logText(
                                    "logs.games.FrostbiteShowdown.round.duplicate-player"));
            }
        }
        if (teams.stream().anyMatch(team -> team.size() != 4)) {
            int count = StartAllocation.contestedArenas(teams, selectedArenas.size());
            if (count < selectedArenas.size())
                throw new IllegalArgumentException("Not enough opponents for selected arenas");
            var ordered =
                    teams.stream()
                            .map(
                                    team -> {
                                        var members =
                                                new ArrayList<>(team.stream().sorted().toList());
                                        Collections.rotate(members, round);
                                        return (List<UUID>) members;
                                    })
                            .toList();
            var spread = StartAllocation.spread(ordered, selectedArenas);
            result.replaceAll((id, seat) -> new Seat(seat.team(), spread.get(id)));
        }
        seats = Collections.unmodifiableMap(result);
    }

    static int multiply(int a, int b) {
        int result = 0;
        for (; b != 0; b >>= 1) {
            if ((b & 1) != 0) result ^= a;
            a <<= 1;
            if ((a & 4) != 0) a ^= 7;
        }
        return result;
    }

    public Map<UUID, Seat> seats() {
        return seats;
    }

    public boolean active(UUID id) {
        return seats.containsKey(id) && !departed.contains(id) && !disconnected.contains(id);
    }

    public boolean enemies(UUID a, UUID b) {
        return active(a)
                && active(b)
                && seats.get(a).arena == seats.get(b).arena
                && seats.get(a).team != seats.get(b).team;
    }

    public boolean canAct(UUID id) {
        return active(id) && !frozen.containsKey(id);
    }

    public boolean heated(UUID id, int tick) {
        return heat.getOrDefault(id, 0) > tick;
    }

    public Freeze freezeState(UUID id) {
        return frozen.get(id);
    }

    public boolean freeze(UUID attacker, UUID victim, int tick, int duration) {
        if (!active(attacker)
                || !enemies(attacker, victim)
                || !canAct(victim)
                || heated(victim, tick)) return false;
        frozen.put(victim, new Freeze(attacker, tick + duration));
        return true;
    }

    public void selfFreeze(UUID id, int tick, int duration) {
        if (canAct(id)) frozen.put(id, new Freeze(null, tick + duration));
    }

    public boolean thaw(UUID id) {
        return frozen.remove(id) != null;
    }

    public void heat(UUID id, int until) {
        heat.put(id, until);
    }

    public List<UUID> expired(int tick) {
        return frozen.entrySet().stream()
                .filter(e -> e.getValue().until <= tick)
                .map(Map.Entry::getKey)
                .toList();
    }

    /** Removes attribution before awarding, making duplicate expiry/death callbacks harmless. */
    public UUID die(UUID victim) {
        Freeze state = frozen.remove(victim);
        heat.remove(victim);
        UUID killer = state == null ? null : state.attacker;
        if (killer != null && seats.containsKey(killer) && !killer.equals(victim))
            kills.merge(killer, 1, Integer::sum);
        return killer;
    }

    public UUID instantKill(UUID attacker, UUID victim, int tick) {
        if (!canAct(attacker) || !enemies(attacker, victim) || heated(victim, tick)) return null;
        frozen.put(victim, new Freeze(attacker, tick));
        return die(victim);
    }

    public UUID leave(UUID id) {
        UUID killer = die(id);
        disconnected.remove(id);
        departed.add(id);
        return killer;
    }

    /** Temporarily suspends combat admission while retaining this round's seat and kill ledger. */
    public UUID disconnect(UUID id) {
        if (!active(id)) return null;
        UUID killer = frozen.containsKey(id) ? die(id) : null;
        disconnected.add(id);
        return killer;
    }

    public boolean reconnect(UUID id) {
        if (!seats.containsKey(id) || departed.contains(id)) return false;
        disconnected.remove(id);
        return true;
    }

    public int kills(UUID id) {
        return kills.getOrDefault(id, 0);
    }

    public Map<UUID, Integer> kills() {
        return Map.copyOf(kills);
    }

    /**
     * Per-player rewards for this round's team kill totals; ties share a rank and skip occupied
     * places.
     */
    public Map<UUID, Integer> rankingRewards(List<Integer> pointsPerRank) {
        Map<Integer, Integer> teamKills = new TreeMap<>();
        seats.forEach((id, seat) -> teamKills.merge(seat.team(), kills(id), Integer::sum));
        var ranking = new ArrayList<>(teamKills.entrySet());
        ranking.sort(Map.Entry.<Integer, Integer>comparingByValue().reversed());

        Map<Integer, Integer> rewards = new HashMap<>();
        int rank = 0;
        int previousKills = -1;
        for (int index = 0; index < ranking.size(); index++) {
            var team = ranking.get(index);
            if (team.getValue() != previousKills) rank = index;
            previousKills = team.getValue();
            rewards.put(team.getKey(), rank < pointsPerRank.size() ? pointsPerRank.get(rank) : 0);
        }
        Map<UUID, Integer> playerRewards = new HashMap<>();
        seats.forEach((id, seat) -> playerRewards.put(id, rewards.get(seat.team())));
        return Map.copyOf(playerRewards);
    }
}
