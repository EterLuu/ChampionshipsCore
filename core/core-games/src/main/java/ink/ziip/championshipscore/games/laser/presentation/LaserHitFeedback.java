package ink.ziip.championshipscore.games.laser.presentation;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;

import org.bukkit.entity.Player;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** One combat session's client-only frost overlays, tied to the affected connections. */
public final class LaserHitFeedback {
    private static final int FROZEN_TICKS_INDEX = 7;
    private static final int FADE_TICKS = 20;
    private final Map<Player, Integer> remaining = new IdentityHashMap<>();

    public void hit(Player victim, boolean bullet) {
        if (!bullet) {
            victim.playHurtAnimation(0F);
            return;
        }
        remaining.put(victim, FADE_TICKS);
        show(victim, FADE_TICKS);
    }

    public void tick() {
        if (remaining.isEmpty()) return;
        var entries = remaining.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            Player player = entry.getKey();
            int left = entry.getValue() - 1;
            boolean online = player.isOnline();
            if (online) show(player, left);
            if (left == 0 || !online) entries.remove();
            else entry.setValue(left);
        }
    }

    public void clear(Player player) {
        if (remaining.remove(player) != null && player.isOnline()) show(player, 0);
    }

    public void clear() {
        for (Player player : remaining.keySet()) if (player.isOnline()) show(player, 0);
        remaining.clear();
    }

    private static void show(Player player, int left) {
        int overlay = Math.round(player.getMaxFreezeTicks() * left / (2f * FADE_TICKS));
        int ticks = Math.max(player.getFreezeTicks(), overlay);
        PacketEvents.getAPI()
                .getPlayerManager()
                .sendPacket(
                        player,
                        new WrapperPlayServerEntityMetadata(
                                player.getEntityId(),
                                List.of(
                                        new EntityData<>(
                                                FROZEN_TICKS_INDEX, EntityDataTypes.INT, ticks))));
    }
}
