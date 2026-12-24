package ink.ziip.championshipscore.games.parkourwarrior.runtime;

import ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckpoint;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWFinalCheckPointTypeEnum;

import org.bukkit.Location;

import java.util.*;

/** A runner lives from preparation to permanent exit or arena release, across connections. */
final class ParkourRunner {
    private final Map<PKWCheckpoint, Integer> progress = new HashMap<>();
    private final Map<PKWCheckpoint, Integer> highest = new HashMap<>();

    boolean firstClear(PKWCheckpoint checkpoint, int index) {
        if (index <= highest.getOrDefault(checkpoint, -1)) return false;
        highest.put(checkpoint, index);
        return true;
    }

    private volatile ParkourTally tally = ParkourTally.EMPTY;
    private PKWCheckpoint current;
    private volatile PKWCheckpoint finish;
    private Location spawn;
    private boolean eliminated;

    boolean eliminated() {
        return eliminated;
    }

    boolean terminal() {
        return eliminated || finished();
    }

    boolean eliminate() {
        if (terminal()) return false;
        eliminated = true;
        return true;
    }

    ParkourRunner(Location start) {
        spawn = start;
    }

    PKWCheckpoint current() {
        return current;
    }

    Location spawn() {
        return spawn;
    }

    ParkourTally tally() {
        return tally;
    }

    boolean finished() {
        return finish != null;
    }

    Integer reached(PKWCheckpoint checkpoint) {
        return progress.get(checkpoint);
    }

    void enter(PKWCheckpoint checkpoint, Location start) {
        current = checkpoint;
        advance(-1, start);
    }

    void advance(int index, Location destination) {
        if (terminal()) return;
        progress.put(current, index);
        spawn = destination;
        tally = ParkourTally.count(progress);
    }

    void returnToBranch(boolean abandon) {
        spawn = current.getSpawn();
        if (abandon) current = null;
    }

    boolean finish(PKWCheckpoint checkpoint) {
        if (terminal()) return false;
        finish = checkpoint;
        return true;
    }

    double dailyMultiplier(boolean timedOut) {
        if (!finished()) return timedOut ? 0.5D : 1D;
        return dailyFinalPointMultiplier(finish.getFinalCheckPointType());
    }

    static double dailyFinalPointMultiplier(PKWFinalCheckPointTypeEnum difficulty) {
        return switch (difficulty) {
            case normal -> 1.5D;
            case hard -> 2.5D;
            case none, easy -> 1D;
            case null -> 1D;
        };
    }
}
