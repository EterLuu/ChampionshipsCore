package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.bingo.execution.RemoteBingoInstance;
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
    private final Map<UUID, RemoteBingoInstance> slots = new ConcurrentHashMap<>();

    RemoteBingoSlots(ChampionshipsCore plugin, GameManager games) {
        this.plugin = plugin;
        this.games = games;
    }

    List<RemoteBingoInstance> snapshot() {
        return List.copyOf(slots.values());
    }

    boolean owns(RemoteBingoInstance instance) {
        return slots.get(instance.matchId()) == instance;
    }

    public boolean available(GameRunMode mode, boolean intro, List<ChampionshipTeam> teams) {
        return games.isGameEnabled(GameTypeEnum.Bingo)
                && games.admission().validateTeams(GameTypeEnum.Bingo, teams, intro, mode) == null;
    }

    public boolean reserve(
            RemoteBingoInstance instance,
            GameRunMode mode,
            boolean intro,
            List<ChampionshipTeam> teams) {
        synchronized (games.admission()) {
            var context = games.admission().contextFor(GameTypeEnum.Bingo, mode);
            if (context == null
                    || slots.containsKey(instance.matchId())
                    || !available(mode, intro, teams)
                    || !instance.reserve(teams, mode)) return false;
            try {
                games.admission().claimStart(instance, teams, intro, context);
            } catch (RuntimeException error) {
                instance.dispose();
                throw error;
            }
            slots.put(instance.matchId(), instance);
            return true;
        }
    }

    public Set<UUID> adoptSpectators(RemoteBingoInstance instance) {
        if (!owns(instance)) throw new IllegalStateException("Unknown remote Bingo admission");
        var adopted = games.getSpectatorManager().routes().adoptRemote(instance);
        retireWaiting();
        return adopted;
    }

    public void retire(RemoteBingoInstance instance) {
        if (instance.getGameStageEnum() == GameStageEnum.WAITING
                && slots.remove(instance.matchId(), instance)) instance.dispose();
    }

    void retireWaiting() {
        snapshot().forEach(this::retire);
    }

    public void abort(RemoteBingoInstance instance) {
        if (!slots.remove(instance.matchId(), instance)) return;
        games.releaseInstanceParticipants(instance);
        games.getSpectatorManager().routes().forgetArea(instance);
        instance.abortFromRemote();
        if (plugin.getDailyManager() != null) plugin.getDailyManager().abort(instance);
        instance.dispose();
        if (instance.getExecutionContext().test() && plugin.getTestSessionManager() != null)
            plugin.getTestSessionManager().failOwnedSession(instance.getExecutionContext());
    }

    void close() {
        var retiring = snapshot();
        slots.clear();
        retiring.forEach(RemoteBingoInstance::dispose);
    }
}
