package ink.ziip.championshipscore.games.world.execution.control;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldMatch;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldSlot;
import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerRoute;

import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;

public final class WorldPlayerRoutes {
    private final RuntimePlugin plugin;
    private final Map<UUID, RemoteWorldMatch> matches;
    private final PlatformScheduler scheduler;
    private final Supplier<PluginMessagePlayerRouter> router;
    private final String workerServer;
    private final BooleanSupplier shutdown;

    public WorldPlayerRoutes(
            RuntimePlugin plugin,
            Map<UUID, RemoteWorldMatch> matches,
            PlatformScheduler scheduler,
            Supplier<PluginMessagePlayerRouter> router,
            String workerServer,
            BooleanSupplier shutdown) {
        this.plugin = plugin;
        this.matches = matches;
        this.scheduler = scheduler;
        this.router = router;
        this.workerServer = workerServer;
        this.shutdown = shutdown;
    }

    public void routeReconnect(Player player, RemoteWorldSlot<?> instance) {
        RemoteWorldMatch match = matches.get(instance.matchId());
        var current = router.get();
        if (match == null
                || match.instance() != instance
                || !match.canReconnect()
                || current == null) {
            instance.recovery().clearForTransfer(player);
            return;
        }
        UUID id = player.getUniqueId();
        var role = match.roleOf(id);
        if (role == null) return;
        // A second route for a paced seat would hit the proxy's "already connecting" rejection.
        if (role == ParticipantRole.PLAYER && match.claimReconnect(id)) return;
        var admission =
                role == ParticipantRole.SPECTATOR
                        ? plugin.getGameManager()
                                .getSpectatorManager()
                                .captureExternalAdmission(id, instance)
                        : (java.util.function.BooleanSupplier)
                                () -> plugin.getGameManager().getBasePlayerArea(id) == instance;
        if (!match.state().terminal() && match.isDynamicSpectator(id)) {
            addSpectator(player, instance);
            return;
        }
        // AuthMe's proxy login notification can follow the backend LoginEvent. An immediate
        // Connect is silently refused by the proxy. Bind the deferred route to this connection.
        scheduler.runEntityLater(
                player,
                () -> {
                    if (shutdown.getAsBoolean()
                            || router.get() != current
                            || plugin.getServer().getPlayer(id) != player) return;
                    current.route(
                            new PlayerRoute(
                                    id,
                                    match.manifest().matchId(),
                                    match.manifest().epoch(),
                                    workerServer,
                                    role,
                                    System.currentTimeMillis() + 120_000L),
                            () ->
                                    !shutdown.getAsBoolean()
                                            && router.get() == current
                                            && matches.get(instance.matchId()) == match
                                            && match.canReconnect()
                                            && match.roleOf(id) == role
                                            && match.admittedForTransfer(id, role)
                                            && admission.getAsBoolean());
                },
                10L);
    }

    public void addSpectator(Player player, RemoteWorldSlot<?> instance) {
        RemoteWorldMatch match = matches.get(instance.matchId());
        if (match == null || match.instance() != instance || match.state().terminal()) {
            plugin.getGameManager()
                    .getSpectatorManager()
                    .routes()
                    .clear(player.getUniqueId(), instance);
            return;
        }
        double points =
                match.manifest().runMode().formalEvent()
                        ? plugin.getRankManager().getPlayerPoints(player.getUniqueId())
                        : 0D;
        UUID id = player.getUniqueId();
        var admission =
                plugin.getGameManager()
                        .getSpectatorManager()
                        .captureExternalAdmission(id, instance);
        match.addSpectator(
                        id,
                        player.getName(),
                        points,
                        () ->
                                plugin.getServer().getPlayer(id) == player
                                        && admission.getAsBoolean())
                .whenComplete(
                        (accepted, failure) -> {
                            if (Boolean.TRUE.equals(accepted)
                                    || shutdown.getAsBoolean()
                                    || !plugin.isEnabled()) return;
                            if (failure != null)
                                plugin.getLogger()
                                        .log(
                                                Level.WARNING,
                                                "Unable to add remote world spectator",
                                                failure);
                            scheduler.runGlobal(
                                    () -> {
                                        if (matches.get(instance.matchId()) != match
                                                || !admission.getAsBoolean()
                                                || plugin.getServer().getPlayer(id) != player)
                                            return;
                                        plugin.getGameManager()
                                                .getSpectatorManager()
                                                .routes()
                                                .clear(id, instance);
                                        removeSpectator(id, instance);
                                    });
                        });
    }

    public void removeSpectator(UUID playerId, RemoteWorldSlot<?> instance) {
        RemoteWorldMatch match = matches.get(instance.matchId());
        if (match == null || match.instance() != instance) return;
        match.removeSpectator(playerId)
                .exceptionally(
                        failure -> {
                            plugin.getLogger()
                                    .log(
                                            Level.WARNING,
                                            "Unable to remove remote world spectator " + playerId,
                                            failure);
                            return false;
                        });
    }
}
