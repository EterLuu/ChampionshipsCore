package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.event.*;
import ink.ziip.championshipscore.core.event.TeamGameEndEvent;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.instance.RunResult;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.EventRoster;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.game.start.RoundMap;
import ink.ziip.championshipscore.core.rank.PointSubmission;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.core.schedule.RoundSchedule;
import ink.ziip.championshipscore.core.schedule.ScheduleManager;
import ink.ziip.championshipscore.games.battlebox.BattleBoxManager;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.battlebox.runtime.BattleBoxSession;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.*;

import java.util.*;
import java.util.List;
import java.util.concurrent.*;

class FormalRunTest {
    Object previous;

    @BeforeEach
    void saveServer() throws Exception {
        previous = field(Bukkit.class, "server").get(null);
    }

    @AfterEach
    void restoreServer() throws Exception {
        field(Bukkit.class, "server").set(null, previous);
    }

    static final GameTypeEnum GAME = GameTypeEnum.BattleBox;

    static class GM extends GameManager {
        GM() {
            super(null, GameModule::createAll);
        }

        public void releaseInstanceParticipants(ArenaSlot<?> inst) {}
    }

    static class Round extends RoundSchedule {
        List<Area> areas;

        Round(ChampionshipsCore plugin) {
            super(plugin, plugin.getScheduleManager(), GAME);
        }

        void open(Area... copies) throws Exception {
            set(
                    this,
                    "selection",
                    new EventStartSelection(
                            GAME, List.of(RoundMap.single("arena")), new EventRoster(List.of())));
            enabled = true;
            areas = List.of(copies);
            var schedules = (SM) scheduleManager;
            schedules.owner =
                    GameExecutionContext.formalRun(UUID.randomUUID(), schedules.scoringRun, 1);
            areas.forEach(area -> area.applyExecutionContext(schedules.owner));
            startRound();
        }

        @Override
        protected CompletionStage<Boolean> openRound() {
            areas.forEach(scheduleManager::track);
            return CompletableFuture.completedFuture(true);
        }
    }

    static class SM extends ScheduleManager {
        final UUID scoringRun = UUID.randomUUID();
        GameExecutionContext owner;

        SM(ChampionshipsCore plugin) {
            super(plugin);
        }

        @Override
        public GameExecutionContext formalRound(GameTypeEnum game) {
            return owner;
        }

        @Override
        public void releaseSchedule(GameTypeEnum game) {
            owner = null;
        }

        int count;

        @Override
        public void settleEventRound(
                GameTypeEnum type,
                List<ArenaSlot<?>> finished,
                boolean next,
                Runnable cb,
                long ticks) {
            assertEquals(1, finished.size());
            count++;
        }
    }

    static class Rank extends RankManager {
        Rank() {
            super(null);
        }

        CompletableFuture<Boolean> result;
        int submitted;
        CompletableFuture<List<Map.Entry<ChampionshipTeam, Double>>> board;

        @Override
        public CompletionStage<List<Map.Entry<ChampionshipTeam, Double>>> freshTeamLeaderboard() {
            return board = new CompletableFuture<>();
        }

        public CompletionStage<Boolean> addPlayerPointsBatch(
                Collection<PointSubmission> s, GameExecutionContext ctx) {
            submitted += s.size();
            return result;
        }
    }

    static class Team extends ChampionshipTeam {
        Team(int id) {
            super(id, "T" + id, "red", "#123456", Set.of(new UUID(id, 1)), null);
        }
    }

    static class Area extends ArenaSlot<BattleBoxConfig> {
        void stage(GameStageEnum stage) {
            transitionTo(stage);
        }

        void finishRemote() {
            finishRemoteGame(null);
        }

        void settleAgain() {
            settleLocalGame(null, () -> fail("duplicate result"));
        }

        Area() {
            super(null, GAME, null, BattleBoxSession::new);
        }

        public void resetParticipants() {}

        public void setParticipantMode(GameMode m) {}

        CompletableFuture<Boolean> restore;
        RuntimeException resetFailure;

