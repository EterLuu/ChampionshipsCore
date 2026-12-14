package ink.ziip.championshipscore.api.game.decarnival.runtime;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** One deadline per death. Offline time counts, and only that death may resume the player. */
final class DragonRespawns {
    record Cooldown(UUID player, long readyAt) {
        int secondsLeft(long now) {
            return (int) Math.ceilDiv(Math.max(0L, readyAt - now), 1000L);
        }

        long ticksLeft(long now) {
            return Math.ceilDiv(Math.max(0L, readyAt - now), 50L);
        }
    }

    private final Map<UUID, Integer> deaths = new HashMap<>();
    private final Map<UUID, Cooldown> pending = new HashMap<>();

    Cooldown begin(UUID id, long now) {
        int seconds = Math.min(6, deaths.merge(id, 1, Integer::sum)) * 5;
        var cooldown = new Cooldown(id, now + seconds * 1000L);
        pending.put(id, cooldown);
        return cooldown;
    }

    Cooldown pending(UUID id) {
        return pending.get(id);
    }

    boolean consume(Cooldown cooldown, long now) {
        if (cooldown != pending.get(cooldown.player()) || now < cooldown.readyAt()) return false;
        pending.remove(cooldown.player());
        return true;
    }

    void clear() {
        pending.clear();
        deaths.clear();
    }
}
