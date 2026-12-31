package ink.ziip.championshipscore.worker.session;

import static ink.ziip.championshipscore.worker.support.TestObjects.allocate;
import static ink.ziip.championshipscore.worker.support.TestObjects.field;
import static ink.ziip.championshipscore.worker.support.TestObjects.proxy;
import static ink.ziip.championshipscore.worker.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlayerProgressChecks;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.protocol.transport.DeliveryReceipt;
import ink.ziip.championshipscore.worker.command.WorkerCommands;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.runtime.bingo.BingoWorkerRuntime;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerBoard;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerCards;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerObjectives;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerProgress;
import ink.ziip.championshipscore.worker.storage.DurableEventOutbox;
import ink.ziip.championshipscore.worker.storage.WorkerMatchJournal;
import ink.ziip.championshipscore.worker.support.WorkerPresentationFixture;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import org.bukkit.GameMode;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

class WorkerMatchRegistryTest {
    @Test
    void tabFieldsAreEmptyOutsideAnAdmission() throws Exception {
        var registry = allocate(WorkerMatchRegistry.class);
        for (String key :
                List.of("tab_prefix", "tab_suffix", "tab_name_color", "tab_footer_status")) {
            assertEquals("", registry.resolveChampionshipPlaceholder(null, key));
            assertEquals("", registry.resolveChampionshipPlaceholder(UUID.randomUUID(), key));
        }
        assertNull(registry.resolveChampionshipPlaceholder(null, "unknown"));
    }

    @Test
    void aReissuedViewerSeatDoesNotInheritAnElimination() throws Exception {
        var manifest = WorkerPresentationFixture.manifest(3, BingoRemix.NONE, Map.of());
        var session = allocate(WorkerMatchSession.class);
        var roster = new WorkerRoster(manifest.participants());
        set(session, "participants", roster);
        set(session, "manifest", manifest);
        set(session, "teams", manifest.teamsById());
        var seats = new WorkerSeats(session);
        var eliminated = roster.eliminate(manifest.participants().getFirst().uuid());
        assertNotNull(eliminated);
        assertEquals(WorldMatchPresentation.Sideline.ELIMINATED, seats.sideline(eliminated));
        assertEquals(
                ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole.ELIMINATED,
                seats.displayRole(eliminated));
        assertNotNull(seats.displayTeam(eliminated));
        assertTrue(roster.changeSpectator(eliminated.uuid(), 1, null));
        assertNull(seats.sideline(eliminated));
        assertEquals(
                ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole.NONE,
                seats.displayRole(eliminated));
        assertTrue(roster.changeSpectator(eliminated.uuid(), 2, eliminated));
        assertEquals(
                ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole.GUEST,
                seats.displayRole(eliminated));
        assertNull(seats.displayTeam(eliminated));
        assertNull(seats.sideline(eliminated));
    }

    @Nested
    class TestModeAdmission {
        @Test
        void disabledTestRejectsWithoutTakingOverFormalSessionOrPresentation(
                @TempDir Path directory) throws Exception {
            var config = config();
            var registry = allocate(WorkerMatchRegistry.class);
            var formal = allocate(WorkerMatchSession.class);
            set(formal, "manifest", manifest(MatchRunMode.EVENT));
            set(registry, "active", formal);
            var original = new WorldMatchPresentation(Map.of("game.name", "formal"));
            set(registry, "latestPresentation", original);
            var emitted = new CopyOnWriteArrayList<MatchEvent>();
            var journal = new WorkerMatchJournal(directory.resolve("journal"));
            var global =
                    proxy(
                            io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler.class,
                            (p, m, a) -> {
                                if (m.getName().equals("execute")) {
                                    ((Runnable) a[1]).run();
                                    return null;
                                }
                                throw new AssertionError(m.getName());
                            });
            var server = proxy(Server.class, (p, m, a) -> global);
            var plugin = proxy(Plugin.class, (p, m, a) -> server);
            var scheduler =
                    new ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler(
                            plugin);
            try (var outbox =
                    new DurableEventOutbox(
                            event -> {
                                emitted.add(event);
                                return CompletableFuture.completedFuture(
                                        new DeliveryReceipt(event.messageId(), "events", "1-0", 1));
                            },
                            directory.resolve("outbox"),
                            e -> fail("staging"),
                            journal)) {
                outbox.initialize();
                var commands =
                        new WorkerCommands(
                                WorkerConfig.load(config),
                                scheduler,
                                registry,
                                outbox,
                                journal,
                                java.util.logging.Logger.getAnonymousLogger());
                for (var mode : List.of(MatchRunMode.TEST, MatchRunMode.TEST_EVENT)) {
                    var manifest = manifest(mode);
                    commands.acceptManifest(manifest);
                    var prepare =
                            MatchMessages.command(manifest.matchId(), 1, MatchCommandType.PREPARE);
                    assertTrue(
                            commands.dispatch(prepare)
                                    .toCompletableFuture()
                                    .get(5, TimeUnit.SECONDS));
                    var abort =
                            MatchMessages.command(
                                    manifest.matchId(),
                                    1,
                                    MatchCommandType.ABORT,
                                    Map.of("workerId", manifest.workerId()),
                                    java.time.Clock.systemUTC());
                    assertTrue(
                            commands.dispatch(abort)
                                    .toCompletableFuture()
                                    .get(5, TimeUnit.SECONDS));
                    assertTrue(
                            commands.dispatch(prepare)
                                    .toCompletableFuture()
                                    .get(5, TimeUnit.SECONDS));
                    var events =
                            emitted.stream()
                                    .filter(e -> e.matchId().equals(manifest.matchId()))
                                    .toList();
                    assertEquals(
                            List.of(
                                    MatchEventType.PREPARE_FAILED,
                                    MatchEventType.RELEASED,
                                    MatchEventType.RELEASED),
                            events.stream().map(MatchEvent::type).toList());
                    assertEquals("test-disabled", events.getFirst().attributes().get("reason"));
                    assertEquals("unclaimed", events.get(1).attributes().get("worlds"));
                    assertEquals(events.get(1), events.getLast());
                    assertSame(formal, read(registry, "active"));
                    assertSame(original, read(registry, "latestPresentation"));
                }
            }
        }
    }

