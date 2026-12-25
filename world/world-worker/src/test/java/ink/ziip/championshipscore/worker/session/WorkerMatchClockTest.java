package ink.ziip.championshipscore.worker.session;

import static ink.ziip.championshipscore.worker.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.bingo.objective.BingoObjectiveProgressTracker;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.transport.DeliveryReceipt;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.preparation.WorkerPreparation;
import ink.ziip.championshipscore.worker.presentation.WorkerSidebar;
import ink.ziip.championshipscore.worker.presentation.WorkerTeamProjection;
import ink.ziip.championshipscore.worker.routing.WorkerPlayerRecovery;
import ink.ziip.championshipscore.worker.routing.WorkerTravel;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerBoard;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerCards;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerObjectives;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerProgress;
import ink.ziip.championshipscore.worker.storage.DurableEventOutbox;
import ink.ziip.championshipscore.worker.support.WorkerPresentationFixture;
import ink.ziip.championshipscore.worker.world.WorkerTeamScatterService;
import ink.ziip.championshipscore.worker.world.WorkerWorldController;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.GameMode;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.logging.Logger;

/** The monotonic clock and Folia callbacks deliberately advance independently. */
class WorkerMatchClockTest {
    private final AtomicLong nanos = new AtomicLong();
    private final List<Runnable> alarms = new ArrayList<>();
    private final MatchManifest manifest = timedManifest();
    private final WorkerMatchSession session;
    private final WorkerMatchClock clock;
    private final WorkerBoard board = new WorkerBoard(manifest);
    private final WorkerProgress progress;
    private final org.bukkit.World matchWorld = org.mockito.Mockito.mock(org.bukkit.World.class);
    private final Player player;
    private Player online;
    private GameMode mode = GameMode.SURVIVAL;

