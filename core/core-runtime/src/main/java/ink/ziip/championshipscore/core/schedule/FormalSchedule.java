package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;

/** Operations owned by a formal game's existing schedule and lifecycle. */
public interface FormalSchedule {
    int getSubRound();

    default int getTotalRounds() {
        var current = selection();
        return current == null ? 0 : current.rounds().size();
    }

    void track(BaseGameInstance instance);

    void load();

    void unload();

    /** Returns whether the schedule accepted the start and remains enabled. */
    boolean startGame(EventStartSelection selection);

    @org.jetbrains.annotations.Nullable
    EventStartSelection selection();

    boolean isEnabled();

    boolean hasNextRound();

    default boolean usesMap(String name) {
        var current = selection();
        return isEnabled() && current != null && current.usesMap(name);
    }

    void endSchedule();

    default String startFailureReason() {
        return null;
    }
}
