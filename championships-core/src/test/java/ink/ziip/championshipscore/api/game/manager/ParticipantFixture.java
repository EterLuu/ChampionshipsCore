package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.schedule.ScheduleManager;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.support.TestObjects;

import java.util.*;
import java.util.concurrent.CompletableFuture;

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

    public static UUID registerEvent(ChampionshipsCore plugin, GameTypeEnum game)
            throws ReflectiveOperationException {
        UUID runId = UUID.randomUUID();
        var schedule =
                new ScheduleManager(plugin) {
                    @Override
                    public void track(BaseGameInstance instance) {
                        if (instance.getGameTypeEnum() != game
                                || !runId.equals(instance.getExecutionContext().ownerSessionId()))
                            throw new AssertionError("Wrong scoring run");
                        instance.observeRun(outcome -> {});
                    }
                };
        TestObjects.set(
                schedule, "scoringRuns", Map.of(game, CompletableFuture.completedFuture(runId)));
        TestObjects.set(plugin, "scheduleManager", schedule);
        return runId;
    }

    public void clear() {
        registry.clear();
    }
}