    WorkerMatchClockTest() throws Exception {
        var role = manifest.participants().getFirst();
        var entity = proxy(EntityScheduler.class, (p, m, a) -> false);
        player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> role.uuid();
                                    case "getWorld" -> matchWorld;
                                    case "getGameMode" -> mode;
                                    case "getLocation" -> new org.bukkit.Location(null, 0, 64, 0);
                                    case "isOnline" -> true;
                                    case "isDead" -> false;
                                    case "getHealth" -> 20D;
                                    case "getScheduler" -> entity;
                                    default -> throw new AssertionError(m.getName());
                                });
        online = player;
        var global =
                proxy(
                        GlobalRegionScheduler.class,
                        (p, m, a) -> {
                            if (m.getName().equals("runDelayed")) {
                                @SuppressWarnings("unchecked")
                                var callback = (Consumer<Object>) a[1];
                                alarms.add(() -> callback.accept(null));
                            }
                            return proxy(ScheduledTask.class, (task, method, args) -> null);
                        });
        var server =
                proxy(
                        Server.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getPlayer" -> role.uuid().equals(a[0]) ? online : null;
                                    case "getWorld" -> null;
                                    case "getGlobalRegionScheduler" -> global;
                                    default -> throw new AssertionError(m.getName());
                                });
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        var plugin =
                proxy(
                        Plugin.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getServer" -> server;
                                    case "getLogger" -> logger;
                                    default -> throw new AssertionError(m.getName());
                                });
        var scheduler = new PlatformScheduler(plugin);
        var state = new MatchStateMachine();
        for (var next :
                List.of(
                        MatchState.PREPARING,
                        MatchState.READY,
                        MatchState.ROUTING,
                        MatchState.COUNTDOWN,
                        MatchState.RUNNING)) state.transitionTo(next);
        session = allocate(WorkerMatchSession.class);
        set(session, "plugin", plugin);
        set(session, "scheduler", scheduler);
        set(session, "lifecycle", state);
        set(session, "participants", new WorkerRoster(manifest.participants()));
        set(session, "manifest", manifest);
        set(session.runtime(), "board", board);
        set(session, "coreSettlement", true);
        var config =
                new WorkerConfig(
                        true,
                        "worker",
                        null,
                        null,
                        "BungeeCord",
                        "core",
                        null,
                        true,
                        ink.ziip.championshipscore.auth.ProxyForwardingTicket.Verifier.disabled(),
                        "");
        set(session, "worlds", new WorkerWorldController(plugin, config));
        set(session.runtime(), "preparation", new WorkerPreparation(null, 0, 0, 0));
        set(session, "travel", new WorkerTravel(session, plugin, scheduler));
        var scatter = new WorkerTeamScatterService(null, null);
        set(session, "scatter", scatter);
        set(
                session,
                "recovery",
                new WorkerPlayerRecovery(session, plugin, scheduler, manifest, config, scatter));
        clock = new WorkerMatchClock(session, scheduler, manifest, nanos::get);
        set(session, "clock", clock);
        progress = new WorkerProgress(session, board, scheduler, List.of());
        set(session.runtime(), "progress", progress);
        var teams = new WorkerTeamProjection(plugin, manifest);
        set(session, "teamProjection", teams);
        ProgressPlacement.install(session, player, matchWorld);
        set(session.runtime(), "sidebar", new WorkerSidebar(manifest, logger::warning));
        clock.markStarted();
        clock.start();
    }

    private static MatchManifest timedManifest() {
        var base =
                WorkerPresentationFixture.manifest(
                        3,
                        BingoRemix.NONE,
                        Map.of(
                                "bingo.timer-pvp", "active",
                                "bingo.timer-protection", "protected",
                                "bingo.pvp-countdown", "countdown",
                                "bingo.task-completed", "%player% %task% %points%",
                                "bingo.game-winner", "winner",
                                "game.completion-title", "finished",
                                "bingo.game-end-subtitle", "end",
                                "game.end-action-bar", "ended"));
        var rules =
                new BingoRuntimeRules(
                        new BingoStartRules(2, 5, 100, 0, 10, 10, List.of()),
                        false,
                        45,
                        List.of(),
                        BingoIntroductionMode.ADVENTURE,
                        null,
                        null,
                        base.runtimeRules().presentation());
        var tasks = new ArrayList<>(base.deck().base());
        tasks.replaceAll(
                task ->
                        new BingoTaskSpec(
                                task.cellIndex(),
                                task.taskId(),
                                task.taskType(),
                                WorkerPresentationFixture.stone()));
        return new MatchManifest(
                base.protocolVersion(),
                base.matchId(),
                base.epoch(),
                base.createdAtEpochMilli(),
                base.workerId(),
                MatchRunMode.EVENT,
                60,
                base.cardSeed(),
                base.configHash(),
                base.scoring(),
                rules,
                BingoDeck.shared(tasks),
                base.teams(),
                base.participants());
    }

    @Test
    void cutoffRejectsLateScoringBeforeDelayedFinishAndSettlesOnlyOnce(@TempDir Path directory)
            throws Exception {
        var events = new CopyOnWriteArrayList<MatchEvent>();
        try (var outbox =
                new DurableEventOutbox(
                        event -> {
                            events.add(event);
                            return CompletableFuture.completedFuture(
                                    new DeliveryReceipt(event.messageId(), "events", "1-0", 1));
                        },
                        directory)) {
            outbox.initialize();
            set(session, "events", new WorkerEvents(manifest, outbox));
            var captured = progress.capture(player);
            assertNotNull(captured);
            nanos.set(Duration.ofSeconds(60).toNanos() - 1);
            progress.acceptCompletion(captured, 0);
            assertEquals(1L, board.result().finalSeq());
            nanos.incrementAndGet();
            progress.acceptCompletion(captured, 1);
            nanos.addAndGet(Duration.ofSeconds(20).toNanos());
            progress.acceptCompletion(captured, 2);
            assertEquals(MatchState.RUNNING, session.state());
            assertEquals(1L, board.result().finalSeq());
            clock.tick();
            assertEquals(MatchState.FINISHED, session.state());
            alarms.forEach(Runnable::run);
            clock.tick();
            outbox.closeGracefully(Duration.ofSeconds(3));
        }
        assertEquals(
                List.of(MatchEventType.TASK_COMPLETED, MatchEventType.FINISHED),
                events.stream().map(MatchEvent::type).toList());
        assertEquals(
                1199L, MatchMessages.completionObservation(events.getFirst()).observedGameTick());
        assertEquals("timer", events.getLast().attributes().get("reason"));
    }

    @Test
    void earlyProtectionAlarmCannotOverrideElapsedTime() {
        assertEquals(2, alarms.size());
        alarms.getLast().run();
        assertEquals(MatchState.RUNNING, session.state());
        nanos.set(Duration.ofSeconds(10).toNanos() - 1);
        clock.tick();
        assertEquals(
                "protected",
                PlainTextComponentSerializer.plainText().serialize(clock.bar().name()));
        nanos.incrementAndGet();
        clock.tick();
        assertEquals(
                "active", PlainTextComponentSerializer.plainText().serialize(clock.bar().name()));
        clock.close();
    }

    private BingoObjectiveProgressTracker tracker() throws Exception {
        var objectives = board.objectivesFor(player.getUniqueId());
        var tracker =
                (BingoObjectiveProgressTracker)
                        field(WorkerObjectives.class, "eventProgress").get(objectives);
        set(tracker, "nanoTime", (java.util.function.LongSupplier) nanos::get);
        return tracker;
    }

    @Test
    void staleChecksAndQuitsCannotPauseNewConnectionButNativeSpectatorModeDoes() throws Exception {
        var tracker = tracker();
        var id = player.getUniqueId();
        var stale = proxy(Player.class, (p, m, a) -> id);
        var check = progress.capture(stale);
        assertEquals(0, tracker.observeElapsed(id, "elapsed", true));
        nanos.set(Duration.ofSeconds(2).toNanos());
        assertFalse(progress.current(check));
        session.seats().playerLeft(stale);
        assertEquals(2000, tracker.observeElapsed(id, "elapsed", true));
        mode = GameMode.SPECTATOR;
        progress.observe(progress.capture(player));
        nanos.set(Duration.ofSeconds(12).toNanos());
        mode = GameMode.SURVIVAL;
        assertEquals(2000, tracker.observeElapsed(id, "elapsed", true));
        nanos.addAndGet(Duration.ofSeconds(1).toNanos());
        assertEquals(3000, tracker.observeElapsed(id, "elapsed", true));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void quitPausesTheCurrentOrLastConnection(boolean alreadyOffline, @TempDir Path directory)
            throws Exception {
        var tracker = tracker();
        var id = player.getUniqueId();
        tracker.observeElapsed(id, "elapsed", true);
        nanos.set(Duration.ofSeconds(2).toNanos());
        assertEquals(2000, tracker.observeElapsed(id, "elapsed", true));
        if (alreadyOffline) online = null;
        try (var outbox =
                new DurableEventOutbox(
                        event ->
                                CompletableFuture.completedFuture(
                                        new DeliveryReceipt(event.messageId(), "events", "1-0", 1)),
                        directory)) {
            outbox.initialize();
            set(session, "events", new WorkerEvents(manifest, outbox));
            var cards = org.mockito.Mockito.mock(WorkerCards.class);
            set(session.runtime(), "cards", cards);
            session.seats().playerLeft(player);
            org.mockito.Mockito.verify(cards).forget(id);
            outbox.closeGracefully(Duration.ofSeconds(3));
        }
        nanos.addAndGet(Duration.ofSeconds(60).toNanos());
        assertEquals(2000, tracker.observeElapsed(id, "elapsed", true));
    }

    @Test
    void progressRequiresBothLivePlacementAndTriadMembership() {
        var check = progress.capture(player);
        assertTrue(progress.current(check));
        var triad = session.worlds().triad();
        org.mockito.Mockito.when(triad.contains(matchWorld)).thenReturn(false);
        assertFalse(progress.current(check));
        org.mockito.Mockito.when(triad.contains(matchWorld)).thenReturn(true);
        org.mockito.Mockito.when(session.arrivals().placed(player, check.member()))
                .thenReturn(false);
        assertFalse(progress.current(check));
    }
}