    @Nested
    class ProgressObservation {
        @Test
        void oldSessionCannotObserveTheNewMatchOrRemoveItsPendingRequest() throws Exception {
            var f = new ProgressFixture();
            f.registry.requestObserve(f.player);
            f.registry.requestObserve(f.player);
            assertEquals(1, f.tasks.size());
            var next = f.session();
            set(f.registry, "active", next);
            f.registry.requestObserve(f.player);
            f.tasks.getFirst().run();
            assertEquals(0, f.observations);
            f.registry.requestObserve(f.player);
            assertEquals(2, f.tasks.size());
            f.tasks.getLast().run();
            assertEquals(1, f.observations);
        }

        @Test
        void replacementInvalidatesQueuedObservationAndCanQueueItsOwnCheck() throws Exception {
            var f = new ProgressFixture();
            f.registry.requestObserve(f.player);
            var board = BingoWorkerRuntime.of(f.active).board();
            set(board, "objectives", new WorkerObjectives(List.of()));
            f.registry.requestObserve(f.player);
            assertEquals(2, f.tasks.size());
            f.tasks.getFirst().run();
            assertEquals(0, f.observations);
            f.tasks.getLast().run();
            assertEquals(1, f.observations);
        }

        @Test
        void onlyAnActiveCompetitorOnTheOriginalConnectionCanAddEventProgress() throws Exception {
            var f = new ProgressFixture();
            var layout = BingoWorkerRuntime.of(f.active).board().objectivesFor(f.id);
            var counters =
                    (ink.ziip.championshipscore.platform.bukkit.bingo.objective
                                    .BingoObjectiveProgressTracker)
                            read(layout, "eventProgress");
            f.mode = GameMode.SPECTATOR;
            f.registry.recordEventCount(f.player, "kill_family:UNDEAD");
            f.registry.recordEventDistinct(f.player, "craft_unique", "STONE");
            assertEquals(0, counters.count(f.id, "kill_family:UNDEAD"));
            assertEquals(0, counters.distinctCount(f.id, "craft_unique"));
            f.mode = GameMode.SURVIVAL;
            f.online = proxy(Player.class, (p, m, a) -> null);
            f.registry.recordEventCount(f.player, "kill_family:UNDEAD");
            assertEquals(0, counters.count(f.id, "kill_family:UNDEAD"));
            f.online = f.player;
            f.registry.recordEventCount(f.player, "kill_family:UNDEAD");
            f.registry.recordEventDistinct(f.player, "craft_unique", "STONE");
            assertEquals(1, counters.count(f.id, "kill_family:UNDEAD"));
            assertEquals(1, counters.distinctCount(f.id, "craft_unique"));
        }

        @Test
        void replacingAPlayerWithTheSameRoleInvalidatesAnAlreadyQueuedCheck() throws Exception {
            var f = new ProgressFixture();
            f.registry.requestObserve(f.player);
            set(
                    f.active,
                    "participants",
                    new WorkerRoster(
                            Map.of(
                                    f.id,
                                    new PlayerSnapshot(
                                            f.id, "Tester", ParticipantRole.PLAYER, 1))));
            f.tasks.getFirst().run();
            assertEquals(0, f.observations);
        }

        @Test
        void cardsStayBoundToTheOwnersRoleAndTeam() {
            var id = UUID.randomUUID();
            var member = new PlayerSnapshot(id, "Tester", ParticipantRole.PLAYER, 1);
            var viewer = new PlayerSnapshot(id, "Tester", ParticipantRole.SPECTATOR, null);
            assertTrue(WorkerCards.canPickUp(member, 1));
            assertFalse(WorkerCards.canPickUp(member, 2));
            assertFalse(WorkerCards.canPickUp(member, WorkerCards.SPECTATOR_CARD_TEAM));
            assertTrue(WorkerCards.canPickUp(viewer, WorkerCards.SPECTATOR_CARD_TEAM));
            assertFalse(WorkerCards.canPickUp(viewer, 1));
        }

