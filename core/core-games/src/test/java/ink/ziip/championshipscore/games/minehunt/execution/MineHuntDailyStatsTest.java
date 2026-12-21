package ink.ziip.championshipscore.games.minehunt.execution;

import static ink.ziip.championshipscore.core.daily.stats.DailyMetric.*;
import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.daily.DailySession;
import ink.ziip.championshipscore.core.daily.DailySessionFixture;
import ink.ziip.championshipscore.core.daily.stats.DailyLeaderboardEntry;
import ink.ziip.championshipscore.core.daily.stats.DailyMetric;
import ink.ziip.championshipscore.core.daily.stats.DailyStatsManager;
import ink.ziip.championshipscore.core.daily.stats.DailyStatsSnapshot;
import ink.ziip.championshipscore.core.database.daily.DailyStatsFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.games.minehunt.config.MineHuntConfig;
import ink.ziip.championshipscore.games.minehunt.runtime.*;
import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntReplayEngine;
import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntSettlement;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.TimeUnit;

@ExtendWith(ConfigurationStateExtension.class)
class MineHuntDailyStatsTest {
    private final UUID runner = UUID.randomUUID(),
            hunter = UUID.randomUUID(),
            other = UUID.randomUUID();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void localAndRemoteCommitSameCountersAndPersonalBest(boolean remote, @TempDir Path directory)
            throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "playerManager", mock(PlayerManager.class));
        var manager = new DailyStatsManager(plugin);
        var dao = DailyStatsFixture.sqlite(directory.resolve("stats.db"));
        set(manager, "statsDao", dao);
        manager.load();
        try {
            settle(manager, remote, runner, null);
            for (long time : List.of(65000L, 61023L, 62000L, 66000L)) {
                var run = new MineHuntReplayEngine(Set.of(runner), Set.of(hunter));
                run.death(hunter, runner, 100);
                settle(manager, remote, runner, run.dragonSlain(time).orElseThrow());
            }
            var second = new MineHuntReplayEngine(Set.of(other), Set.of(hunter));
            settle(manager, remote, other, second.dragonSlain(60456).orElseThrow());
            var forfeit = new MineHuntReplayEngine(Set.of(runner), Set.of(hunter));
            settle(manager, remote, runner, forfeit.forfeit(hunter, 5).orElseThrow());
            var eliminated = new MineHuntReplayEngine(Set.of(runner), Set.of(hunter));
            settle(manager, remote, runner, eliminated.death(runner, hunter, 15).orElseThrow());
            manager.afterPendingWrites().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertResults(manager.snapshot());
            assertEquals(4, dao.getPlayerRecords().size());
            manager.reloadFromDatabase().toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertResults(manager.snapshot());
        } finally {
            manager.unload();
        }
    }

    private void assertResults(DailyStatsSnapshot stats) {
        assertEquals(6, stats.stat(runner, GameTypeEnum.MineHunt).gamesPlayed());
        assertEquals(5, stats.metricValue(runner, null, MINEHUNT_WINS));
        assertEquals(5, stats.metricValue(runner, "minehunt", MINEHUNT_RUNNER_WINS));
        assertEquals(4, stats.metricValue(runner, null, MINEHUNT_RUNNER_KILLS));
        assertEquals(1, stats.metricValue(hunter, null, MINEHUNT_HUNTER_WINS));
        assertEquals(1, stats.metricValue(hunter, null, MINEHUNT_HUNTER_ELIMINATIONS));
        assertEquals(0, stats.metricValue(hunter, null, MINEHUNT_RUNNER_WINS));
        assertTrue(stats.metricValues(hunter, null, MINEHUNT_FASTEST_DRAGON).isEmpty());
        assertEquals(
                List.of(61023D, 62000D, 65000D),
                stats.metricValues(runner, null, MINEHUNT_FASTEST_DRAGON));
        assertEquals(
                "1:01.023",
                DailyMetric.format(
                        MINEHUNT_FASTEST_DRAGON,
                        stats.metricValue(runner, null, MINEHUNT_FASTEST_DRAGON)));
        var leaders = stats.leaderboard(MINEHUNT_FASTEST_DRAGON, null);
        assertEquals(
                List.of(other, runner),
                leaders.stream().map(DailyLeaderboardEntry::player).toList());
        assertEquals(leaders, stats.leaderboard(MINEHUNT_FASTEST_DRAGON.boardId("minehunt")));
        assertEquals(runner, stats.leaderboard(MINEHUNT_WINS, null).getFirst().player());
        assertEquals(
                hunter, stats.leaderboard(MINEHUNT_HUNTER_ELIMINATIONS, null).getFirst().player());
        assertEquals(1, stats.leaderboard(MINEHUNT_HUNTER_ELIMINATIONS, null).size());
    }

    private void settle(
            DailyStatsManager manager, boolean remote, UUID player, MineHuntSettlement result)
            throws Exception {
        var id = UUID.randomUUID();
        ArenaSlot<?> slot;
        if (remote) {
            var workerSlot = allocate(RemoteMineHuntSlot.class);
            set(workerSlot, "matchId", id);
            set(workerSlot, "epoch", 1L);
            if (result != null) {
                var payload =
                        new MineHuntManifestPayload(
                                MineHuntSettings.defaults(),
                                Set.of(player),
                                Set.of(hunter),
                                Map.of());
                var manifest =
                        new MatchManifest(
                                13,
                                id,
                                1,
                                100,
                                "world-1",
                                MatchRunMode.DAILY,
                                0,
                                "config",
                                payload,
                                WorldBorderSpec.defaults(GameType.MINEHUNT),
                                List.of(
                                        new TeamSnapshot(1, "R", "RED", "#ff0000", List.of(player)),
                                        new TeamSnapshot(
                                                2, "H", "GREEN", "#00ff00", List.of(hunter))),
                                List.of(
                                        new PlayerSnapshot(
                                                player, "run", ParticipantRole.PLAYER, 1),
                                        new PlayerSnapshot(
                                                hunter, "hunt", ParticipantRole.PLAYER, 2)),
                                null);
                workerSlot.acceptResult(
                        MatchMessages.event(
                                        id,
                                        1,
                                        1,
                                        MatchEventType.FINISHED,
                                        result.attributes(),
                                        Clock.systemUTC())
                                .withSlot("minehunt"),
                        manifest);
            }
            slot = workerSlot;
        } else {
            slot = allocate(MineHuntSlot.class);
            var local = allocate(MineHuntSession.class);
            set(local, "result", result);
            set(slot, "activeSession", local);
        }
        set(slot, "gameConfig", allocate(MineHuntConfig.class));
        var runners = new ChampionshipTeam(1, "runner", "RED", "#ff0000", Set.of(player), null) {};
        var hunters =
                new ChampionshipTeam(2, "hunter", "GREEN", "#00ff00", Set.of(hunter), null) {};
        var session =
                new DailySession(
                        id,
                        GameTypeEnum.MineHunt,
                        "minehunt",
                        slot,
                        List.of(runners, hunters),
                        Set.of(player, hunter),
                        1L);
        DailySessionFixture.recordMatch(manager, session, Map.of());
        DailySessionFixture.recordMatch(manager, session, Map.of());
    }
}
