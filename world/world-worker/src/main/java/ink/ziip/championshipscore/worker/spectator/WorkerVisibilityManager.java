package ink.ziip.championshipscore.worker.spectator;

import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.worker.session.WorkerMatchRegistry;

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
public final class WorkerVisibilityManager implements Listener {
    private volatile boolean closed;
    private final Plugin plugin;
    private final WorkerMatchRegistry registry;
    private final PlatformScheduler scheduler;
    private final SpectatorProtocolGateway packets;
    private final AtomicBoolean queued = new AtomicBoolean();

    public WorkerVisibilityManager(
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

    public void reconcile() {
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
                                var session = registry.session(id);
                                boolean deployed =
                                        session != null
                                                && registry.byWorld(viewer.getWorld().getUID())
                                                        == session;
                                boolean participant = registry.isPlaying(id);
                                boolean watching = spectator(id);
                                for (UUID target : ids) {
                                    if (!id.equals(target))
                                        packets.setVisible(
                                                id,
                                                target,
                                                deployed
                                                        && session == registry.session(target)
                                                        && allows(
                                                                participant,
                                                                watching,
                                                                spectator(target)));
                                }
                            });
                });
    }

    private boolean spectator(UUID id) {
        return registry.isSpectator(id) || packets.nativeSpectator(id);
    }

    public void close(PlatformScheduler cleanupScheduler) {
        closed = true;
        HandlerList.unregisterAll(this);
        packets.close(cleanupScheduler);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent event) {
        reconcile();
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
                || SpectatorStateService.isSpectatorMode(event.getNewGameMode())) return;
        Player player = event.getPlayer();
        var session = registry.session(player.getUniqueId());
        UUID id = player.getUniqueId();
        if (session == null || !session.isSpectator(id)) return;
        var role = session.participant(id);
        scheduler.runEntity(
                player,
                () -> {
                    if (!closed
                            && registry.session(id) == session
                            && role != null
                            && session.currentSpectator(role)
                            && session.connected(player, role))
                        session.spectators().applySpectatorState(player);
                });
    }
}