        public void resetArea() {
            if (resetFailure != null) throw resetFailure;
            if (restore == null) return;
            try {
                set(
                        field(ArenaSlot.class, "mapLifecycle").get(this),
                        "activeMapOperation",
                        restore);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
        }

        protected void announceGameEnd(String t, String s) {
            announcements++;
        }

        int announcements;

        protected void logGame(java.util.logging.Level l, String e, String m) {}

        protected void forEachSettlementRecipient(
                java.util.function.BiConsumer<UUID, ChampionshipTeam> s) {
            s.accept(UUID.randomUUID(), getLeftChampionshipTeam());
        }

        void init(ChampionshipsCore core) throws Exception {
            set(this, "plugin", core);
            gameTypeEnum = GAME;
            set(this, "gameStageEnum", GameStageEnum.WAITING);
            prepareRunMode(GameRunMode.EVENT);
            transitionTo(GameStageEnum.LOADING);
            transitionTo(GameStageEnum.PREPARATION);
            transitionTo(GameStageEnum.COUNTDOWN);

            set(this, "gameConfig", allocate(BattleBoxConfig.class));
            InstanceFixture.enablePairedReset(this);
            var session =
                    new BattleBoxSession(
                            InstanceFixture.request(
                                    this, List.of(new Team(1), new Team(2)), List.of())) {
                        @Override
                        public void onSettlementStarted() {}
                    };
            set(this, "activeSession", session);
        }
    }

