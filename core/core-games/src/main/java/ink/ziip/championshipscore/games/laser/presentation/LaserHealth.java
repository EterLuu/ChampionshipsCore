package ink.ziip.championshipscore.games.laser.presentation;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;

import ink.ziip.championshipscore.core.game.event.EventScope;

import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityRegainHealthEvent;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** Mirrors the combat pool on the XP bar and hearts. Only the game decides eliminations. */
public final class LaserHealth {
    private static final int HEALTH_INDEX = 9;
    private static final double FULL = 100.0;
    private final Set<Player> wounded = Collections.newSetFromMap(new IdentityHashMap<>());

    public void bind(EventScope events) {
        events.on(
                EntityRegainHealthEvent.class,
                EventPriority.HIGHEST,
                true,
                event -> {
                    if (wounded.contains(event.getEntity())) event.setCancelled(true);
                });
    }

    public void sync(Player player, double health) {
        double hp = Math.clamp(health, 0.0, FULL);
        player.setLevel((int) Math.ceil(hp));
        player.setExp((float) (hp / FULL));
        if (hp < FULL) wounded.add(player);
        else wounded.remove(player);
        mirror(player, hp / FULL);
    }

    public void clear(Player player) {
        if (wounded.remove(player)) mirror(player, 1.0);
    }

    public void clear() {
        for (Player player : wounded) {
            if (player.isOnline()) mirror(player, 1.0);
        }
        wounded.clear();
    }

    private static void mirror(Player player, double fraction) {
        double current = player.getHealth();
        if (current <= 0 || player.isDead()) return;
        var attribute = player.getAttribute(Attribute.MAX_HEALTH);
        double max = attribute == null ? 20.0 : attribute.getValue();
        if (max <= 0) return;
        // Paper stores health as a float. Keep at least half a heart even during the respawn wait.
        float target = (float) Math.min(max, Math.max(1.0, max * fraction));
        if (target <= 0 || !Float.isFinite(target) || current == target) return;
        if (target < current) {
            // LocalPlayer.hurtTo starts camera shake on a decrease. Set the same visible value
            // through metadata first, before the normal health packet reaches this connection.
            float visible =
                    player.isHealthScaled()
                            ? (float) (target * player.getHealthScale() / max)
                            : target;
            PacketEvents.getAPI()
                    .getPlayerManager()
                    .sendPacket(
                            player,
                            new WrapperPlayServerEntityMetadata(
                                    player.getEntityId(),
                                    List.of(
                                            new EntityData<>(
                                                    HEALTH_INDEX,
                                                    EntityDataTypes.FLOAT,
                                                    visible))));
        }
        player.setHealth(target);
    }
}
