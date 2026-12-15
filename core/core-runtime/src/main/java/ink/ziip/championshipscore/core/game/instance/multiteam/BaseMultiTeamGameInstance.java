package ink.ziip.championshipscore.core.game.instance.multiteam;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.event.SingleGameEndEvent;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.core.player.ChampionshipPlayer;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;

@Getter
public abstract class BaseMultiTeamGameInstance extends BaseGameInstance {
    protected final List<UUID> gamePlayers = new ArrayList<>();
    protected final List<ChampionshipTeam> gameTeams = new ArrayList<>();

    public BaseMultiTeamGameInstance(
            RuntimePlugin plugin,
            GameTypeEnum gameTypeEnum,
            BaseListener gameHandler,
            BaseGameConfig gameConfig) {
        super(plugin, gameTypeEnum, gameHandler, gameConfig);
    }

    protected BaseMultiTeamGameInstance(
            RuntimePlugin plugin, GameTypeEnum gameTypeEnum, BaseGameConfig config) {
        super(plugin, gameTypeEnum, config);
    }

    protected final void finishGameSettlement(Runnable publishResult) {
        settleLocalGame(new SingleGameEndEvent(this), publishResult);
    }

    @Override
    protected final void clearRoster() {
        gameTeams.clear();
        gamePlayers.clear();
    }

    private boolean canAdmit(List<ChampionshipTeam> teams) {
        return !isRemoteExecution()
                && getGameStageEnum() == GameStageEnum.WAITING
                && !isDisposed()
                && mayStart(getExecutionContext())
                && validTeams(teams);
    }

    public boolean tryStartGame(List<ChampionshipTeam> championshipTeams) {
        if (!canAdmit(championshipTeams)) return false;
        if (!beginLoading()) return false;

        gameTeams.addAll(championshipTeams);

        for (ChampionshipTeam championshipTeam : championshipTeams) {
            gamePlayers.addAll(championshipTeam.getMembers());
        }

        startGamePreparationAfterPreload();
        return true;
    }

    public boolean tryStartGame(List<ChampionshipTeam> championshipTeams, List<UUID> players) {
        if (!canAdmit(championshipTeams)
                || players == null
                || players.isEmpty()
                || players.stream().anyMatch(Objects::isNull)
                || players.size() != new HashSet<>(players).size()
                || players.stream()
                        .anyMatch(
                                player ->
                                        championshipTeams.stream()
                                                .noneMatch(
                                                        team ->
                                                                team.getMembers()
                                                                        .contains(player))))
            return false;
        if (!beginLoading()) return false;

        gameTeams.addAll(championshipTeams);

        gamePlayers.addAll(players);

        startGamePreparationAfterPreload();
        return true;
    }

    private static boolean validTeams(List<ChampionshipTeam> teams) {
        if (teams == null || teams.isEmpty() || teams.stream().anyMatch(Objects::isNull))
            return false;
        Set<UUID> players = new HashSet<>();
        for (ChampionshipTeam team : teams) {
            if (team.getMembers().isEmpty()) return false;
            for (UUID id : team.getMembers()) if (id == null || !players.add(id)) return false;
        }
        return true;
    }

    protected void sendActionBarToActiveGamePlayers(String message) {
        for (UUID uuid : gamePlayers) {
            ChampionshipPlayer championshipPlayer = playerManager.getPlayer(uuid);
            Player player = championshipPlayer == null ? null : championshipPlayer.getPlayer();
            if (player != null && !isManagedSpectator(player))
                championshipPlayer.sendActionBar(message);
        }
    }

    @Override
    public boolean notAreaPlayer(@NotNull Player player) {
        UUID playerUUID = player.getUniqueId();
        return !gamePlayers.contains(playerUUID);
    }

    /** Permanent exit is distinct from disconnect. Revoke the whole group before any callbacks. */
    public final void removeRuntimePlayers(@NotNull Set<UUID> players) {
        var current = currentRun();
        List<UUID> leaving = gamePlayers.stream().filter(players::contains).toList();
        if (leaving.isEmpty()) return;
        gamePlayers.removeAll(players);
        for (UUID id : leaving) {
            if (!current.isCurrent()) return;
            Player player = Bukkit.getPlayer(id);
            try {
                onRuntimePlayerRemoved(id, player);
            } catch (RuntimeException failure) {
                plugin.getLogger()
                        .log(
                                java.util.logging.Level.SEVERE,
                                "Could not clear game state for " + id,
                                failure);
            }
            if (player == null || !current.isCurrent() || Bukkit.getPlayer(id) != player) continue;
            try {
                timerBar.remove(player);
                recovery().returnToLobby(player);
            } catch (RuntimeException failure) {
                plugin.getLogger()
                        .log(
                                java.util.logging.Level.SEVERE,
                                "Could not return player " + id + " to the lobby",
                                failure);
            }
        }
        if (current.isCurrent() && !gamePlayers.isEmpty()) checkCompletion();
    }

    /** Re-evaluate early finishes after the entire group has left. */
    protected void checkCompletion() {}

    /** Release game-owned data even when the participant expired offline. */
    protected void onRuntimePlayerRemoved(UUID id, @Nullable Player player) {}

    @Override
    public Collection<UUID> getParticipantUniqueIds() {
        return List.copyOf(gamePlayers);
    }
}