    enum Scenario {
        WITHDRAW,
        WITHDRAW_DELAYED,
        WITHDRAW_FAILED,
        GOAL_COUNTDOWN,
        ROUND_COUNTDOWN,
        REJECTED,
        EXCEPTION,
        DELAYED,
        REOPENED,
        LATE_FINISH,
        LATE_FINISH_AFTER_REOPEN,
        EMPTY,
        PARTIAL_FAILURE
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(Scenario.class)
    void onlyDurableCurrentRunsCanAdvance(Scenario scenario) throws Exception {
        var core = allocate(ChampionshipsCore.class);
        var gm = allocate(GM.class);
        var queued = new java.util.ArrayDeque<Runnable>();
        var scheduler =
                proxy(
                        org.bukkit.scheduler.BukkitScheduler.class,
                        (p, m, a) -> {
                            if (m.getName().equals("runTask")) queued.add((Runnable) a[1]);
                            return null;
                        });
        set(
                core,
                "server",
                proxy(
                        Server.class,
                        (p, m, a) -> m.getName().equals("getScheduler") ? scheduler : null));
        set(core, "logger", java.util.logging.Logger.getAnonymousLogger());
        var sm = new SM(core);
        var rank = allocate(Rank.class);
        set(core, "gameManager", gm);
        set(core, "scheduleManager", sm);
        set(core, "rankManager", rank);
        set(core, "dailyManager", new DailyManager(core, null));
        var round = new Round(core);
        set(sm, "schedules", Map.of(GAME, round));
        var events = new ArrayList<TeamGameEndEvent>();
        var pm =
                proxy(
                        PluginManager.class,
                        (p, m, a) -> {
                            if (m.getName().equals("callEvent"))
                                events.add((TeamGameEndEvent) a[0]);
                            return null;
                        });
        field(Bukkit.class, "server")
                .set(
                        null,
                        proxy(
                                Server.class,
                                (p, m, a) ->
                                        switch (m.getName()) {
                                            case "isPrimaryThread" -> true;
                                            case "getPluginManager" -> pm;
                                            default -> null;
                                        }));
        var first = allocate(Area.class);
        first.init(core);
        var second = allocate(Area.class);
        second.init(core);
        class RegisteredMaps extends BattleBoxManager {
            RegisteredMaps() {
                super(core);
                registerMapInstances("test", List.of(first, second));
            }
        }
        var areas = new RegisteredMaps();
        set(gm, "areaManagers", Map.of(GAME, areas));
        assertThrows(IllegalStateException.class, () -> first.stage(GameStageEnum.WAITING));
        if (scenario == Scenario.EMPTY) {
            round.open();
            assertFalse(round.isEnabled());
            assertEquals(0, sm.count);
            return;
        }
        if (scenario == Scenario.LATE_FINISH || scenario == Scenario.LATE_FINISH_AFTER_REOPEN) {
            round.open(first);
            first.stage(GameStageEnum.PROGRESS);
            var oldRun = first.currentRun();
            round.endSchedule();
            boolean reopened = scenario == Scenario.LATE_FINISH_AFTER_REOPEN;
            if (reopened) round.open(second);
            InstanceFixture.beginSettlement(first);
            first.finishRemote();
            assertEquals(RunResult.FINISHED, oldRun.result().join());
            assertTrue(oldRun.restoration().isDone());
            assertTrue(oldRun.restoration().join());
            assertEquals(GameStageEnum.WAITING, first.getGameStageEnum());
            assertEquals(reopened, round.isEnabled());
            assertEquals(GameStageEnum.COUNTDOWN, second.getGameStageEnum());
            assertEquals(0, sm.count);
            assertEquals(0, rank.submitted);
            return;
        }
        if (scenario == Scenario.WITHDRAW_DELAYED || scenario == Scenario.WITHDRAW_FAILED) {
            round.open(first, second);
            first.restore = new CompletableFuture<>();
            var withdrawn = first.currentRun();
            var stop = gm.stopGameInstance(first, "review").toCompletableFuture();
            assertFalse(stop.isDone());
            assertEquals(RunResult.WITHDRAWN, withdrawn.result().join());
            assertFalse(withdrawn.restoration().isDone());
            rank.result = CompletableFuture.completedFuture(true);
            second.stage(GameStageEnum.PROGRESS);
            second.endGame();
            assertEquals(0, sm.count);
            if (scenario == Scenario.WITHDRAW_DELAYED) {
                first.restore.complete(true);
                assertEquals(GameManager.GameStopResult.PRE_START_ABORTED, stop.join());
                assertEquals(1, sm.count);
            } else {
                first.restore.complete(false);
                assertEquals(GameManager.GameStopResult.FAILED, stop.join());
                assertFalse(round.isEnabled());
                assertEquals(0, sm.count);
            }
            assertEquals(RunResult.WITHDRAWN, withdrawn.result().join());
            assertEquals(1, rank.submitted);
            return;
        }
        if (scenario == Scenario.GOAL_COUNTDOWN || scenario == Scenario.ROUND_COUNTDOWN) {
            round.open(first);
            assertFalse(first.currentRun().hasStarted());
            first.stage(GameStageEnum.PROGRESS);
            if (scenario == Scenario.ROUND_COUNTDOWN) first.stage(GameStageEnum.STOPPING);
            first.stage(GameStageEnum.COUNTDOWN);
            assertTrue(first.currentRun().hasStarted());
            rank.result = new CompletableFuture<>();
            assertEquals(
                    GameManager.GameStopResult.SETTLEMENT_STARTED,
                    gm.stopGameInstance(first, "review").toCompletableFuture().join());
            assertEquals(GameStageEnum.END, first.getGameStageEnum());
            assertTrue(first.isPostGamePending());
            assertEquals(1, rank.submitted);
            assertEquals(
                    GameManager.GameStopResult.NOT_ACTIVE,
                    gm.stopGameInstance(first, "review").toCompletableFuture().join());
            rank.result.complete(true);
            assertEquals(1, events.size());
            assertEquals(1, first.announcements);
            assertEquals(1, sm.count);
            assertEquals(
                    GameManager.GameStopResult.NOT_ACTIVE,
                    gm.stopGameInstance(first, "review").toCompletableFuture().join());
            assertEquals(1, rank.submitted);
            first.completePostGame(false);
            assertEquals(GameStageEnum.WAITING, first.getGameStageEnum());
            assertFalse(first.currentRun().hasStarted());
            return;
        }
        if (scenario == Scenario.WITHDRAW) {
            round.open(first, second);
            rank.result = CompletableFuture.completedFuture(true);
            assertEquals(
                    GameManager.GameStopResult.PRE_START_ABORTED,
                    gm.stopGameInstance(first, "review").toCompletableFuture().join());
            assertEquals(GameStageEnum.WAITING, first.getGameStageEnum());
            second.stage(GameStageEnum.PROGRESS);
            second.endGame();
            assertEquals(1, sm.count);
            assertEquals(1, events.size());
            assertEquals(1, second.announcements);
            assertSame(second, events.getFirst().getGameInstance());
        } else {
            if (scenario == Scenario.PARTIAL_FAILURE) round.open(first, second);
            else round.open(second);
            rank.result = new CompletableFuture<>();
            second.stage(GameStageEnum.PROGRESS);
            second.endGame();
            assertEquals(1, rank.submitted);
            assertEquals(0, second.announcements);
            assertEquals(0, sm.count);
            var settlingRun = second.currentRun();
            switch (scenario) {
                case DELAYED -> {
                    assertTrue(events.isEmpty());
                    var run = second.currentRun();
                    rank.result.complete(true);
                    assertTrue(run.isCurrent());
                    assertFalse(run.restoration().isDone());
                    second.settleAgain();
                    assertEquals(1, events.size());
                    assertEquals(1, second.announcements);
                    assertEquals(1, sm.count);
                    return;
                }
                case REOPENED -> {
                    round.endSchedule();
                    second.abortAndReset().join();
                    second.init(core);
                    round.open(second);
                    rank.result.complete(true);
                    assertTrue(round.isEnabled());
                    assertTrue(events.isEmpty());
                    assertEquals(0, sm.count);
                    assertEquals(GameStageEnum.COUNTDOWN, second.getGameStageEnum());
                    return;
                }
                case EXCEPTION ->
                        rank.result.completeExceptionally(new IllegalStateException("disk full"));
                default -> rank.result.complete(false);
            }
            assertEquals(RunResult.FAILED, settlingRun.result().getNow(null));
            assertTrue(settlingRun.restoration().getNow(false));
            if (scenario == Scenario.PARTIAL_FAILURE)
                assertEquals(GameStageEnum.WAITING, first.getGameStageEnum());
            assertTrue(events.isEmpty());
            assertFalse(round.isEnabled());
            assertEquals(GameStageEnum.WAITING, second.getGameStageEnum());
            assertEquals(0, sm.count);
        }
    }

