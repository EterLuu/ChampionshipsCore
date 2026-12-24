package ink.ziip.championshipscore.core.game.manager;

import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spatial.LobbyReturnLocations;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.UUID;
import java.util.logging.Level;

public class GameManagerHandler extends BaseListener {

    protected GameManagerHandler(RuntimePlugin plugin) {
        super(plugin);
    }

    // Avoids spamming the log when the lobby location is misconfigured (e.g. an unloaded world).
    private boolean lobbyBrokenWarned = false;

    private boolean lobbyAvailable() {
        return CCConfig.lobbyLocation() != null && CCConfig.lobbyLocation().getWorld() != null;
    }

    private void warnLobbyUnavailable() {
        if (lobbyBrokenWarned) return;
        lobbyBrokenWarned = true;
        plugin.getLogger()
                .log(
                        Level.SEVERE,
                        LogText.formatModuleLog(
                                "GameManager",
                                MessageConfig.logText("logs.games.common.lobby.tag"),
                                MessageConfig.logText(
                                        "logs.games.common.lobby.world-unavailable")));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        UUID uuid = player.getUniqueId();
        if (plugin.getGameManager().getSpectatorManager().isExcludedFromGameplay(uuid)) return;
        var games = plugin.getGameManager();
        var held = games.getNextRoundHoldArea(uuid);
        if (held != null) {
            held.recovery().onDeath(event, true);
            return;
        }
        var area = games.getBasePlayerArea(uuid);
        if (area != null) {
            if (!area.recovery().onDeath(event, false)) area.handlePlayerDeath(event);
            return;
        }
        // SpectatorManager restores the existing session after respawn.
        if (plugin.getGameManager().getPlayerSpectatorStatus(uuid) != null) return;

        plugin.getServer()
                .getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (!inLobby(player)) return;
                            player.spigot().respawn();
                            if (!inLobby(player)) return;
                            if (!lobbyAvailable()) {
                                warnLobbyUnavailable();
                                return;
                            }
                            player.teleport(
                                    TeleportPositions.getScatteredLobbyLocation(
                                            CCConfig.lobbyLocation(), player));
                            plugin.getServer()
                                    .getScheduler()
                                    .runTask(
                                            plugin,
                                            () -> {
                                                if (inLobby(player))
                                                    player.setGameMode(GameMode.ADVENTURE);
                                            });
                        });
    }

    private boolean inLobby(Player player) {
        var id = player.getUniqueId();
        if (!plugin.isLoaded() || !player.isOnline() || plugin.getServer().getPlayer(id) != player)
            return false;
        var games = plugin.getGameManager();
        return !games.hasGameAssignment(id)
                && !plugin.getPrepareSessionManager().isEditing(id)
                && !games.getSpectatorManager().isExcludedFromGameplay(id);
    }

    void initializeOnlinePlayer(Player player) {
        UUID uuid = player.getUniqueId();
        if (plugin.getGameManager().restoreNextRoundHold(player)) {
            return;
        }
        ArenaSlot<?> external = plugin.getGameManager().getPlayerSpectatorStatus(uuid);
        if (external != null) {
            var spectators = plugin.getGameManager().getSpectatorManager();
            spectators.prepareExternal(player);
            if (!spectators.routes().held(uuid, external)) external.handleSpectatorJoin(player);
            return;
        }
        ArenaSlot<?> baseArea = plugin.getGameManager().getBasePlayerArea(uuid);
        if (baseArea != null) {
            plugin.getGameManager().getSpectatorManager().beforeParticipantJoin(player, baseArea);
            if (!baseArea.recovery().rejoin(player)) baseArea.handlePlayerJoin(player);
            // Rejoin may restore an elimination or an outstanding respawn cooldown.
            if (plugin.getGameManager().getBasePlayerArea(uuid) == baseArea) {
                baseArea.publishTestState(player);
            }
            return;
        }
        // Native /gamemode spectator is not a match admission or a normal lobby return.
        if (SpectatorStateService.isSpectatorMode(player.getGameMode())) return;

        // No current match owns the player. Drop stale items and effects from a previous run.
        player.getInventory().clear();
        PlayerStateService.clearEffects(player);
        // A world worker may have routed the player before its entity-scheduled spectator cleanup
        // ran.  The lobby is the authoritative fallback, so never carry flight permission across
        // a server transfer even when the remote side lost that race.
        PlayerStateService.disableFlight(player);
        player.setInvulnerable(false);
        player.setCollidable(true);
        player.setNoPhysics(false);
        player.setAffectsSpawning(true);
        player.setCanPickupItems(true);
        player.setSleepingIgnored(false);

        if (!lobbyAvailable()) {
            warnLobbyUnavailable();
        } else {
            plugin.getServer()
                    .getScheduler()
                    .runTask(
                            plugin,
                            () -> {
                                if (!inLobby(player) || !lobbyAvailable()) return;
                                player.teleport(
                                        LobbyReturnLocations.resolve(
                                                player, CCConfig.lobbyLocation()));
                            });
        }
        // The lobby is always adventure, including reconnects that already spawned in its world.
        player.setGameMode(GameMode.ADVENTURE);
    }

    /**
     * Returns untracked lobby players before the void can kill them. Game instances own their own
     * fall handling.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onLobbyFall(PlayerMoveEvent event) {
        if (!positionChanged(event)) return;
        Player moving = event.getPlayer();
        if (plugin.getGameManager().isWaitingForNextRound(moving.getUniqueId())) {
            if (!(event instanceof PlayerTeleportEvent)
                    && moving.getWorld() != null
                    && event.getTo().getY() < moving.getWorld().getMinHeight()) {
                var held = plugin.getGameManager().getNextRoundHoldArea(moving.getUniqueId());
                if (held != null) held.recovery().rescueFromVoid(moving);
            }
            return;
        }
        if (plugin.getGameManager().getEventRouter().activeArea(moving.getUniqueId()) != null)
            return;
        if (SpectatorStateService.isSpectatorMode(moving.getGameMode())
                || event.getTo() == null
                || event.getTo().getY() > 0D
                || !lobbyAvailable()) return;
        Player player = event.getPlayer();
        if (!event.getTo().getWorld().equals(CCConfig.lobbyLocation().getWorld())) return;
        UUID uuid = player.getUniqueId();
        if (plugin.getGameManager().getBasePlayerArea(uuid) != null
                || plugin.getGameManager().getPlayerSpectatorStatus(uuid) != null
                || plugin.getGameManager().isWaitingForNextRound(uuid)) return;

        player.setFallDistance(0F);
        plugin.getMovementAuthority().setVelocity(player, new org.bukkit.util.Vector(), 5);
        player.teleport(
                TeleportPositions.getScatteredLobbyLocation(CCConfig.lobbyLocation(), player));
    }

    private static boolean positionChanged(PlayerMoveEvent event) {
        if (event.getTo() == null) return false;
        return event.getFrom().getWorld() != event.getTo().getWorld()
                || event.getFrom().getX() != event.getTo().getX()
                || event.getFrom().getY() != event.getTo().getY()
                || event.getFrom().getZ() != event.getTo().getZ();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTransitionDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player
                && plugin.getGameManager().isWaitingForNextRound(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        CoreMessages.clearFeedback(event.getPlayer().getUniqueId());
        Player player = event.getPlayer();
        // A proxy transfer has no world teleport event on Core. Capture before spectator cleanup
        // can move the departing player, and let the server persist the record with player data.
        LobbyReturnLocations.remember(player, player.getLocation(), CCConfig.lobbyLocation());
        UUID uuid = player.getUniqueId();
        var games = plugin.getGameManager();
        var actor = games.presence().presenceOf(uuid);
        if (actor.area() != null) actor.area().releaseCountdownViewer(player);
        if (actor.competitor()) actor.area().handlePlayerQuit(event);
        else if (actor.leaveOnDisconnect()) games.leaveSpectating(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArenaTeleport(PlayerTeleportEvent event) {
        plugin.getGameManager().getSpectatorManager().guardTeleport(event);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onArenaWorldChanged(PlayerChangedWorldEvent event) {
        var player = event.getPlayer();
        plugin.getGameManager().getSpectatorManager().arrived(player, player.getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLobbyDeparture(PlayerTeleportEvent event) {
        if (event.getTo() != null
                && event.getTo().getY() < event.getTo().getWorld().getMinHeight()) {
            var player = event.getPlayer();
            var games = plugin.getGameManager();
            var held = games.getNextRoundHoldArea(player.getUniqueId());
            var area = held != null ? held : games.getBasePlayerArea(player.getUniqueId());
            if (area != null) area.recovery().checkVoidLanding(player, held != null);
        }
        if (event.getTo() == null) return;
        if (event.getFrom().getWorld() == event.getTo().getWorld()) {
            plugin.getGameManager().getSpectatorManager().arrived(event.getPlayer(), event.getTo());
            return;
        }
        LobbyReturnLocations.remember(event.getPlayer(), event.getFrom(), CCConfig.lobbyLocation());
    }
}
