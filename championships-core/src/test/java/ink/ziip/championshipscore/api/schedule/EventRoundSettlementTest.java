package ink.ziip.championshipscore.api.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.daily.DailyManager;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.instance.CountdownBlockDisappearance;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.parkourwarrior.runtime.ParkourWarriorTeamArea;

import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

class EventRoundSettlementTest {
    @Test
    void returningTheRosterDoesNotMeanTheWorldHasFinishedRestoring() throws Exception {
        Area first = area(), second = area();
        var firstRestore = first.delayedRestore();
        var secondRestore = second.delayedRestore();
        var settlement = new EventRoundSettlement(List.of(first, second));
        var ready = settlement.release(true);
        assertFalse(ready.isDone());
        firstRestore.complete(true);
        assertFalse(ready.isDone());
        secondRestore.complete(true);
        assertTrue(ready.join());
    }

    @Test
    void asynchronousFailureNeverAdvancesAndStillWaitsForTheOtherSlot() throws Exception {
        Area first = area(), second = area();
        var firstRestore = first.delayedRestore();
        var secondRestore = second.delayedRestore();
        var ready = new EventRoundSettlement(List.of(first, second)).release(true);
        firstRestore.complete(false);
        assertFalse(ready.isDone());
        secondRestore.complete(true);
        assertFalse(ready.join());
        assertEquals(1, second.resets);
    }

    @Test
    void currentFinishedRunsReleaseOnceBeforeAdvancing() throws Exception {
        Area first = area(), second = area();
        var settlement = new EventRoundSettlement(List.of(first, second));
        assertTrue(settlement.release(true).join());
        assertFalse(settlement.release(true).join());
        assertEquals(1, first.resets);
        assertEquals(1, second.resets);
        assertTrue(first.held);
        assertTrue(second.held);
    }

    @Test
    void cancellationAlsoRejectsACallbackAlreadyQueuedForExecution() throws Exception {
        Area area = area();
        var settlement = new EventRoundSettlement(List.of(area));
        AtomicInteger cancellations = new AtomicInteger();
        BukkitTask task =
                proxy(
                        BukkitTask.class,
                        (p, m, a) -> {
                            if (m.getName().equals("cancel")) cancellations.incrementAndGet();
                            return null;
                        });
        settlement.cancel();
        settlement.attach(task);
        assertFalse(settlement.release(true).join());
        assertEquals(1, cancellations.get());
        assertEquals(0, area.resets);
    }

    @Test
    void replacedDisposedAndReopenedRunsCannotBeReleased() throws Exception {
        for (String state : List.of("generation", "disposed", "stage")) {
            Area area = area();
            var settlement = new EventRoundSettlement(List.of(area));
            switch (state) {
                case "generation" -> set(area, "startGeneration", 2L);
                case "disposed" -> set(area, "disposed", true);
                case "stage" -> set(area, "gameStageEnum", GameStageEnum.PROGRESS);
            }
            assertFalse(settlement.release(true).join(), state);
            assertEquals(0, area.resets, state);
        }
    }

    @Test
    void partialReplacementReleasesUnchangedArenasWithoutStrandingRoundHolds() throws Exception {
        Area original = area(), replaced = area();
        var settlement = new EventRoundSettlement(List.of(original, replaced));
        set(replaced, "startGeneration", 3L);
        assertFalse(settlement.release(true).join());
        assertEquals(1, original.resets);
        assertFalse(original.held);
        assertEquals(0, replaced.resets);
    }

    @Test
    void failedResetDoesNotStrandOtherCopiesOrStartTheNextRound() throws Exception {
        Area broken = area(), other = area();
        broken.failReset = true;
        var settlement = new EventRoundSettlement(List.of(broken, other));
        var failure =
                assertThrows(
                        java.util.concurrent.CompletionException.class,
                        () -> settlement.release(true).join());
        assertInstanceOf(IllegalStateException.class, failure.getCause());
        assertEquals("restore failed", failure.getCause().getMessage());
        assertEquals(1, other.resets);
        assertFalse(other.held);
    }

    @Test
    void rejectedResultWindowReleasesEveryArenaAndAbortsOnce() throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        var scheduler =
                proxy(
                        org.bukkit.scheduler.BukkitScheduler.class,
                        (self, m, a) -> {
                            throw new IllegalStateException("rejected");
                        });
        set(plugin, "server", proxy(org.bukkit.Server.class, (self, m, a) -> scheduler));
        var aborts = new AtomicInteger();
        var manager =
                new ScheduleManager(plugin) {
                    @Override
                    public boolean abortFormalEvent(
                            ink.ziip.championshipscore.api.game.model.GameTypeEnum game,
                            String reason) {
                        aborts.incrementAndGet();
                        return true;
                    }
                };
        Area first = area(), second = area();
        assertThrows(
                IllegalStateException.class,
                () ->
                        manager.settleEventRound(
                                ink.ziip.championshipscore.api.game.model.GameTypeEnum
                                        .ParkourWarrior,
                                List.of(first, second),
                                true,
                                () -> fail("unexpected advance"),
                                40));
        assertEquals(1, first.resets);
        assertEquals(1, second.resets);
        assertFalse(first.held || second.held);
        assertEquals(1, aborts.get());
        assertTrue(
                ((Map<?, ?>) field(ScheduleManager.class, "roundSettlements").get(manager))
                        .isEmpty());
    }

    private static Area area() throws Exception {
        Area area = allocate(Area.class);
        var plugin = allocate(ChampionshipsCore.class);
        set(plugin, "gameManager", allocate(Game.class));
        var daily = new DailyManager(plugin, null);
        set(plugin, "dailyManager", daily);
        set(area, "plugin", plugin);
        set(
                area,
                "gameTypeEnum",
                ink.ziip.championshipscore.api.game.model.GameTypeEnum.ParkourWarrior);
        set(area, "gameStageEnum", GameStageEnum.END);
        ink.ziip.championshipscore.api.game.instance.InstanceFixture.enableReset(area);
        area.openResults();
        var blocks = allocate(CountdownBlockDisappearance.class);
        set(blocks, "snapshots", new ArrayList<>());
        set(area, "countdownBlockDisappearance", blocks);
        return area;
    }

    private static final class Area extends ParkourWarriorTeamArea {
        int resets;
        boolean held;
        boolean failReset;

        CompletableFuture<Boolean> delayedRestore() throws Exception {
            var restoring = new CompletableFuture<Boolean>();
            set(
                    field(BaseGameInstance.class, "mapLifecycle").get(this),
                    "activeMapOperation",
                    restoring);
            return restoring;
        }

        void openResults() {
            beginPostGameSettlement();
        }

        private Area() {
            super(null, null);
        }

        @Override
        public Collection<UUID> getParticipantUniqueIds() {
            return List.of();
        }

        @Override
        protected void logGame(java.util.logging.Level level, String event, String message) {}

        @Override
        public void resetArea() {
            resets++;
            if (failReset) throw new IllegalStateException("restore failed");
        }

        @Override
        public void releaseAllSpectators() {}
    }

    private static final class Game extends GameManager {
        private Game() {
            super(null, GameModule::createAll);
        }

        @Override
        public void releaseInstanceParticipants(BaseGameInstance area) {
            if (area.isRoundTransitionPending()) {
                ((Area) area).held = true;
            }
        }
    }
}
