package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.start.GameExecutionContext;
import ink.ziip.championshipscore.api.schedule.ScheduleManager;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.support.TestObjects;

import java.util.*;

/** Installs the real registry on manager fixtures created without a Bukkit plugin loader. */
public final class ParticipantFixture {
    private final ParticipantRegistry registry = new ParticipantRegistry();

    public ParticipantFixture(GameManager manager) throws ReflectiveOperationException {
        TestObjects.set(manager, "participants", registry);
    }

    public void claim(BaseGameInstance area, UUID... ids) {
        claim(area, List.of(), List.of(ids));
    }

    public void claim(BaseGameInstance area, List<ChampionshipTeam> teams, Collection<UUID> ids) {
        registry.claim(area, teams, ids, false);
    }

    public static GameExecutionContext registerEvent(ChampionshipsCore plugin, GameTypeEnum game)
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
                    public void track(BaseGameInstance instance) {
                        if (instance.getGameTypeEnum() != game
                                || !context.equals(instance.getExecutionContext()))
                            throw new AssertionError("Wrong scoring run");
                    }
                };
        TestObjects.set(plugin, "scheduleManager", schedule);
        return context;
    }

    public void spectating(UUID id, BaseGameInstance area, boolean spectator) {
        registry.presence.participantSpectating(id, area, spectator);
    }

    public void clear() {
        registry.clear();
    }
}
