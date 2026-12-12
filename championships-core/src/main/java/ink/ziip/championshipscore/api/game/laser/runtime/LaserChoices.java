package ink.ziip.championshipscore.api.game.laser.runtime;

import ink.ziip.championshipscore.api.game.laser.model.LaserGun;
import ink.ziip.championshipscore.api.game.start.GameExecutionContext;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Shared by all pairings of one formal event. Slot-local lives and menus never enter this map. */
public final class LaserChoices {
    private final Map<UUID, LaserGun> choices = new HashMap<>();

    public static boolean showInitialMenu(GameExecutionContext context) {
        return !context.formalEvent() || context.roundNumber() == 1;
    }

    public LaserGun selected(UUID player) {
        return choices.getOrDefault(player, LaserGun.RIFLE);
    }

    public void remove(UUID player) {
        choices.remove(player);
    }

    public void select(UUID player, LaserGun choice) {
        choices.put(player, choice);
    }
}
