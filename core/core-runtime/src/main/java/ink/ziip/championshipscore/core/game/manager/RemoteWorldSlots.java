package ink.ziip.championshipscore.core.game.manager;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Single-use Core handles. Remote acknowledgements may only retire the exact admitted object. */
public final class RemoteWorldSlots {

    private final RuntimePlugin plugin;
    private final WorldSlotScheduler scheduler = new WorldSlotScheduler();

    public WorldSlotScheduler scheduler() {
        return scheduler;
    }

    private final GameManager games;
    private final Map<UUID, ArenaSlot<?>> slots = new ConcurrentHashMap<>();

    RemoteWorldSlots(RuntimePlugin plugin, GameManager games) {
        this.plugin = plugin;
        this.games = games;
    }

    List<ArenaSlot<?>> snapshot() {
        return List.copyOf(slots.values());
    }

    public ArenaSlot<?> byMatchId(UUID matchId) {
        return slots.get(matchId);
    }

    boolean owns(ArenaSlot<?> instance) {
        return instance.isRemoteExecution()
                && slots.get(instance.remoteDriver().matchId()) == instance;
    }

    public boolean available(
            GameTypeEnum game, GameRunMode mode, boolean intro, List<ChampionshipTeam> teams) {
        return games.isGameEnabled(game)
                && games.admission().validateTeams(game, teams, intro, mode) == null;
    }

    public boolean reserve(
            ArenaSlot<?> instance, GameRunMode mode, boolean intro, List<ChampionshipTeam> teams) {
        synchronized (games.admission()) {
            var context = games.admission().contextFor(instance.getGameTypeEnum(), mode);
            if (!instance.isRemoteExecution()
                    || context == null
                    || slots.containsKey(instance.remoteDriver().matchId())
                    || !available(instance.getGameTypeEnum(), mode, intro, teams)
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

    public Set<UUID> adoptSpectators(ArenaSlot<?> instance, UUID predecessor) {
        if (!owns(instance)) throw new IllegalStateException("Unknown remote world admission");
        var adopted = games.getSpectatorManager().routes().adoptRemote(instance, predecessor);
        retireWaiting(instance.getGameTypeEnum());
        return adopted;
    }

    public void retire(ArenaSlot<?> instance) {
        if (instance.isRemoteExecution()
                && instance.getGameStageEnum() == GameStageEnum.WAITING
                && slots.remove(instance.remoteDriver().matchId(), instance)) instance.dispose();
    }

    void retireWaiting(GameTypeEnum game) {
        snapshot().stream().filter(slot -> slot.getGameTypeEnum() == game).forEach(this::retire);
    }

    public void abort(ArenaSlot<?> instance) {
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
        retiring.forEach(ArenaSlot<?>::dispose);
    }
}
