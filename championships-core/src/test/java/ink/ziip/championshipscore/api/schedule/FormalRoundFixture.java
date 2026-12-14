package ink.ziip.championshipscore.api.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.start.GameExecutionContext;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Advances real schedule registrations without depending on the Paper countdown clock. */
public final class FormalRoundFixture {
    private final GameTypeEnum game;
    private final ScheduleManager schedule;
    private final RoundSchedule rounds;
    private final Map<GameTypeEnum, ScheduleManager.Registration> active =
            new EnumMap<>(GameTypeEnum.class);
    private final CompletableFuture<UUID> scoringRun =
            CompletableFuture.completedFuture(UUID.randomUUID());

    public FormalRoundFixture(ChampionshipsCore plugin, GameTypeEnum game) throws Exception {
        this.game = game;
        schedule = allocate(ScheduleManager.class);
        set(plugin, "scheduleManager", schedule);
        rounds = new RoundSchedule(plugin, schedule, game);
        set(schedule, "schedules", Map.of(game, rounds));
        set(schedule, "registrations", active);
        reopen();
    }

    public GameExecutionContext round(int number) {
        rounds.subRound = number;
        return schedule.formalRound(game);
    }

    public GameExecutionContext reopen() {
        active.put(game, new ScheduleManager.Registration(scoringRun));
        return round(1);
    }
}
