package ink.ziip.championshipscore.games.frosthunter.runtime;

import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.FrostHunterRules;

import java.util.*;
import java.util.random.RandomGenerator;

/**
 * Clock edges within PROGRESS. Time overrides change deadlines, never the monotonic combat tick.
 */
final class HuntTimeline {
    enum Phase {
        PEACE,
        HUNT,
        OVERTIME,
        END
    }

    private final FrostHunterRules rules;
    private final int huntSeconds;
    private Phase phase = Phase.PEACE;
    private long tick, start, deadline;
    private long recheck = -1;

    HuntTimeline(FrostHunterRules rules, int huntSeconds) {
        this.rules = rules;
        this.huntSeconds = huntSeconds;
        deadline = 20L * rules.peaceSeconds();
    }

    Phase phase() {
        return phase;
    }

    long tick() {
        return tick;
    }

    void advance() {
        tick++;
    }

    long elapsed() {
        return tick - start;
    }

    int remaining() {
        return (int) Math.max(0, Math.ceilDiv(deadline - tick, 20L));
    }

    void synchronize(int seconds) {
        if (seconds != remaining()) deadline = tick + 20L * seconds;
    }

    int duration() {
        return switch (phase) {
            case PEACE -> rules.peaceSeconds();
            case HUNT -> huntSeconds;
            case OVERTIME -> rules.overtimeSeconds();
            case END -> 0;
        };
    }

    void checkCompletion(int teams) {
        if (phase == Phase.PEACE || phase == Phase.END) return;
        if (teams > 1) recheck = -1;
        else if (recheck < 0) recheck = tick + 20;
    }

    boolean transition(int teams) {
        checkCompletion(teams);
        if (phase == Phase.END) return false;
        if (recheck >= 0 && tick >= recheck) phase = Phase.END;
        else if (tick < deadline) return false;
        else if (phase == Phase.PEACE) phase = Phase.HUNT;
        else if (phase == Phase.OVERTIME) phase = Phase.END;
        else if (teams > 1) phase = Phase.OVERTIME;
        else return false;
        start = tick;
        deadline = tick + duration() * 20L;
        return true;
    }

    static Map<Integer, Integer> seating(
            Collection<Integer> teams, int spawns, RandomGenerator random) {
        var order = new ArrayList<>(teams);
        Collections.shuffle(order, random);
        var result = new LinkedHashMap<Integer, Integer>();
        for (int i = 0; i < order.size(); i++) result.put(order.get(i), i * spawns / order.size());
        return result;
    }
}
