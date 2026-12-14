package ink.ziip.championshipscore.api.game.bingo.execution;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseListener;
import ink.ziip.championshipscore.api.event.SingleGameEndEvent;
import ink.ziip.championshipscore.api.game.bingo.config.BingoConfig;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.spi.MatchDriver;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;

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
public final class RemoteBingoInstance extends BaseMultiTeamGameInstance
        implements MatchDriver.Remote {
    private final UUID matchId;
    private final long epoch;
    private int timer;

    public RemoteBingoInstance(
            ChampionshipsCore plugin, BingoConfig config, UUID matchId, long epoch) {
        super(plugin, GameTypeEnum.Bingo, config);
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
        gameTeams.addAll(teams);
        teams.forEach(team -> gamePlayers.addAll(team.getMembers()));
        transitionTo(GameStageEnum.LOADING);
        return true;
    }

    public void markReady() {
        if (getGameStageEnum() == GameStageEnum.LOADING) transitionTo(GameStageEnum.PREPARATION);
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

        finishRemoteGame(new SingleGameEndEvent(this));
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
    protected void restoreArenaWaitingLocation(Player player) {
        plugin.getRemoteBingoManager().routeReconnect(player, this);
    }

    @Override
    protected void onPostGameSettlement(boolean nextEventRound) {
        if (!isFormalEventRun()) return;
        if (nextEventRound) plugin.getRemoteBingoManager().retainEventRound(this);
        else plugin.getRemoteBingoManager().releaseEventMatch(this);
    }

    @Override
    protected void onArenaReady() {
        if (!isRoundTransitionPending()) plugin.getGameManager().remoteBingo().retire(this);
    }

    @Override
    public void resetArea() {
        timer = getGameConfig().getTimer();
    }

    @Override
    public BingoConfig getGameConfig() {
        return (BingoConfig) gameConfig;
    }

    @Override
    public BaseListener getGameHandler() {
        return gameHandler;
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
        plugin.getRemoteBingoManager().routeReconnect(player, this);
    }

    @Override
    public void handleSpectatorJoin(@NotNull Player player) {
        if (isSpectator(player)) {
            plugin.getRemoteBingoManager().routeReconnect(player, this);
        }
    }

    @Override
    public boolean keepSpectatorAcrossReconnect() {
        return true;
    }

    @Override
    public void addSpectator(@NotNull Player player) {
        plugin.getRemoteBingoManager().addSpectator(player, this);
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
        plugin.getRemoteBingoManager().removeSpectator(playerId, this);
        plugin.getGameManager().getSpectatorManager().routes().clear(playerId, this);
    }

    @Override
    protected void clearSpectatorGameMode(@NotNull Player player) {
        plugin.getRemoteBingoManager().removeSpectator(player.getUniqueId(), this);
    }

    @Override
    public Remote remoteDriver() {
        return this;
    }

    @Override
    public CompletionStage<Boolean> requestStop(String reason, boolean settle) {
        return plugin.getRemoteBingoManager().stopMatch(matchId, reason, settle);
    }

    @Override
    public void removeDailyPlayers(Set<UUID> leaving) {
        plugin.getRemoteBingoManager().removeDailyPlayers(this, leaving);
    }

    @Override
    public boolean allParticipantsOffline() {
        return plugin.getRemoteBingoManager().allRemoteParticipantsOffline(this);
    }

    @Override
    public void abortDailyDisconnected() {
        plugin.getRemoteBingoManager().abortDailyDisconnected(this);
    }

    @Override
    public CompletionStage<Void> awaitTestResources() {
        return plugin.getRemoteBingoManager().awaitTestResources();
    }

    @Override
    public String spectatorDisplayName(String area, String token) {
        return GameMessages.SPECTATOR_DISPLAY_REMOTE
                .replace("%area%", area)
                .replace("%token%", token);
    }
}
