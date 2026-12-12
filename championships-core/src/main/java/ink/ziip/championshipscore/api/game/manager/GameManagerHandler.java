package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseListener;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.spatial.LobbyReturnLocations;
import ink.ziip.championshipscore.api.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.logging.LogText;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;

import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.UUID;
import java.util.logging.Level;

public class GameManagerHandler extends BaseListener {

    protected GameManagerHandler(ChampionshipsCore plugin) {
        super(plugin);
    }

    // Avoids spamming the log when the lobby location is misconfigured (e.g. a stale world_key).
    private boolean lobbyBrokenWarned = false;

    private boolean lobbyAvailable() {
        return CCConfig.LOBBY_LOCATION != null && CCConfig.LOBBY_LOCATION.getWorld() != null;
    }

    private void warnLobbyUnavailable() {
        if (lobbyBrokenWarned) return;
        lobbyBrokenWarned = true;
        plugin.getLogger()
                .log(
                        Level.SEVERE,
                        LogText.formatModuleLog(
                                "GameManager",
                                MessageConfig.codeText(
                                        "game-manager-handler.warn-lobby-unavailable-1"),
                                MessageConfig.codeText(
                                        "game-manager-handler.warn-lobby-unavailable-2")));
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
                                            CCConfig.LOBBY_LOCATION, player));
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
        return games.getBasePlayerArea(id) == null
                && !games.isWaitingForNextRound(id)
                && games.getPlayerSpectatorStatus(id) == null
                && !games.getSpectatorManager().isExcludedFromGameplay(id);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        if (plugin.getGameManager().restoreNextRoundHold(player)) {
            return;
        }
        BaseGameInstance external = plugin.getGameManager().getPlayerSpectatorStatus(uuid);
        if (external != null) {
            var spectators = plugin.getGameManager().getSpectatorManager();
            spectators.prepareExternal(player);
            if (!spectators.routes().held(uuid, external)) external.handleSpectatorJoin(event);
            return;
        }
        BaseGameInstance baseArea = plugin.getGameManager().getBasePlayerArea(uuid);
        if (baseArea != null) {
            plugin.getGameManager().getSpectatorManager().beforeParticipantJoin(player, baseArea);
            if (baseArea.recovery().rejoin(player)) return;
            baseArea.handlePlayerJoin(event);
            return;
        }
        // Native /gamemode spectator is not a match admission or a normal lobby return.
        if (player.getGameMode() == GameMode.SPECTATOR) return;

        // Fallback lobby clear: this player is neither a participant nor a spectator in any game,
        // so no
        // area is managing their inventory or effects. Strip both once on join so stale
        // items/effects
        // carried over from a previous/crashed game don't follow them into the lobby. Participants
        // and
        // spectators are dispatched above and never reach here, so active game state is never
        // touched.
        player.getInventory().clear();
        PlayerStateService.clearEffects(player);
        // A Bingo worker may have routed the player before its entity-scheduled spectator cleanup
        // ran.  The lobby is the authoritative fallback, so never carry flight permission across
        // a server transfer even when the remote side lost that race.
        PlayerStateService.disableFlight(player);
        player.setInvulnerable(false);
        player.setCollidable(true);
        player.setNoPhysics(false);
        player.setAffectsSpawning(true);
        player.setCanPickupItems(true);
        player.setSleepingIgnored(false);

        World world = player.getWorld();
        if (!lobbyAvailable()) {
            warnLobbyUnavailable();
        } else if (!world.equals(CCConfig.LOBBY_LOCATION.getWorld())) {
            plugin.getServer()
                    .getScheduler()
                    .runTask(
                            plugin,
                            () -> {
                                if (!inLobby(player) || !lobbyAvailable()) return;
                                player.teleport(
                                        LobbyReturnLocations.resolve(
                                                player, CCConfig.LOBBY_LOCATION));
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
        if (!(event instanceof PlayerTeleportEvent)
                && plugin.getGameManager().isWaitingForNextRound(moving.getUniqueId())
                && !plugin.getGameManager()
                        .getSpectatorManager()
                        .isGameSpectator(moving.getUniqueId())) {
            // A terrain reset may remove the block beneath a waiting player. Keep the round-end
            // position until the next arena adopts them, without returning them to the lobby.
            org.bukkit.Location waiting = event.getFrom().clone();
            waiting.setYaw(event.getTo().getYaw());
            waiting.setPitch(event.getTo().getPitch());
            event.setTo(waiting);
            moving.setFallDistance(0F);
            return;
        }
        BaseGameInstance routedArea = routedArea(event);
        if (routedArea != null) {
            routedArea.routePlayerMoveLow(event);
            return;
        }
        if (moving.getGameMode() == GameMode.SPECTATOR
                || event.getTo() == null
                || event.getTo().getY() > 0D
                || !lobbyAvailable()) return;
        Player player = event.getPlayer();
        if (!event.getTo().getWorld().equals(CCConfig.LOBBY_LOCATION.getWorld())) return;
        UUID uuid = player.getUniqueId();
        if (plugin.getGameManager().getBasePlayerArea(uuid) != null
                || plugin.getGameManager().getPlayerSpectatorStatus(uuid) != null
                || plugin.getGameManager().isWaitingForNextRound(uuid)) return;

        player.setFallDistance(0F);
        player.setVelocity(new org.bukkit.util.Vector());
        player.teleport(
                TeleportPositions.getScatteredLobbyLocation(CCConfig.LOBBY_LOCATION, player));
    }

    @EventHandler(ignoreCancelled = true)
    public void onRoutedMoveNormal(PlayerMoveEvent event) {
        if (!positionChanged(event)) return;
        BaseGameInstance area = routedArea(event);
        if (area != null) area.routePlayerMoveNormal(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRoutedMoveHigh(PlayerMoveEvent event) {
        if (!positionChanged(event)) return;
        BaseGameInstance area = routedArea(event);
        if (area != null) area.routePlayerMoveHigh(event);
    }

    private BaseGameInstance routedArea(PlayerMoveEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        var spectators = plugin.getGameManager().getSpectatorManager();
        if (spectators.isGameSpectator(uuid) && spectators.areaOf(uuid) != null)
            return spectators.areaOf(uuid);
        return plugin.getGameManager().getBasePlayerArea(uuid);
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
        Player player = event.getPlayer();
        // A proxy transfer has no world teleport event on Core. Capture before spectator cleanup
        // can move the departing player, and let the server persist the record with player data.
        LobbyReturnLocations.remember(player, player.getLocation(), CCConfig.LOBBY_LOCATION);
        UUID uuid = player.getUniqueId();
        BaseGameInstance baseArea = plugin.getGameManager().getBasePlayerArea(uuid);
        if (baseArea != null) baseArea.handlePlayerQuit(event);
        baseArea = plugin.getGameManager().getPlayerSpectatorStatus(uuid);
        if (baseArea != null) {
            if (!baseArea.keepSpectatorAcrossReconnect()
                    && !baseArea.isPostGamePending()
                    && !plugin.getGameManager()
                            .getSpectatorManager()
                            .routes()
                            .held(uuid, baseArea)) {
                plugin.getGameManager().leaveSpectating(player);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLobbyDeparture(PlayerTeleportEvent event) {
        if (event.getTo() == null || event.getFrom().getWorld() == event.getTo().getWorld()) return;
        LobbyReturnLocations.remember(event.getPlayer(), event.getFrom(), CCConfig.LOBBY_LOCATION);
    }
}
