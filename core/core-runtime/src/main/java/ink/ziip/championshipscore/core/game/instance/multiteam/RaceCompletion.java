package ink.ziip.championshipscore.core.game.instance.multiteam;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Bukkit;

import java.util.Collection;
import java.util.UUID;
import java.util.function.Predicate;

/** A finish and a permanent departure can both leave the last required runner over the line. */
public final class RaceCompletion {
    private RaceCompletion() {}

    public static boolean ready(ArenaSlot<?> area, Predicate<UUID> finished) {
        if (area.isDisposed() || area.getGameStageEnum() != GameStageEnum.PROGRESS) return false;
        boolean daily = area.getRunMode() == GameRunMode.DAILY;
        return allFinished(
                area.getParticipantUniqueIds(),
                id -> !daily || Bukkit.getPlayer(id) != null,
                finished);
    }

    /** An empty or fully disconnected DAILY roster follows abandonment, never normal settlement. */
    static boolean allFinished(
            Collection<UUID> roster, Predicate<UUID> required, Predicate<UUID> finished) {
        boolean any = false;
        for (UUID id : roster) {
            if (!required.test(id)) continue;
            any = true;
            if (!finished.test(id)) return false;
        }
        return any;
    }
}
