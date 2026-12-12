package ink.ziip.championshipscore.api.game.laserbox.runtime;

import ink.ziip.championshipscore.api.game.laser.model.LaserGun;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Shared by all pairings of one formal event. Slot-local lives and menus never enter this map. */
public final class LaserBoxChoices {
    private final Map<UUID, LaserGun> choices = new HashMap<>();

    LaserGun selected(UUID player) {
        return choices.getOrDefault(player, LaserGun.RIFLE);
    }

    void select(UUID player, LaserGun choice) {
        choices.put(player, choice);
    }
}
