package ink.ziip.championshipscore.games.bingo.execution;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.event.SingleGameEndEvent;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.venue.RemoteClusterVenue;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.MatchDriver;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/** Core-side ownership/settlement handle; all actual world gameplay lives on the Folia worker. */
public final class RemoteBingoSlot extends ArenaSlot<BingoConfig>
        implements MatchDriver.Remote<ChampionshipTeam> {
    private final UUID matchId;
    private final long epoch;
    private int timer;

    private final RemoteBingoManager remote;

    public RemoteBingoSlot(
            RuntimePlugin plugin,
            RemoteBingoManager remote,
            BingoConfig config,
            UUID matchId,
            long epoch) {
        super(plugin, GameTypeEnum.Bingo, config);
        this.remote = remote;
        this.matchId = matchId;
        this.epoch = epoch;
        this.timer = config.getTimer();
        transitionTo(GameStageEnum.WAITING);
    }

    public UUID matchId() {
        return matchId;
    }

    public long epoch() {
        return epoch;
    }

    public boolean reserve(List<ChampionshipTeam> teams, GameRunMode runMode) {
        if (isDisposed() || getGameStageEnum() != GameStageEnum.WAITING) return false;
        prepareRunMode(runMode);
        this.teams = List.copyOf(teams);
        participants = teams.stream().flatMap(team -> team.getMembers().stream()).toList();
        transitionTo(GameStageEnum.LOADING);
        return true;
    }

    public void markReady() {
        if (getGameStageEnum() == GameStageEnum.LOADING) transitionTo(GameStageEnum.PREPARATION);
    }

    @Override
    public boolean freezeMovementDuringCountdown() {
        // This slot tracks the transfer while players are still in the Core lobby.
        // The worker owns any movement restrictions after arrival.
        return false;
    }

    public void markCountdown() {
        transitionTo(GameStageEnum.COUNTDOWN);
    }

    public void markStarted() {
        transitionTo(GameStageEnum.PROGRESS);
    }

    public void applyAward(UUID playerId, int points) {
        addPlayerPoints(playerId, points);
    }

    public void completeFromRemote() {
        if (getGameStageEnum() == GameStageEnum.END || getGameStageEnum() == GameStageEnum.WAITING)
            return;
        beginPostGameSettlement();

        finishRemoteGame(new SingleGameEndEvent(this, teams));
    }

    public void abortFromRemote() {
        transitionTo(GameStageEnum.END);
    }

    @Override
    protected void startFormalPreparation() {
        throw new IllegalStateException("Remote Bingo requires a Worker READY event");
    }

    @Override
    public void endGame() {
        abortFromRemote();
    }

    @Override
    public boolean retainsParticipantSpectatorsForNextRound() {
        return false;
    }

    @Override
    protected void restoreArenaWaitingLocation(Player player) {
        remote.routeReconnect(player, this);
    }

    @Override
    protected void onPostGameSettlement(boolean nextEventRound) {
        if (!isFormalEventRun()) return;
        if (nextEventRound) remote.retainEventRound(this);
        else remote.releaseEventMatch(this);
    }

    @Override
    protected void onArenaReady() {
        if (!isRoundTransitionPending()) plugin.getGameManager().remoteBingo().retire(this);
    }

    @Override
    public void resetArea() {
        teams = List.of();
        participants = List.of();
        timer = getGameConfig().getTimer();
    }

    private List<ChampionshipTeam> teams = List.of();
    private volatile List<UUID> participants = List.of();

    @Override
    public RemoteClusterVenue venue() {
        return new RemoteClusterVenue(this);
    }

    @Override
    public List<ChampionshipTeam> getGameTeams() {
        return teams;
    }

    @Override
    public List<UUID> getParticipantUniqueIds() {
        return participants;
    }

    @Override
    public boolean notAreaPlayer(Player player) {
        return !participants.contains(player.getUniqueId());
    }

    @Override
    public String getWorldName() {
        return "remote-bingo";
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return getLobbyLocation();
    }

    @Override
    public int getTimer() {
        return timer;
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {}

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {}

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        remote.routeReconnect(player, this);
    }

    @Override
    public void handleSpectatorJoin(@NotNull Player player) {
        if (isSpectator(player)) {
            remote.routeReconnect(player, this);
        }
    }

    @Override
    public boolean keepSpectatorAcrossReconnect() {
        return true;
    }

    @Override
    public void addSpectator(@NotNull Player player) {
        remote.addSpectator(player, this);
    }

    @Override
    public void addSpectator(@NotNull Player player, @NotNull Location ignored) {
        addSpectator(player);
    }

    @Override
    public void removeSpectator(@NotNull UUID playerId) {
        if (plugin.getGameManager().getPlayerSpectatorStatus(playerId) != this) return;
        Player player = Bukkit.getPlayer(playerId);
        if (player != null) {
            removeSpectator(player);
            return;
        }
        remote.removeSpectator(playerId, this);
        plugin.getGameManager().getSpectatorManager().routes().clear(playerId, this);
    }

    @Override
    protected void clearSpectatorGameMode(@NotNull Player player) {
        remote.removeSpectator(player.getUniqueId(), this);
    }

    @Override
    public Remote<ChampionshipTeam> remoteDriver() {
        return this;
    }

    @Override
    public CompletionStage<Boolean> requestStop(String reason, boolean settle) {
        return remote.stopMatch(matchId, reason, settle);
    }

    @Override
    public void removeDailyPlayers(Set<UUID> leaving) {
        remote.removeDailyPlayers(this, leaving);
    }

    @Override
    public boolean allParticipantsOffline() {
        return remote.allRemoteParticipantsOffline(this);
    }

    @Override
    public void abortDailyDisconnected() {
        remote.abortDailyDisconnected(this);
    }

    @Override
    public CompletionStage<Void> awaitTestResources() {
        return remote.awaitTestResources();
    }

    @Override
    public String spectatorDisplayName(String area, String token) {
        return GameMessages.SPECTATOR_DISPLAY_REMOTE
                .replace("%area%", area)
                .replace("%token%", token);
    }

    @Override
    public void removeRuntimePlayers(Set<UUID> leaving) {
        var run = currentRun();
        if (!run.isCurrent()) return;
        var removed = participants.stream().filter(leaving::contains).toList();
        participants = participants.stream().filter(id -> !leaving.contains(id)).toList();
        // A daily participant may already have reconnected to Core when the Worker confirms
        // removal.
        var server = plugin.getServer();
        for (var id : removed) {
            if (!run.isCurrent()) return;
            var player = server.getPlayer(id);
            if (player == null) continue;
            try {
                timerBar.remove(player);
                if (run.isCurrent() && server.getPlayer(id) == player)
                    recovery().returnToLobby(player);
            } catch (RuntimeException failure) {
                plugin.getLogger()
                        .log(
                                java.util.logging.Level.SEVERE,
                                "Remote participant cleanup failed for " + id,
                                failure);
            }
        }
    }
}