    @Test
    void emergencyStopTriesAllFormalCopiesAndLeavesStandaloneCopiesAlone() throws Exception {
        var core = allocate(ChampionshipsCore.class);
        var games = allocate(GM.class);
        set(core, "gameManager", games);
        set(core, "dailyManager", new DailyManager(core, null));
        field(Bukkit.class, "server")
                .set(
                        null,
                        proxy(
                                Server.class,
                                (p, m, a) -> m.getName().equals("isPrimaryThread") ? true : null));
        var broken = allocate(Area.class);
        var other = allocate(Area.class);
        var standalone = allocate(Area.class);
        var replacement = allocate(Area.class);
        var delayed = allocate(Area.class);
        delayed.restore = new CompletableFuture<>();
        for (var area : List.of(broken, other, standalone, replacement, delayed)) {
            area.init(core);
            InstanceFixture.beginSettlement(area);
        }
        gameMode(standalone, GameRunMode.GAME);
        var failure = new IllegalStateException("first copy failed");
        broken.resetFailure = failure;
        class Maps extends BattleBoxManager {
            Maps() {
                super(core);
                registerMapInstances(
                        "arena", List.of(broken, other, standalone, replacement, delayed));
            }
        }
        set(games, "areaManagers", Map.of(GAME, new Maps()));
        var snapshot = games.formalArenas(GAME);
        replacement.completePostGame(false);
        replacement.init(core);
        var fresh = replacement.currentRun();
        var stop = snapshot.stop().toCompletableFuture();
        assertTrue(fresh.isCurrent());
        assertEquals(GameStageEnum.COUNTDOWN, replacement.getGameStageEnum());
        assertFalse(stop.isDone());
        delayed.restore.complete(true);
        assertSame(failure, assertThrows(CompletionException.class, stop::join).getCause());
        assertEquals(GameStageEnum.WAITING, other.getGameStageEnum());
        assertTrue(standalone.isPostGamePending());
    }

    @Test
    void failedQueryReleasesFinaleSelection() throws Exception {
        var core = allocate(ChampionshipsCore.class);
        var gm = allocate(GM.class);
        var queued = new java.util.ArrayDeque<Runnable>();
        var scheduler =
                proxy(
                        org.bukkit.scheduler.BukkitScheduler.class,
                        (p, m, a) -> {
                            if (m.getName().equals("runTask")) queued.add((Runnable) a[1]);
                            return null;
                        });
        set(
                core,
                "server",
                proxy(
                        Server.class,
                        (p, m, a) -> m.getName().equals("getScheduler") ? scheduler : null));
        set(core, "logger", java.util.logging.Logger.getAnonymousLogger());
        var sm = new SM(core);
        var rank = allocate(Rank.class);
        set(core, "gameManager", gm);
        set(core, "scheduleManager", sm);
        set(core, "rankManager", rank);
        set(gm, "areaManagers", Map.of());
        set(gm, "enabledGames", EnumSet.allOf(GameTypeEnum.class));
        var sender = proxy(org.bukkit.command.CommandSender.class, (p, m, a) -> null);
        for (var game :
                List.of(
                        GameTypeEnum.Dodgebolt,
                        GameTypeEnum.DragonEggCarnival,
                        GameTypeEnum.SulfurSoccer)) {
            sm.requestFinale(game, null, null, null, sender, false);
            assertTrue(sm.isFinaleRunning(game));
            rank.board.completeExceptionally(new IllegalStateException("rank query failed"));
            var oldCallback = queued.removeFirst();
            assertTrue(sm.stopFormalEvent(game));
            sm.requestFinale(game, null, null, null, sender, false);
            oldCallback.run();
            assertTrue(sm.isFinaleRunning(game));
            rank.board.completeExceptionally(new IllegalStateException("rank query failed"));
            queued.removeFirst().run();
            assertFalse(sm.isFinaleRunning(game));
        }
    }
}
