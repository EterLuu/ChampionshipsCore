package ink.ziip.championshipscore.platform.bukkit.player;

import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;

import java.util.Objects;

/** Scheduler-neutral atomic player-state operations shared by Core and workers. */
public final class PlayerStateService {
    private static final org.bukkit.NamespacedKey MATCH_STATE =
            org.bukkit.NamespacedKey.fromString("championshipscore:transient_match_state");

    private PlayerStateService() {}

    public static void markMatchState(Player player) {
        var data = player.getPersistentDataContainer();
        if (data != null)
            data.set(MATCH_STATE, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
    }

    public static boolean hasMatchState(Player player) {
        var data = player.getPersistentDataContainer();
        return data != null
                && data.has(MATCH_STATE, org.bukkit.persistence.PersistentDataType.BYTE);
    }

    public static void restored(Player player) {
        var data = player.getPersistentDataContainer();
        if (data != null) data.remove(MATCH_STATE);
    }

    // Paper 26.3 split the old flag getter into a stored flag and a damage query.
    // Resolve once per implementation so the pinned 171 API remains usable too.
    private static final ClassValue<java.util.Optional<java.lang.reflect.Method>> MARKED =
            new ClassValue<>() {
                @Override
                protected java.util.Optional<java.lang.reflect.Method> computeValue(Class<?> type) {
                    try {
                        return java.util.Optional.of(type.getMethod("isMarkedInvulnerable"));
                    } catch (NoSuchMethodException earlierApi) {
                        return java.util.Optional.empty();
                    }
                }
            };

    public static boolean markedInvulnerable(Player player) {
        var getter = MARKED.get(player.getClass());
        if (getter.isEmpty()) return player.isInvulnerable();
        try {
            return (boolean) getter.get().invoke(player);
        } catch (ReflectiveOperationException failed) {
            throw new IllegalStateException("Cannot read stored invulnerability", failed);
        }
    }

    public static boolean needsRespawn(Player player) {
        return player.isDead() || player.getHealth() <= 0;
    }

    /** Owner thread only. Folia can still be placing the new body when respawn returns. */
    public static boolean revive(Player player, SpectatorProtocolGateway packets) {
        if (!needsRespawn(player)) return true;
        if (!connected(player)) return false;
        player.spigot().respawn();
        if (!connected(player) || needsRespawn(player)) return false;
        if (packets != null) packets.recache(player);
        return true;
    }

    public static boolean connected(Player player) {
        return player.isOnline() && player.getServer().getPlayer(player.getUniqueId()) == player;
    }

    public static void resetMovement(Player player) {
        if (player.isInsideVehicle()) player.leaveVehicle();
        if (player.isGliding()) player.setGliding(false);
        player.setFreezeTicks(0);
        SpectatorStateService.resetFlags(player);
    }

    public static void clearEffects(Player player) {
        Objects.requireNonNull(player, "player");
        for (PotionEffect effect : player.getActivePotionEffects())
            player.removePotionEffect(effect.getType());
    }

    public static void resetExperience(Player player) {
        Objects.requireNonNull(player, "player");
        player.setExp(0F);
        player.setLevel(0);
        player.setTotalExperience(0);
    }

    /** Restores ordinary game vitals without exceeding a player's current maximum health. */
    public static void resetVitals(Player player) {
        Objects.requireNonNull(player, "player");
        AttributeInstance maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
        player.setHealth(
                Math.min(20.0, maxHealth == null ? player.getHealth() : maxHealth.getValue()));
        player.setFoodLevel(20);
        clearHazards(player);
    }

    public static void clearHazards(Player player) {
        Objects.requireNonNull(player, "player");
        player.setFireTicks(0);
        player.setFallDistance(0F);
    }

    public static void disableFlight(Player player) {
        Objects.requireNonNull(player, "player");
        player.setFlying(false);
        player.setAllowFlight(false);
    }
}
