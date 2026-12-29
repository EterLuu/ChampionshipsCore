package ink.ziip.championshipscore.core.schedule;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.GameManagerFixture;
import ink.ziip.championshipscore.core.game.start.EventRoster;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.game.start.RoundMap;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.scheduler.*;
import org.junit.jupiter.api.Test;

import java.lang.reflect.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.logging.Logger;

class RoundScheduleTest {
    private static final EventStartSelection SINGLE =
            new EventStartSelection(
                    GameTypeEnum.AceRace,
                    List.of(RoundMap.single("Chosen")),
                    new EventRoster(List.of()));

    @Test
    void pairedPlansReuseOneMapForExactlyTheAvailableOpponents() {
        for (var game :
                List.of(GameTypeEnum.LaserBox, GameTypeEnum.ParkourTag, GameTypeEnum.BattleBox)) {
            assertEquals(
                    Collections.nCopies(3, "A"),
                    FormalEventMapResolver.roundMaps(game, List.of("A", "B"), 4));
            assertEquals(
                    Collections.nCopies(9, "A"),
                    FormalEventMapResolver.roundMaps(game, List.of("A", "B"), 12));
        }
    }

    @Test
    void readyOpeningWaitsTenSecondsEvenWhenRegistrationIsImmediate() throws Exception {
        try (var f = new PreparationFixture()) {
            var schedule =
                    new RoundSchedule(
                            f.plugin, f.plugin.getScheduleManager(), GameTypeEnum.AceRace);
            var rank = allocate(Rank.class);
            rank.next = CompletableFuture.completedFuture(UUID.randomUUID());
            set(f.plugin, "rankManager", rank);
            assertTrue(schedule.startGame(SINGLE));
            f.tick(10);
            assertTrue(f.game.starts.isEmpty());
            f.tick(1);
            assertEquals(1, f.game.starts.size());
        }
    }

    @Test
    void registrationMayTakeLongerThanTheFirstCountdown() throws Exception {
        try (var f = new PreparationFixture()) {
            var schedule =
                    new RoundSchedule(
                            f.plugin, f.plugin.getScheduleManager(), GameTypeEnum.AceRace);
            var rank = allocate(Rank.class);
            rank.next = new CompletableFuture<>();
            set(f.plugin, "rankManager", rank);
            assertTrue(schedule.startGame(SINGLE));
            f.tick(11);
            assertTrue(f.game.starts.isEmpty(), "Waiting for the scoring registration");
            assertTrue(schedule.isEnabled());
            rank.next.complete(UUID.randomUUID());
            assertEquals(1, f.game.starts.size());
        }
    }

    @Test
    void stoppedRegistrationCannotOpenOrCancelTheFollowingSchedule() throws Exception {
        try (var f = new PreparationFixture()) {
            var schedule =
                    new RoundSchedule(
                            f.plugin, f.plugin.getScheduleManager(), GameTypeEnum.AceRace);
            var rank = allocate(Rank.class);
            var original = new CompletableFuture<UUID>();
            rank.next = original;
            set(f.plugin, "rankManager", rank);
            assertTrue(schedule.startGame(SINGLE));
            f.tick(11);
            schedule.endSchedule();
            rank.next = new CompletableFuture<>();
            assertTrue(schedule.startGame(SINGLE));
            f.tick(11);
            original.completeExceptionally(new IllegalStateException("old rejection"));
            assertTrue(schedule.isEnabled());
            assertTrue(f.game.starts.isEmpty());
            rank.next.complete(UUID.randomUUID());
            assertEquals(1, f.game.starts.size());
        }
    }

    @Test
    void failedRegistrationCancelsTheClockWithoutWaitingForAStart() throws Exception {
        try (var f = new PreparationFixture()) {
            var schedule =
                    new RoundSchedule(
                            f.plugin, f.plugin.getScheduleManager(), GameTypeEnum.AceRace);
            var rank = allocate(Rank.class);
            rank.next = new CompletableFuture<>();
            set(f.plugin, "rankManager", rank);
            assertTrue(schedule.startGame(SINGLE));
            rank.next.completeExceptionally(new IllegalStateException("registration failed"));
            f.tick(11);
            assertFalse(schedule.isEnabled());
            assertTrue(f.game.starts.isEmpty());
            assertNull(f.plugin.getScheduleManager().sessionId(GameTypeEnum.AceRace));
        }
    }

    private static final class Rank extends RankManager {
        Rank() {
            super(null);
        }

        CompletableFuture<UUID> next;

        @Override
        public CompletableFuture<UUID> openScoringRun(GameTypeEnum game) {
            return next;
        }
    }

