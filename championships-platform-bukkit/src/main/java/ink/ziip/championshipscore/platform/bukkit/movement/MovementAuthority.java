package ink.ziip.championshipscore.platform.bukkit.movement;

import static ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority.ExemptionKind.*;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

import java.util.EnumMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * One instance per plugin. Issue movement on the player's owning thread. Packet and check listeners
 * may read the published UUID deadlines from any thread, including on Folia.
 */
public final class MovementAuthority implements Listener, AutoCloseable {
    public enum ExemptionKind {
        MOVEMENT,
        VELOCITY,
        FLIGHT,
        RIPTIDE,
        JUMP,
        ELYTRA,
        TIMER,
        INVALID,
        TELEPORT,
        STEP
    }

    private static final long TICK_NANOS = 50_000_000L;
    private final LongSupplier clock;
    private final ConcurrentHashMap<UUID, EnumMap<ExemptionKind, Long>> windows =
            new ConcurrentHashMap<>();
    private volatile boolean closed;
    private VulcanExemptionBridge bridge;

    public MovementAuthority() {
        this(System::nanoTime);
    }

    MovementAuthority(LongSupplier clock) {
        this.clock = clock;
    }

    public void register(Plugin plugin) {
        if (closed || bridge != null)
            throw new IllegalStateException("Movement authority already registered or closed");
        var manager = plugin.getServer().getPluginManager();
        manager.registerEvents(this, plugin);
        bridge = new VulcanExemptionBridge(this, plugin.getLogger());
        bridge.register(manager, plugin);
    }

    public void applyImpulse(Player player, Vector velocity, int graceTicks) {
        setVelocity(player, velocity, graceTicks);
    }

    public void setVelocity(Player player, Vector velocity, int graceTicks) {
        grant(player, graceTicks, MOVEMENT, VELOCITY, FLIGHT);
        player.setVelocity(velocity);
    }

    /** A pad launch combines a jump, an impulse and temporary flight in one window. */
    public void launch(Player player, Vector velocity, int graceTicks) {
        grant(player, graceTicks, MOVEMENT, VELOCITY, JUMP, ELYTRA, FLIGHT, TIMER, INVALID);
        player.setVelocity(velocity);
    }

    public void knockback(Player player, double strength, double x, double z, int graceTicks) {
        grant(player, graceTicks, MOVEMENT, VELOCITY, FLIGHT);
        player.knockback(strength, x, z);
    }

    public void triggerRiptideBoost(Player player, Vector velocity, int graceTicks) {
        notifyRiptide(player, graceTicks);
        player.setRiptiding(false);
        player.setRiptiding(true);
        player.setVelocity(velocity);
    }

    /** Vanilla is already starting the spin. Do not toggle the flag inside PlayerRiptideEvent. */
    public void applyRiptideVelocity(Player player, Vector velocity, int graceTicks) {
        notifyRiptide(player, graceTicks);
        player.setVelocity(velocity);
    }

    private void notifyRiptide(Player player, int graceTicks) {
        grant(player, graceTicks, RIPTIDE, MOVEMENT, VELOCITY, FLIGHT, JUMP);
    }

    public void notifySpeedBoost(Player player, int graceTicks) {
        grant(player, graceTicks, MOVEMENT);
    }

    public void notifyJumpBoost(Player player, int graceTicks) {
        grant(player, graceTicks, MOVEMENT, JUMP, FLIGHT);
    }

    public void grantTemporaryFlightExemption(Player player, int graceTicks) {
        grant(player, graceTicks, ELYTRA, FLIGHT, TIMER, INVALID);
    }

    public void notifyServerTeleport(Player player, int graceTicks) {
        grant(player, graceTicks, TELEPORT, STEP, JUMP, INVALID);
    }

    // Observe accepted plugin teleports here, including async stage changes and arena rescues.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.PLUGIN) {
            notifyServerTeleport(event.getPlayer(), 10);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        notifyServerTeleport(event.getPlayer(), 10);
    }

    private void grant(Player player, int ticks, ExemptionKind... kinds) {
        if (ticks <= 0 || closed) return;
        windows.compute(
                player.getUniqueId(),
                (id, previous) -> {
                    if (closed) return null;
                    long now = clock.getAsLong();
                    long duration = ticks * TICK_NANOS;
                    // Never mutate a snapshot visible to asynchronous readers or shorten an older
                    // grant.
                    var next =
                            previous == null
                                    ? new EnumMap<ExemptionKind, Long>(ExemptionKind.class)
                                    : previous.clone();
                    for (var kind : kinds) {
                        if (next.getOrDefault(kind, now) - now < duration)
                            next.put(kind, now + duration);
                    }
                    return next;
                });
    }

    public boolean isExempt(UUID playerId, ExemptionKind kind) {
        var deadlines = windows.get(playerId);
        if (closed || deadlines == null) return false;
        Long deadline = deadlines.get(kind);
        return deadline != null && deadline - clock.getAsLong() > 0;
    }

    public void clear(UUID playerId) {
        windows.remove(playerId);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        clear(event.getPlayer().getUniqueId());
    }

    @Override
    public void close() {
        closed = true;
        windows.clear();
        if (bridge != null) {
            HandlerList.unregisterAll(bridge);
            HandlerList.unregisterAll(this);
            bridge = null;
        }
    }
}
