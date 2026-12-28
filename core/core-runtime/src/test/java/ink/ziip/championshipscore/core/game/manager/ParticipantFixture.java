package ink.ziip.championshipscore.core.game.manager;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.schedule.ScheduleManager;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestObjects;

import java.util.*;

/** Installs the real registry on manager fixtures created without a Bukkit plugin loader. */
public final class ParticipantFixture {
    private final ParticipantRegistry registry = new ParticipantRegistry();

    public ParticipantFixture(GameManager manager) throws ReflectiveOperationException {
        TestObjects.set(manager, "participants", registry);
    }

    public void claim(ArenaSlot<?> area, UUID... ids) {
        claim(area, List.of(), List.of(ids));
    }

    public void claim(ArenaSlot<?> area, List<ChampionshipTeam> teams, Collection<UUID> ids) {
        registry.claim(area, teams, ids, false);
    }

    public static GameExecutionContext registerEvent(RuntimePlugin plugin, GameTypeEnum game)
            throws ReflectiveOperationException {
        var context = GameExecutionContext.formalRun(UUID.randomUUID(), UUID.randomUUID(), 1);
        var schedule =
                new ScheduleManager(plugin) {
                    @Override
                    public int roundNumber(GameTypeEnum type) {
                        return type == game ? 1 : 0;
                    }

                    @Override
                    public GameExecutionContext formalRound(GameTypeEnum type) {
                        return type == game ? context : null;
                    }

                    @Override
                    public void track(ArenaSlot<?> instance) {
                        if (instance.getGameTypeEnum() != game
                                || !context.equals(instance.getExecutionContext()))
                            throw new AssertionError("Wrong scoring run");
                    }
                };
        TestObjects.set(plugin, "scheduleManager", schedule);
        return context;
    }

    public void spectating(UUID id, ArenaSlot<?> area, boolean spectator) {
        if (spectator) registry.presence.sideline(id, area, SidelineReason.ELIMINATED);
        else registry.presence.returnToField(id, area);
    }

    public void clear() {
        registry.clear();
    }

    public Runnable claimForNextRound(ArenaSlot<?> area, UUID player) {
        var admission = registry.claim(area, List.of(), List.of(player), true);
        return () -> registry.release(admission, ParticipantRegistry.Exit.NEXT_ROUND);
    }

    public void endEvent(GameTypeEnum game) {
        registry.endEvent(game);
    }
}