    @Test
    void mapPoliciesKeepOriginalRoundCounts() {
        assertEquals(
                ScheduleWorlds.RoundReset.STATE_ONLY,
                ScheduleWorlds.RoundReset.forGame(GameTypeEnum.FrostHunter));
        var maps = List.of("A", "B");
        for (var game :
                List.of(
                        GameTypeEnum.FrostbiteShowdown,
                        GameTypeEnum.FrostbiteConquest,
                        GameTypeEnum.FrostHunter,
                        GameTypeEnum.RiptideRush,
                        GameTypeEnum.HotyCodyDusky))
            assertEquals(List.of("A", "B", "A"), FormalEventMapResolver.roundMaps(game, maps, 4));
        for (var game : List.of(GameTypeEnum.TNTRun, GameTypeEnum.LaserShowdown))
            assertEquals(List.of("A", "A", "A"), FormalEventMapResolver.roundMaps(game, maps, 4));
        assertEquals(maps, FormalEventMapResolver.roundMaps(GameTypeEnum.SkyWars, maps, 4));
    }

    @Test
    void stoppedRoundSettlementCannotFinishOrPrepareANewSchedule() throws Exception {
        for (int round : new int[] {1, 3}) {
            try (var fixture = new PreparationFixture()) {
                Owner owner = (Owner) fixture.schedule.scheduleManager;
                owner.deferSettlement = true;
                fixture.schedule.subRound = round;
                fixture.schedule.nextRound(List.of());
                Runnable previous = owner.afterSettlement;
                assertNotNull(previous);
                fixture.schedule.endSchedule();
                fixture.schedule.enabled = true;
                fixture.schedule.scheduleGeneration++;
                previous.run();
                assertTrue(fixture.schedule.isEnabled(), "round " + round);
                assertNull(fixture.clock, "Old settlement prepared the new schedule");
                assertTrue(fixture.game.starts.isEmpty());
            }
        }
    }

    @Test
    void readyCourseStillWaitsForTheFullFiveSecondClock() throws Exception {
        try (var fixture = new PreparationFixture()) {
            fixture.schedule.nextRound(List.of());
            fixture.schedule.prepared.complete(true);
            fixture.tick(5);
            assertTrue(fixture.game.starts.isEmpty());
            fixture.tick(1);
            assertEquals(1, fixture.game.starts.size());
            assertEquals(2, fixture.schedule.getSubRound());
        }
    }

    @Test
    void expiredClockWaitsForCourseReadinessAndStartsOnlyOnce() throws Exception {
        try (var fixture = new PreparationFixture()) {
            fixture.schedule.nextRound(List.of());
            fixture.tick(11);
            assertTrue(fixture.game.starts.isEmpty());
            fixture.schedule.prepared.complete(true);
            assertEquals(1, fixture.game.starts.size());
            assertFalse(fixture.schedule.prepared.complete(true));
            assertEquals(1, fixture.game.starts.size());
        }
    }

    @Test
    void stoppedScheduleIgnoresItsOldPreparationAfterANewGenerationBegins() throws Exception {
        try (var fixture = new PreparationFixture()) {
            fixture.schedule.nextRound(List.of());
            fixture.tick(11);
            fixture.schedule.endSchedule();
            fixture.schedule.enabled = true;
            fixture.schedule.scheduleGeneration++;
            fixture.schedule.prepared.complete(true);
            assertTrue(fixture.game.starts.isEmpty());
            assertTrue(fixture.schedule.isEnabled());
        }
    }

    @Test
    void failedPreparationEndsTheScheduleAndDoesNotStartAnUnbuiltCourse() throws Exception {
        try (var fixture = new PreparationFixture()) {
            fixture.schedule.nextRound(List.of());
            fixture.schedule.prepared.completeExceptionally(
                    new IllegalStateException("build failed"));
            fixture.tick(11);
            assertFalse(fixture.schedule.isEnabled());
            assertTrue(fixture.game.starts.isEmpty());
        }
    }

    @Test
    void synchronousPreparationFailureAlsoReleasesTheSchedule() throws Exception {
        try (var fixture = new PreparationFixture()) {
            fixture.schedule.failSynchronously = true;
            assertDoesNotThrow(() -> fixture.schedule.nextRound(List.of()));
            assertFalse(fixture.schedule.isEnabled());
            assertTrue(fixture.game.starts.isEmpty());
        }
    }

