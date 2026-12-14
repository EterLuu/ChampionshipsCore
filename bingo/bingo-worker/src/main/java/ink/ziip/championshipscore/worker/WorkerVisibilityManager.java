package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Role policy only. The gateway owns connection replacement and native mode snapshots. */
final class WorkerVisibilityManager implements Listener {
    private volatile boolean closed;
    private final Plugin plugin;
    private final WorkerMatchRegistry registry;
    private final PlatformScheduler scheduler;
    private final SpectatorProtocolGateway packets;
    private final AtomicBoolean queued = new AtomicBoolean();

    WorkerVisibilityManager(
            Plugin plugin, WorkerMatchRegistry registry, SpectatorProtocolGateway packets) {
        this.plugin = plugin;
        this.registry = registry;
        this.packets = packets;
        scheduler = new PlatformScheduler(plugin);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        reconcile();
    }

    static boolean allows(boolean participant, boolean viewerSpectator, boolean targetSpectator) {
        return viewerSpectator || !participant || !targetSpectator;
    }

    void reconcile() {
        if (closed || !plugin.isEnabled() || !queued.compareAndSet(false, true)) return;
        scheduler.runGlobal(
                () -> {
                    queued.set(false);
                    if (closed) return;
                    packets.forEachViewer(
                            (viewer, ids) -> {
                                if (closed) return;
                                packets.refreshSpectatorScope(viewer);
                                UUID id = viewer.getUniqueId();
                                boolean participant = registry.isPlaying(id);
                                boolean watching = spectator(id);
                                for (UUID target : ids) {
                                    if (!id.equals(target))
                                        packets.setVisible(
                                                id,
                                                target,
                                                allows(participant, watching, spectator(target)));
                                }
                            });
                });
    }

    private boolean spectator(UUID id) {
        return registry.isSpectator(id) || packets.nativeSpectator(id);
    }

    void close(PlatformScheduler cleanupScheduler) {
        closed = true;
        HandlerList.unregisterAll(this);
        packets.close(cleanupScheduler);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        reconcile();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMode(PlayerGameModeChangeEvent event) {
        reconcile();
        if (closed
                || !plugin.isEnabled()
                || event.getNewGameMode() == org.bukkit.GameMode.SPECTATOR) return;
        Player player = event.getPlayer();
        var session = registry.activeSession();
        UUID id = player.getUniqueId();
        if (session == null || !session.isSpectator(id)) return;
        var role = session.participant(id);
        scheduler.runEntity(
                player,
                () -> {
                    if (!closed
                            && registry.activeSession() == session
                            && role != null
                            && session.currentSpectator(role)
                            && session.connected(player, role))
                        session.spectators().applySpectatorState(player);
                });
    }
}
