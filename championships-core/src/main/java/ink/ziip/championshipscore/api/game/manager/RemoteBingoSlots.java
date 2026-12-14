package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Single-use Core handles. Remote acknowledgements may only retire the exact admitted object. */
public final class RemoteBingoSlots {

    private final ChampionshipsCore plugin;
    private final GameManager games;
    private final Map<UUID, BaseGameInstance> slots = new ConcurrentHashMap<>();

    RemoteBingoSlots(ChampionshipsCore plugin, GameManager games) {
        this.plugin = plugin;
        this.games = games;
    }

    List<BaseGameInstance> snapshot() {
        return List.copyOf(slots.values());
    }

    boolean owns(BaseGameInstance instance) {
        return instance.isRemoteExecution()
                && slots.get(instance.remoteDriver().matchId()) == instance;
    }

    public boolean available(GameRunMode mode, boolean intro, List<ChampionshipTeam> teams) {
        return games.isGameEnabled(GameTypeEnum.Bingo)
                && games.admission().validateTeams(GameTypeEnum.Bingo, teams, intro, mode) == null;
    }

    public boolean reserve(
            BaseGameInstance instance,
            GameRunMode mode,
            boolean intro,
            List<ChampionshipTeam> teams) {
        synchronized (games.admission()) {
            var context = games.admission().contextFor(GameTypeEnum.Bingo, mode);
            if (!instance.isRemoteExecution()
                    || instance.getGameTypeEnum() != GameTypeEnum.Bingo
                    || context == null
                    || slots.containsKey(instance.remoteDriver().matchId())
                    || !available(mode, intro, teams)
                    || !instance.remoteDriver().reserve(teams, mode)) return false;
            try {
                games.admission().claimStart(instance, teams, intro, context);
            } catch (RuntimeException error) {
                instance.dispose();
                throw error;
            }
            slots.put(instance.remoteDriver().matchId(), instance);
            return true;
        }
    }

    public Set<UUID> adoptSpectators(BaseGameInstance instance) {
        if (!owns(instance)) throw new IllegalStateException("Unknown remote Bingo admission");
        var adopted = games.getSpectatorManager().routes().adoptRemote(instance);
        retireWaiting();
        return adopted;
    }

    public void retire(BaseGameInstance instance) {
        if (instance.isRemoteExecution()
                && instance.getGameStageEnum() == GameStageEnum.WAITING
                && slots.remove(instance.remoteDriver().matchId(), instance)) instance.dispose();
    }

    void retireWaiting() {
        snapshot().forEach(this::retire);
    }

    public void abort(BaseGameInstance instance) {
        if (!instance.isRemoteExecution()
                || !slots.remove(instance.remoteDriver().matchId(), instance)) return;
        games.releaseInstanceParticipants(instance);
        games.getSpectatorManager().routes().forgetArea(instance);
        instance.remoteDriver().abortFromRemote();
        if (plugin.getDailyManager() != null) plugin.getDailyManager().abort(instance);
        instance.dispose();
    }

    void close() {
        var retiring = snapshot();
        slots.clear();
        retiring.forEach(BaseGameInstance::dispose);
    }
}