    @Test
    void anOldExecutionResultCannotStopTheNewScheduleAndCurrentFailureEndsIt() throws Exception {
        Field sf = field(Bukkit.class, "server");
        Object previous = sf.get(null);
        try {
            var plugin = allocate(TestPlugin.class);
            set(plugin, "logger", Logger.getAnonymousLogger());
            BukkitTask task = proxy(BukkitTask.class, (p, m, a) -> null);
            BukkitScheduler scheduler = proxy(BukkitScheduler.class, (p, m, a) -> task);
            Server server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "isPrimaryThread" -> true;
                                        case "getScheduler" -> scheduler;
                                        default -> null;
                                    });
            sf.set(null, server);
            set(plugin, "server", server);
            var game = allocate(AsyncGame.class);
            game.starts = new ArrayList<>();
            set(game, "areaManagers", java.util.Map.of());
            set(game, "admission", game.recording());
            set(plugin, "gameManager", game);
            var rank = allocate(Rank.class);
            rank.next = CompletableFuture.completedFuture(UUID.randomUUID());
            set(plugin, "rankManager", rank);
            var owner = new Owner(plugin);
            set(plugin, "scheduleManager", owner);
            var schedule = new RoundSchedule(plugin, owner, GameTypeEnum.AceRace);
            schedule.startGame(SINGLE);
            schedule.startRound();
            var old = game.starts.getFirst();
            schedule.endSchedule();
            schedule.startGame(SINGLE);
            schedule.startRound();
            old.complete(false);
            assertTrue(schedule.isEnabled());
            game.starts
                    .getLast()
                    .completeExceptionally(new IllegalStateException("worker refused"));
            assertFalse(schedule.isEnabled());
            assertEquals(2, game.starts.size());
        } finally {
            sf.set(null, previous);
        }
    }

    private static final class AsyncGame extends GameManager {
        List<CompletableFuture<Boolean>> starts;

        private AsyncGame() {
            super(null, GameManagerFixture::unusedRegistry);
        }

        ink.ziip.championshipscore.core.game.manager.GameAdmission recording() {
            return new ink.ziip.championshipscore.core.game.manager.GameAdmission(this) {
                @Override
                public CompletionStage<Boolean> startEventRound(
                        GameTypeEnum g, RoundMap map, boolean intro) {
                    var result = new CompletableFuture<Boolean>();
                    starts.add(result);
                    return result;
                }
            };
        }

        @Override
        public void releaseRoundTransitionHolds(GameTypeEnum g) {}
    }

    private static final class Owner extends ScheduleManager {
        boolean deferSettlement;
        Runnable afterSettlement;

        Owner(TestPlugin p) {
            super(p);
        }

        private final RoundPresentation view =
                new RoundPresentation(
                        game -> 0,
                        () -> {
                            throw new AssertionError();
                        }) {
                    @Override
                    void countdown(GameTypeEnum g, int round, int seconds, int duration) {}
                };

        @Override
        RoundPresentation presentation() {
            return view;
        }

        @Override
        public void settleEventRound(
                GameTypeEnum g,
                List<ink.ziip.championshipscore.core.game.slot.ArenaSlot<?>> results,
                boolean next,
                Runnable after,
                long ticks) {
            if (deferSettlement) afterSettlement = after;
            else after.run();
        }
    }

    private static final class Preparing extends RoundSchedule {
        final CompletableFuture<Boolean> prepared = new CompletableFuture<>();
        boolean failSynchronously;

        Preparing(TestPlugin plugin) {
            super(plugin, plugin.getScheduleManager(), GameTypeEnum.RiptideRush);
            enabled = true;
            subRound = 1;
        }

        @Override
        protected CompletionStage<Boolean> prepareNextRound() {
            if (failSynchronously) throw new IllegalStateException("preparation refused");
            return prepared;
        }

        @Override
        protected void playNextRoundSound() {}

        @Override
        public int getTotalRounds() {
            return 3;
        }
    }

    private static final class PreparationFixture implements AutoCloseable {
        final Field serverField = field(Bukkit.class, "server");
        final Object previousServer = serverField.get(null);
        final TestPlugin plugin;
        final AsyncGame game;
        final Preparing schedule;
        Runnable clock;

        PreparationFixture() throws Exception {
            plugin = allocate(TestPlugin.class);
            set(plugin, "logger", Logger.getAnonymousLogger());
            BukkitTask task = proxy(BukkitTask.class, (p, m, a) -> null);
            BukkitScheduler scheduler =
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                if (m.getName().equals("runTaskTimer")) clock = (Runnable) a[1];
                                return task;
                            });
            Server server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "isPrimaryThread" -> true;
                                        case "getScheduler" -> scheduler;
                                        case "getOnlinePlayers" -> List.of();
                                        default -> null;
                                    });
            serverField.set(null, server);
            set(plugin, "server", server);
            game = allocate(AsyncGame.class);
            game.starts = new ArrayList<>();
            set(game, "areaManagers", java.util.Map.of());
            set(game, "admission", game.recording());
            set(plugin, "gameManager", game);
            set(plugin, "scheduleManager", new Owner(plugin));
            schedule = new Preparing(plugin);
            set(
                    schedule,
                    "selection",
                    new EventStartSelection(
                            GameTypeEnum.RiptideRush,
                            List.of(
                                    RoundMap.single("trial"),
                                    RoundMap.single("trial"),
                                    RoundMap.single("trial")),
                            new EventRoster(List.of())));
        }

        void tick(int seconds) {
            for (int i = 0; i < seconds; i++) clock.run();
        }

        @Override
        public void close() throws Exception {
            serverField.set(null, previousServer);
        }
    }
}
