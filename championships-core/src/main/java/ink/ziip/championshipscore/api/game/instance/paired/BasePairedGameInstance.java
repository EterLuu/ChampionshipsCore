package ink.ziip.championshipscore.api.game.instance.paired;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseListener;
import ink.ziip.championshipscore.api.event.TeamGameEndEvent;
import ink.ziip.championshipscore.api.game.config.BaseGameConfig;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import lombok.Getter;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;

@Getter
public abstract class BasePairedGameInstance extends BaseGameInstance {
    @Nullable protected ChampionshipTeam rightChampionshipTeam;
    @Nullable protected ChampionshipTeam leftChampionshipTeam;

    public BasePairedGameInstance(
            ChampionshipsCore plugin,
            GameTypeEnum gameTypeEnum,
            BaseListener gameHandler,
            BaseGameConfig gameConfig) {
        super(plugin, gameTypeEnum, gameHandler, gameConfig);
    }

    /** Deciding finals do not supply a regular-season match result. */
    public @Nullable ChampionshipTeam getMatchWinner() {
        return null;
    }

    protected final void finishGameSettlement(Runnable publishResult) {
        settleLocalGame(
                rightChampionshipTeam == null || leftChampionshipTeam == null
                        ? null
                        : new TeamGameEndEvent(this),
                publishResult);
    }

    @Override
    protected final void clearRoster() {
        rightChampionshipTeam = null;
        leftChampionshipTeam = null;
    }

    public boolean tryStartGame(
            ChampionshipTeam rightChampionshipTeam, ChampionshipTeam leftChampionshipTeam) {
        if (getGameStageEnum() != GameStageEnum.WAITING
                || rightChampionshipTeam == null
                || leftChampionshipTeam == null
                || rightChampionshipTeam.equals(leftChampionshipTeam)
                || rightChampionshipTeam.getMembers().isEmpty()
                || leftChampionshipTeam.getMembers().isEmpty()
                || !Collections.disjoint(
                        rightChampionshipTeam.getMembers(), leftChampionshipTeam.getMembers()))
            return false;
        transitionTo(GameStageEnum.LOADING);

        this.rightChampionshipTeam = rightChampionshipTeam;
        this.leftChampionshipTeam = leftChampionshipTeam;
        startGamePreparationAfterPreload();
        return true;
    }

    @Override
    protected void forEachSettlementRecipient(
            java.util.function.BiConsumer<UUID, ChampionshipTeam> submit) {
        for (UUID id : settlementRecipients()) {
            ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(id);
            if (team == null) continue;
            if (team.equals(rightChampionshipTeam)) submit.accept(id, leftChampionshipTeam);
            else if (team.equals(leftChampionshipTeam)) submit.accept(id, rightChampionshipTeam);
        }
    }

    @Override
    public boolean notAreaPlayer(@NotNull Player player) {
        UUID playerUUID = player.getUniqueId();
        if (rightChampionshipTeam != null) {
            for (UUID uuid : rightChampionshipTeam.getMembers()) {
                if (playerUUID.equals(uuid)) return false;
            }
        }
        if (leftChampionshipTeam != null) {
            for (UUID uuid : leftChampionshipTeam.getMembers()) {
                if (playerUUID.equals(uuid)) return false;
            }
        }
        return true;
    }

    @Override
    public Collection<UUID> getParticipantUniqueIds() {
        Set<UUID> participants = new LinkedHashSet<>();
        if (rightChampionshipTeam != null) participants.addAll(rightChampionshipTeam.getMembers());
        if (leftChampionshipTeam != null) participants.addAll(leftChampionshipTeam.getMembers());
        return List.copyOf(participants);
    }
}
