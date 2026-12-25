package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.spatial.LobbyReturnLocations;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;

import java.util.*;

/** Shared player transitions while the game itself does not own movement. */
public class ParticipantRecovery {

    private final SlotLifecycle<?> area;

    ParticipantRecovery(SlotLifecycle<?> area) {
        this.area = area;
    }

    private boolean current(Player player, long generation, boolean held) {
        if (area.isDisposed()
                || !area.plugin.isLoaded()
                || area.captureGameGeneration() != generation
                || Bukkit.getPlayer(player.getUniqueId()) != player) return false;
        var games = area.plugin.getGameManager();
        return (held
                        ? games.getNextRoundHoldArea(player.getUniqueId())
                        : games.getBasePlayerArea(player.getUniqueId()))
                == area;
    }

    private boolean preGame() {
        return area.getGameStageEnum() == GameStageEnum.LOADING
                || area.getGameStageEnum() == GameStageEnum.PREPARATION
                        && area.isIntroductionPhase();
    }

    private boolean results() {
        return area.getGameStageEnum() == GameStageEnum.END && area.isPostGamePending();
    }

    /** Only the shared phases intercept joins. Active game mechanics own all other restores. */
    public boolean rejoin(Player player) {
        if (!current(player, area.captureGameGeneration(), false)) return false;
        if (!PlayerStateService.revive(player, area.plugin.getPlayerPackets())) return true;
        if (results()) {
            waitAtArena(player);
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("daily.queue.rejoin-results"));
            return true;
        }
        if (!preGame()) return false;
        return beforeStart(player);
    }

    static boolean arrive(Player player, Location destination) {
        return destination != null
                && destination.getWorld() != null
                && player.teleport(destination)
                && player.getWorld() == destination.getWorld();
    }

    public boolean beforeStart(Player player) {
        long generation = area.captureGameGeneration();
        if (!preGame() || !current(player, generation, false)) return false;
        if (area.getGameStageEnum() == GameStageEnum.LOADING) return true;
        if (area.restoreIntroductionParticipant(player)) return true;
        if (!arrive(player, area.resolveParticipantIntroductionSpawn(player))
                || !current(player, generation, false)
                || !preGame()) return true;
        player.setFallDistance(0f);
        player.setFireTicks(0);

        if (!current(player, generation, false) || !preGame()) return true;
        applyMode(player);
        if (current(player, generation, false) && preGame()) {
            area.afterPreGameRestore(player);
            if (area.isIntroductionPhase()) area.replayIntroductionTo(player);
        }
        return true;
    }

    public boolean onDeath(PlayerDeathEvent event, boolean held) {
        Player player = event.getEntity();
        boolean preparing = !held && preGame();
        if (!held && !preparing && !results()) return false;
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setDroppedExp(0);
        if (preparing) {
            event.setKeepLevel(true);
            area.scheduleParticipantRespawn(
                    player,
                    () -> {
                        if (!beforeStart(player)
                                && (area.getGameStageEnum() == GameStageEnum.PREPARATION
                                        || area.getGameStageEnum() == GameStageEnum.COUNTDOWN
                                        || area.getGameStageEnum() == GameStageEnum.PROGRESS)) {
                            area.handlePlayerJoin(player);
                        }
                    });
        } else {
            long generation = area.captureGameGeneration();
            area.scheduler.runTask(
                    area.plugin,
                    () -> {
                        if (!current(player, generation, held) || !held && !results()) return;
                        player.spigot().respawn();
                        if (!current(player, generation, held)) return;
                        if (held) area.prepareParticipantForNextRound(player);
                        else if (results()) waitAtArena(player);
                    });
        }
        return true;
    }

    /** Never enumerate an entire team here. A forced finale can admit only a subset. */
    void forRoster(java.util.function.Consumer<Player> action) {
        long generation = area.captureGameGeneration();
        for (UUID id : area.getParticipantUniqueIds()) {
            if (area.isDisposed() || generation != area.captureGameGeneration()) return;
            Player player = Bukkit.getPlayer(id);
            if (player == null) continue;
            SlotLifecycle<?> current = area.plugin.getGameManager().getBasePlayerArea(id);
            if (current == null || current == area) action.accept(player);
        }
    }

    public void resetParticipants() {
        forRoster(this::resetPlayer);
        resetSpectatorLevels();
    }

    private void resetPlayer(Player player) {
        PlayerStateService.clearEffects(player);
        player.getInventory().clear();
        PlayerStateService.resetExperience(player);
        PlayerStateService.resetVitals(player);
    }

    private void resetSpectatorLevels() {
        for (Player spectator : area.getOnlineSpectators()) spectator.setLevel(0);
    }

    /** The floor may already be gone. Keep eliminated players in their existing session. */
    public void stabilizeForSettlement() {
        forRoster(this::stabilize);
        resetSpectatorLevels();
    }

    private void stabilize(Player player) {
        resetPlayer(player);
        if (area.isManagedSpectator(player)) {
            area.plugin.getGameManager().getSpectatorManager().refreshPresentation(player);
        } else {
            player.setGameMode(GameMode.ADVENTURE);
            player.setAllowFlight(true);
            player.setFlying(true);
        }
    }

    void resumeForAdmission() {
        var games = area.plugin.getGameManager();
        for (UUID id : area.getParticipantUniqueIds()) {
            if (Bukkit.getPlayer(id) != null) continue;
            var owner = games.getBasePlayerArea(id);
            if (owner != null && owner != area) continue;
            games.getSpectatorManager().onParticipantReleased(id, area.slot());
            games.presence().participantSpectating(id, area.slot(), false);
        }
        forRoster(
                player -> {
                    PlayerStateService.markMatchState(player);
                    area.plugin
                            .getGameManager()
                            .getSpectatorManager()
                            .resumeParticipant(player, area.slot());
                    // A mode event is not guaranteed, and resumeParticipant only releases
                    // ownership.
                    if (SpectatorStateService.isSpectatorMode(player.getGameMode()))
                        player.setGameMode(GameMode.ADVENTURE);
                    PlayerStateService.disableFlight(player);
                });
    }

    void holdForNextRound(Player player) {
        releaseMatchState(player);
        resetPlayer(player);
        area.onParticipantCleared(player);
        var teams = area.plugin.getTeamManager();
        if (teams != null) teams.restoreLobbyCollision(player);
        area.plugin
                .getGameManager()
                .getSpectatorManager()
                .prepareParticipantTransition(player, area.slot());
        area.restoreArenaWaitingLocation(player);
    }

    public void setMode(GameMode mode) {
        if (!Bukkit.isPrimaryThread())
            throw new IllegalStateException("Roster changes require the server thread");
        forRoster(player -> player.setGameMode(mode));
    }

    public void clearInventories() {
        forRoster(player -> player.getInventory().clear());
    }

    void returnParticipants() {
        forRoster(this::returnToLobby);
    }

    void introduce() {
        forRoster(
                player -> {
                    if (area.arrivedForIntroduction(player)) applyMode(player);
                });
    }

    private void applyMode(Player player) {
        GameMode mode = area.participantIntroductionMode();
        if (SpectatorStateService.isSpectatorMode(mode)) {
            area.plugin
                    .getGameManager()
                    .getSpectatorManager()
                    .enterParticipantSpectator(player, area.slot());
            return;
        }
        player.setGameMode(mode);
        player.setFlying(false);
        player.setAllowFlight(false);
    }

    public void teleportToLobby(Player player) {
        Location destination = LobbyReturnLocations.resolve(player, CCConfig.lobbyLocation());
        if (destination != null && destination.getWorld() != null) player.teleport(destination);
    }

    void waitAtArena(Player player) {
        if (area.retainsParticipantSpectatorsForNextRound()) stabilize(player);
        else clear(player, false);
        area.restoreArenaWaitingLocation(player);
    }

    /** A stationary flying participant may never produce a move event after a void teleport. */
    public void checkVoidLanding(Player player, boolean held) {
        if (!held && !results()) return;
        long generation = area.captureGameGeneration();
        area.scheduler.runTask(
                area.plugin,
                () -> {
                    if (!current(player, generation, held) || !held && !results()) return;
                    if (player.getLocation().getY() < player.getWorld().getMinHeight())
                        rescueFromVoid(player);
                });
    }

    public void restoreSpectatorLanding(Player player) {
        if (area.isManagedSpectator(player)) area.restoreArenaWaitingLocation(player);
    }

    public void rescueFromVoid(Player player) {
        Location safe = area.roundWaitingSpawn(player);
        if (safe == null || safe.getWorld() == null || safe.getY() < safe.getWorld().getMinHeight())
            safe = area.getLobbyLocation();
        if (safe == null || safe.getWorld() == null) return;
        player.setFallDistance(0F);
        if (area.isManagedSpectator(player)) {
            area.plugin
                    .getGameManager()
                    .getSpectatorManager()
                    .rescueManaged(player, area.slot(), safe);
        } else {
            if (results()) {
                player.setAllowFlight(true);
                player.setFlying(true);
            }
            player.teleport(safe);
        }
    }

    public void returnToLobby(Player player) {
        clear(player, true);
    }

    public void clearForTransfer(Player player) {
        clear(player, false);
    }

    private void releaseMatchState(Player player) {
        area.releaseCountdownViewer(player);
        var movement = area.plugin.getMovementAuthority();
        if (movement != null) movement.clear(player.getUniqueId());
    }

    void clear(Player player, boolean teleport) {
        releaseMatchState(player);
        if (!PlayerStateService.revive(player, area.plugin.getPlayerPackets())) return;
        area.plugin.getGameManager().getSpectatorManager().resumeParticipant(player, area.slot());
        player.getInventory().clear();
        PlayerStateService.clearEffects(player);
        player.setInvisible(false);
        player.setGameMode(GameMode.ADVENTURE);
        PlayerStateService.resetMovement(player);
        PlayerStateService.resetExperience(player);
        if (teleport) teleportToLobby(player);
        if (player.getGameMode() == GameMode.ADVENTURE) PlayerStateService.restored(player);
        area.onParticipantCleared(player);
        var teams = area.plugin.getTeamManager();
        if (teams != null) teams.restoreLobbyCollision(player);
    }
}
