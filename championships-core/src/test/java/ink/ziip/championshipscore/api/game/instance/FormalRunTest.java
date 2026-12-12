package ink.ziip.championshipscore.api.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.daily.DailyManager;
import ink.ziip.championshipscore.api.event.*;
import ink.ziip.championshipscore.api.game.battlebox.BattleBoxManager;
import ink.ziip.championshipscore.api.game.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.api.game.battlebox.runtime.BattleBoxArea;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.model.*;
import ink.ziip.championshipscore.api.game.start.GameExecutionContext;
import ink.ziip.championshipscore.api.rank.RankManager;
import ink.ziip.championshipscore.api.schedule.RoundSchedule;
import ink.ziip.championshipscore.api.schedule.ScheduleManager;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.bukkit.*;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.*;

import java.util.*;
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
            super(null);
        }

        public void releaseInstanceParticipants(BaseGameInstance inst) {}

        @Override
        public void onInstancePreparationStarted(BaseGameInstance area) {}
    }

    static class Round extends RoundSchedule {
        List<Area> areas;

        Round(ChampionshipsCore plugin) {
            super(plugin, GAME);
        }

        void open(Area... copies) {
            enabled = true;
            areas = List.of(copies);
            startRound();
        }

        @Override
        protected CompletionStage<Boolean> openRound() {
            areas.forEach(scheduleManager::track);
            return CompletableFuture.completedFuture(true);
        }
    }

    static class SM extends ScheduleManager {
        SM(ChampionshipsCore plugin) {
            super(plugin);
        }

        @Override
        public void releaseSchedule(GameTypeEnum game) {}

        int count;

        @Override
        public void settleEventRound(
                GameTypeEnum type,
                List<BaseGameInstance> finished,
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

        public CompletionStage<Boolean> addPlayerPointsBatch(
                Collection<PointSubmission> s, GameExecutionContext ctx) {
            submitted += s.size();
            return result;
        }
    }

    static class Team extends ChampionshipTeam {
        Team(int id) {
            super(id, "T" + id, "red", "#123456", null);
        }
    }

    static class Area extends BattleBoxArea {
        Area() {
            super(null, null);
        }

        public void removeAllPlayers() {}

        public void resetPlayerHealthFoodEffectLevelInventory() {}

        public void changeGameModelForAllGamePlayers(GameMode m) {}

        public void resetGame() {
            transitionTo(GameStageEnum.WAITING);
        }

        protected void announceGameEnd(String t, String s) {}

        protected void logGame(java.util.logging.Level l, String e, String m) {}

        protected void forEachSettlementRecipient(
                java.util.function.BiConsumer<UUID, ChampionshipTeam> s) {
            s.accept(UUID.randomUUID(), leftChampionshipTeam);
        }

        void init(ChampionshipsCore core) throws Exception {
            set(this, "plugin", core);
            gameTypeEnum = GAME;
            set(this, "gameStageEnum", GameStageEnum.WAITING);
            prepareRunMode(GameRunMode.EVENT);
            applyExecutionContext(GameExecutionContext.formalRun(UUID.randomUUID()));
            transitionTo(GameStageEnum.LOADING);
            transitionTo(GameStageEnum.PREPARATION);
            transitionTo(GameStageEnum.COUNTDOWN);
            rightChampionshipTeam = new Team(1);
            leftChampionshipTeam = new Team(2);
            set(this, "gameConfig", allocate(BattleBoxConfig.class));
            set(this, "playerPoints", new HashMap<>());
            set(this, "mapLifecycle", new GameMapLifecycle(this));
            set(this, "countdownBlockDisappearance", new CountdownBlockDisappearance(core, this));
            set(this, "bossBars", new HashMap<>());
            set(this, "spectators", new HashSet<>());
        }
    }

    enum Scenario {
        WITHDRAW,
        REJECTED,
        EXCEPTION,
        DELAYED,
        REOPENED,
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
        var areas = new BattleBoxManager(core);
        set(
                areas,
                "instancesByMap",
                new ConcurrentHashMap<>(Map.of("test", List.of(first, second))));
        set(gm, "areaManagers", Map.of(GAME, areas));
        assertThrows(IllegalStateException.class, () -> first.transitionTo(GameStageEnum.WAITING));
        if (scenario == Scenario.EMPTY) {
            round.open();
            assertFalse(round.isEnabled());
            assertEquals(0, sm.count);
            return;
        }
        if (scenario == Scenario.WITHDRAW) {
            round.open(first, second);
            rank.result = CompletableFuture.completedFuture(true);
            assertEquals(
                    GameManager.GameStopResult.PRE_START_ABORTED,
                    gm.stopGameInstance(first, "review").toCompletableFuture().join());
            assertEquals(GameStageEnum.WAITING, first.getGameStageEnum());
            second.transitionTo(GameStageEnum.PROGRESS);
            second.endGame();
            assertEquals(1, sm.count);
            assertEquals(1, events.size());
            assertSame(second, events.getFirst().getGameInstance());
        } else {
            if (scenario == Scenario.PARTIAL_FAILURE) round.open(first, second);
            else round.open(second);
            rank.result = new CompletableFuture<>();
            second.transitionTo(GameStageEnum.PROGRESS);
            second.endGame();
            assertEquals(1, rank.submitted);
            assertEquals(0, sm.count);
            switch (scenario) {
                case DELAYED -> {
                    assertTrue(events.isEmpty());
                    rank.result.complete(true);
                    second.settleLocalGame(null);
                    assertEquals(1, events.size());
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
            if (scenario == Scenario.PARTIAL_FAILURE)
                assertEquals(GameStageEnum.WAITING, first.getGameStageEnum());
            assertTrue(events.isEmpty());
            assertFalse(round.isEnabled());
            assertEquals(GameStageEnum.WAITING, second.getGameStageEnum());
            assertEquals(0, sm.count);
        }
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
        var dao =
                proxy(
                        ink.ziip.championshipscore.database.rank.RankDao.class,
                        (p, m, a) -> {
                            if (m.getName().equals("getGameStatusList")) return Optional.empty();
                            throw new AssertionError("unexpected method " + m);
                        });
        var logger = java.util.logging.Logger.getAnonymousLogger();
        set(core, "logger", logger);
        var journal =
                field(RankManager.class, "pendingPointTransactions")
                        .getType()
                        .getDeclaredConstructor(
                                java.nio.file.Path.class, java.util.logging.Logger.class);
        journal.setAccessible(true);
        set(
                rank,
                "pendingPointTransactions",
                journal.newInstance(java.nio.file.Path.of("unused"), logger));
        set(rank, "rankDao", dao);
        set(rank, "plugin", core);
        set(sm, "plugin", core);
        set(gm, "enabledGames", EnumSet.allOf(GameTypeEnum.class));
        try (var tasks =
                new ink.ziip.championshipscore.util.concurrent.LifecycleTasks("review", 8)) {
            tasks.start();
            set(rank, "rankTasks", tasks);
            sm.requestFinale(
                    GameTypeEnum.Dodgebolt,
                    null,
                    null,
                    null,
                    proxy(org.bukkit.command.CommandSender.class, (p, m, a) -> null),
                    false);
            tasks.submit(() -> {}).join();
            queued.forEach(Runnable::run);
            assertFalse(sm.isFinaleRunning(GameTypeEnum.Dodgebolt));
        }
    }
}