        @Test
        void roleAndTerminalStateChangesPreventDeferredObservation() throws Exception {
            for (boolean terminal : List.of(false, true)) {
                var f = new ProgressFixture();
                f.registry.requestObserve(f.player);
                if (terminal)
                    ((MatchStateMachine) field(f.active.getClass(), "lifecycle").get(f.active))
                            .transitionTo(MatchState.ABORTED);
                else
                    set(
                            f.active,
                            "participants",
                            new WorkerRoster(
                                    Map.of(
                                            f.id,
                                            new PlayerSnapshot(
                                                    f.id,
                                                    "Tester",
                                                    ParticipantRole.SPECTATOR,
                                                    null))));
                f.tasks.getFirst().run();
                assertEquals(0, f.observations);
            }
        }
    }

    private static YamlConfiguration config() throws Exception {
        try (var input = WorkerMatchRegistryTest.class.getResourceAsStream("/config.yml")) {
            var config =
                    YamlConfiguration.loadConfiguration(
                            new InputStreamReader(
                                    Objects.requireNonNull(input), StandardCharsets.UTF_8));
            config.set("enabled", true);
            return config;
        }
    }

    private static MatchManifest manifest(MatchRunMode mode) {
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                UUID.randomUUID(),
                1,
                1,
                "world-1",
                mode,
                60,
                1,
                "test",
                new BingoScoringRules(1, List.of(1), 0, 0, 0),
                new BingoRuntimeRules(
                        new BingoStartRules(90, 5, 100, 0, 10, 130, List.of()),
                        false,
                        45,
                        List.of(),
                        BingoIntroductionMode.ADVENTURE,
                        null,
                        null,
                        new WorldMatchPresentation(Map.of())),
                BingoDeck.shared(
                        List.of(
                                new BingoTaskSpec(
                                        0, "stone", "item", Map.of("material", "STONE")))),
                List.of(),
                List.of());
    }

    private static Object read(Object target, String name) throws Exception {
        return field(target.getClass(), name).get(target);
    }

    private static Object call(Object target, String name, Class<?> type, Object value)
            throws Exception {
        var m = target.getClass().getDeclaredMethod(name, type);
        m.setAccessible(true);
        return m.invoke(target, value);
    }

    private static final class ProgressFixture {
        final WorkerMatchRegistry registry = allocate(WorkerMatchRegistry.class);
        final UUID id = UUID.randomUUID();
        final List<Runnable> tasks = new ArrayList<>();
        final org.bukkit.World matchWorld = org.mockito.Mockito.mock(org.bukkit.World.class);
        final Player player;
        final WorkerMatchSession active;
        int observations;
        GameMode mode = GameMode.SURVIVAL;
        Plugin plugin;
        Player online;

        ProgressFixture() throws Exception {
            EntityScheduler scheduler =
                    proxy(
                            EntityScheduler.class,
                            (p, m, a) -> {
                                @SuppressWarnings("unchecked")
                                var callback = (Consumer<ScheduledTask>) a[1];
                                tasks.add(() -> callback.accept(null));
                                return proxy(ScheduledTask.class, (t, method, args) -> null);
                            });
            player =
                    proxy(
                            Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> id;
                                        case "getScheduler" -> scheduler;
                                        case "isOnline" -> true;
                                        case "getWorld" -> matchWorld;
                                        case "getGameMode" -> {
                                            observations++;
                                            yield mode;
                                        }
                                        default -> throw new AssertionError(m.getName());
                                    });
            online = player;
            Server server = proxy(Server.class, (p, m, a) -> online);
            plugin =
                    proxy(
                            Plugin.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "isEnabled" -> true;
                                        case "getServer" -> server;
                                        default -> throw new AssertionError(m.getName());
                                    });
            set(registry, "progressChecks", new PlayerProgressChecks(plugin));
            active = session();
            set(registry, "active", active);
        }

        WorkerMatchSession session() throws Exception {
            var session = allocate(WorkerMatchSession.class);
            var lifecycle = new MatchStateMachine();
            for (var state :
                    List.of(
                            MatchState.PREPARING,
                            MatchState.READY,
                            MatchState.ROUTING,
                            MatchState.COUNTDOWN,
                            MatchState.RUNNING)) lifecycle.transitionTo(state);
            set(session, "lifecycle", lifecycle);
            set(
                    session,
                    "participants",
                    new WorkerRoster(
                            Map.of(
                                    id,
                                    new PlayerSnapshot(id, "Tester", ParticipantRole.PLAYER, 1))));
            set(session, "plugin", plugin);
            var board = allocate(WorkerBoard.class);
            set(session.runtime(), "board", board);
            set(session.runtime(), "progress", new WorkerProgress(session, board, null, List.of()));
            ProgressPlacement.install(session, player, matchWorld);
            set(board, "differentialObjectives", Map.of());
            set(board, "objectives", new WorkerObjectives(List.of()));
            return session;
        }
    }
}
