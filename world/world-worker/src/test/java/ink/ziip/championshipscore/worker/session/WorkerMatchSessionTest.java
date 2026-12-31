package ink.ziip.championshipscore.worker.session;

import static ink.ziip.championshipscore.worker.support.TestObjects.allocate;
import static ink.ziip.championshipscore.worker.support.TestObjects.field;
import static ink.ziip.championshipscore.worker.support.TestObjects.proxy;
import static ink.ziip.championshipscore.worker.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.bingo.engine.BingoScoringEngine;
import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.protocol.transport.DeliveryReceipt;
import ink.ziip.championshipscore.worker.command.WorkerPlayCommand;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.presentation.WorkerTeamProjection;
import ink.ziip.championshipscore.worker.routing.WorkerDeparture;
import ink.ziip.championshipscore.worker.routing.WorkerReturnRouter;
import ink.ziip.championshipscore.worker.routing.WorkerTravel;
import ink.ziip.championshipscore.worker.runtime.bingo.BingoWorkerRuntime;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerBoard;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerCardMapRenderer;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerCards;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerObjectives;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerOutcome;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerProgress;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerTaskCompletion;
import ink.ziip.championshipscore.worker.spectator.WorkerSpectatorTeleports;
import ink.ziip.championshipscore.worker.spectator.WorkerSpectators;
import ink.ziip.championshipscore.worker.storage.DurableEventOutbox;
import ink.ziip.championshipscore.worker.support.WorkerPresentationFixture;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;

class WorkerMatchSessionTest {
    @Test
    void releaseClosesTheSequenceBeforeALateCommandCanSkipTheJournal(@TempDir Path directory)
            throws Exception {
        var id = UUID.randomUUID();
        var viewer = new PlayerSnapshot(id, "viewer", ParticipantRole.SPECTATOR, null);
        var manifest =
                presentationManifest(MatchRunMode.TEST, Map.of(), List.of(), List.of(viewer));
        var delivered = new CountDownLatch(1);
        var emitted = new CopyOnWriteArrayList<MatchEvent>();
        try (var outbox =
                new DurableEventOutbox(
                        event -> {
                            emitted.add(event);
                            delivered.countDown();
                            return CompletableFuture.completedFuture(
                                    new DeliveryReceipt(event.messageId(), "events", "1-0", 1));
                        },
                        directory)) {
            outbox.initialize();
            var events = new WorkerEvents(manifest, outbox);
            var last = events.emit(MatchEventType.ABORTED, Map.of());
            var reserved = events.reserveRelease(false);
            assertTrue(
                    events.emit(MatchEventType.SPECTATOR_REMOVED, Map.of())
                            .toCompletableFuture()
                            .isCompletedExceptionally());
            assertThrows(IllegalStateException.class, () -> events.reserveRelease(false));
            var release = reserved.toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertEquals(
                    last.toCompletableFuture().get(3, TimeUnit.SECONDS).seq() + 1, release.seq());
            assertEquals(MatchEventType.RELEASED, release.type());
            assertTrue(delivered.await(3, TimeUnit.SECONDS));
            assertEquals(1, emitted.size());
        }
    }

    @ParameterizedTest
    @EnumSource(MatchRunMode.class)
    void playLeaveOnlyWorksInDailyAndSpectateLeaveOnlyRemovesViewers(
            MatchRunMode mode, @TempDir Path directory) throws Exception {
        var id = UUID.randomUUID();
        var viewer = new PlayerSnapshot(id, "viewer", ParticipantRole.SPECTATOR, null);
        var session = allocate(WorkerMatchSession.class);
        set(
                session,
                "manifest",
                presentationManifest(
                        mode,
                        Map.of(
                                "worker.play.leave.started",
                                "leaving",
                                "worker.play.leave.event-denied",
                                "denied",
                                "worker.play.leave.daily-only",
                                "daily only",
                                "worker.play.leave.not-playing",
                                "not playing"),
                        List.of(),
                        List.of(viewer)));
        var lifecycle = new MatchStateMachine();
        field(MatchStateMachine.class, "state").set(lifecycle, MatchState.RUNNING);
        set(session, "lifecycle", lifecycle);
        set(session, "participants", new WorkerRoster(Map.of(id, viewer)));
        set(
                session,
                "travel",
                new WorkerTravel(session, proxy(Plugin.class, (p, method, args) -> null), null));
        var registry = allocate(WorkerMatchRegistry.class);
        set(registry, "active", session);
        var command = new WorkerPlayCommand(registry);
        var messages = new ArrayList<String>();
        var player =
                proxy(
                        org.bukkit.entity.Player.class,
                        (p, method, args) -> {
                            if (method.getName().equals("getUniqueId")) return id;
                            if (method.getName().equals("isOnline")) return true;
                            if (method.getName().equals("sendMessage")) {
                                messages.add(
                                        PlainTextComponentSerializer.plainText()
                                                .serialize(
                                                        (net.kyori.adventure.text.Component)
                                                                args[0]));
                                return null;
                            }
                            throw new AssertionError(method.getName());
                        });
        var emitted = new LinkedBlockingQueue<MatchEvent>();
        try (var outbox =
                new DurableEventOutbox(
                        event -> {
                            emitted.add(event);
                            return CompletableFuture.completedFuture(
                                    new DeliveryReceipt(event.messageId(), "events", "1-0", 1));
                        },
                        directory)) {
            outbox.initialize();
            set(session, "events", new WorkerEvents(session.manifest(), outbox));
            var cc =
                    new org.bukkit.command.Command("cc") {
                        public boolean execute(
                                org.bukkit.command.CommandSender sender,
                                String label,
                                String[] args) {
                            return true;
                        }
                    };
            var server = proxy(Server.class, (p, m, a) -> player);
            set(
                    session,
                    "plugin",
                    proxy(
                            Plugin.class,
                            (p, m, a) -> m.getName().equals("isEnabled") ? true : server));
            session.seats()
                    .requestSpectatorLeave(
                            player,
                            new PlayerSnapshot(id, "viewer", ParticipantRole.SPECTATOR, null));
            assertTrue(messages.isEmpty());
            session.seats().requestSpectatorLeave(player, viewer);
            var exit = emitted.poll(5, TimeUnit.SECONDS);
            assertNotNull(exit);
            assertEquals(MatchEventType.PLAYER_LEFT, exit.type());
            assertEquals("spectator-leave", exit.attributes().get("intent"));
            assertEquals("0", exit.attributes().get("revision"));
            String denial = mode.eventLike() ? "denied" : "daily only";
            for (String subcommand : List.of("play", "spectate")) {
                assertTrue(command.onCommand(player, cc, "cc", new String[] {subcommand, "leave"}));
                if (subcommand.equals("play") && mode != MatchRunMode.DAILY) {
                    assertEquals(denial, messages.getLast());
                    continue;
                }
                assertEquals("leaving", messages.getLast());
                var event = emitted.poll(5, TimeUnit.SECONDS);
                assertNotNull(event);
                assertEquals(MatchEventType.PLAYER_LEFT, event.type());
                assertEquals(
                        Map.of(
                                "playerId",
                                id.toString(),
                                "intent",
                                "spectator-leave",
                                "revision",
                                "0"),
                        event.attributes());
            }
            set(
                    session,
                    "participants",
                    new WorkerRoster(
                            Map.of(
                                    id,
                                    new PlayerSnapshot(id, "player", ParticipantRole.PLAYER, 1))));
            command.onCommand(player, cc, "cc", new String[] {"spectate", "leave"});
            assertEquals("not playing", messages.getLast());
            command.onCommand(player, cc, "cc", new String[] {"play", "leave"});
            if (mode == MatchRunMode.DAILY) {
                assertEquals("leaving", messages.getLast());
                var event = emitted.poll(5, TimeUnit.SECONDS);
                assertNotNull(event);
                assertEquals(MatchEventType.PLAYER_LEFT, event.type());
                assertEquals(
                        Map.of("playerId", id.toString(), "intent", "voluntary"),
                        event.attributes());
            } else {
                assertEquals(denial, messages.getLast());
            }
            assertTrue(emitted.isEmpty());
        }
    }

    @Test
    void spectatorDestinationRejectsReplacementAndRetiredRoles() throws Exception {
        var session = allocate(WorkerMatchSession.class);
        var state = new MatchStateMachine();
        set(state, "state", MatchState.RUNNING);
        set(session, "lifecycle", state);
        var target = new PlayerSnapshot(UUID.randomUUID(), "Target", ParticipantRole.PLAYER, 1);
        var roster = new HashMap<UUID, PlayerSnapshot>();
        set(session, "participants", new WorkerRoster(roster));
        var dest = new WorkerSpectatorTeleports.Destination(null, null, target, true);
        assertFalse(dest.current(session));
        roster.put(
                target.uuid(),
                new PlayerSnapshot(
                        target.uuid(), target.username(), target.role(), target.teamId()));
        assertFalse(dest.current(session));
        roster.put(target.uuid(), target);
        set(state, "state", MatchState.FINISHED);
        assertFalse(dest.current(session));
        set(session, "released", true);
        assertFalse(dest.current(session));
    }

    @Test
    void spectatorTemplateArgumentsPreserveFrozenPrefixAsLiteralText() throws Exception {
        var session = allocate(WorkerMatchSession.class);
        set(
                session,
                "manifest",
                presentationManifest(
                        MatchRunMode.DAILY,
                        Map.of("prefix", "&dPrefix %speed% "),
                        List.of(),
                        List.of()));
        var player =
                (org.bukkit.entity.Player)
                        java.lang.reflect.Proxy.newProxyInstance(
                                org.bukkit.entity.Player.class.getClassLoader(),
                                new Class<?>[] {org.bukkit.entity.Player.class},
                                (proxy, method, args) -> {
                                    if (method.getName().equals("getFlySpeed")) return .15F;
                                    throw new AssertionError(method.getName());
                                });
        var values = WorkerSpectators.spectatorControlValues(session.manifest(), player);
        assertEquals(
                "&dPrefix %speed% 15%",
                ink.ziip.championshipscore.shared.presentation.MessageTemplate.render(
                        "%prefix%%speed%", values));
    }

    static Stream<Arguments> malformedFrozenPresentation() {
        var stone = WorkerPresentationFixture.stone();
        return Stream.of(
                Arguments.of(
                        Map.of("gui.spectator-controls.speed.title", "broken"),
                        stone,
                        "gui.spectator-controls.version"),
                Arguments.of(
                        Map.of("presentation.player.prefix", "broken"),
                        stone,
                        "presentation.player.version"),
                Arguments.of(
                        Map.of(),
                        Map.of(
                                "material",
                                "STONE",
                                "display.text-version",
                                "1",
                                "display.name",
                                "{",
                                "display.lore-size",
                                "0"),
                        "frozen Bingo task text"));
    }

    @ParameterizedTest
    @MethodSource("malformedFrozenPresentation")
    void malformedFrozenPresentationFailsBeforeWorldPlayerOrInventorySetup(
            Map<String, String> messages, Map<String, String> taskAttributes, String expected) {
        var manifest =
                presentationManifest(
                        MatchRunMode.DAILY, messages, List.of(), List.of(), taskAttributes);
        var error =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> WorkerManifestValidation.validate(manifest));
        assertTrue(error.getMessage().contains(expected), error.getMessage());
    }

    @Test
    void legacyRootStylesMatchOldOverridesAndPreserveChildColors() throws Exception {
        var text =
                ink.ziip.championshipscore.platform.bukkit.text.LegacyText.component(
                                "&dRoot &bChild")
                        .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
        var expected =
                text.color(net.kyori.adventure.text.format.NamedTextColor.GREEN)
                        .decorate(net.kyori.adventure.text.format.TextDecoration.BOLD);
        assertEquals(expected, WorkerSpectators.legacyControlStyle(text, "teleport.title"));
        assertEquals(
                text.color(net.kyori.adventure.text.format.NamedTextColor.GRAY),
                WorkerSpectators.legacyControlStyle(text, "teleport.hint"));
    }

    @Test
    void sessionAndWaitingRegistryUseFrozenFormatsAndConfiguredSpectatorGameLabel()
            throws Exception {
        var format =
                new ink.ziip.championshipscore.shared.presentation.PlayerTextFormat(
                        "{%label%}", "%game%", "&7", "%player_name%", "%message%", "%message%");
        var messages = new HashMap<>(format.attributes());
        messages.put("game.name", "Bingo %game%");
        messages.put("presentation.daily-game", "watching %game%");
        messages.put("papi.spectator", "Viewers");
        UUID player = UUID.randomUUID(), viewer = UUID.randomUUID();
        var playing = new PlayerSnapshot(player, "Alice", ParticipantRole.PLAYER, 1);
        var watching = new PlayerSnapshot(viewer, "Bob", ParticipantRole.SPECTATOR, null);
        var team = new TeamSnapshot(1, "Red", "red", "&c", List.of(player), 0);
        for (var mode : MatchRunMode.values()) {
            var manifest =
                    presentationManifest(mode, messages, List.of(team), List.of(playing, watching));
            var session = allocate(WorkerMatchSession.class);
            set(session, "manifest", manifest);
            set(
                    session,
                    "participants",
                    new WorkerRoster(Map.of(player, playing, viewer, watching)));
            set(session, "teams", Map.of(1, team));
            var eventMode = WorkerMatchSession.class.getDeclaredMethod("eventMode");
            eventMode.setAccessible(true);
            assertEquals(mode.eventLike(), eventMode.invoke(session));
            assertEquals(format, session.audience().playerPresentation(player).format());
            assertTrue(session.audience().playerPresentation(player).activePlayer());
            assertEquals("&cRed", session.audience().playerPresentation(player).label());
            assertFalse(session.audience().playerPresentation(viewer).activePlayer());
            assertEquals(
                    mode == MatchRunMode.DAILY ? "watching Bingo %game%" : "Viewers",
                    session.audience().playerPresentation(viewer).label());
        }
        var registry = allocate(WorkerMatchRegistry.class);
        set(registry, "latestPresentation", new WorldMatchPresentation(messages));
        set(registry, "latestDaily", true);
        assertEquals(format, registry.playerPresentation(viewer).format());
        assertEquals("Viewers", registry.playerPresentation(viewer).label());
    }

    private static MatchManifest presentationManifest(
            MatchRunMode mode,
            Map<String, String> messages,
            List<TeamSnapshot> teams,
            List<PlayerSnapshot> players) {
        return presentationManifest(mode, messages, teams, players, Map.of("material", "STONE"));
    }

    private static MatchManifest presentationManifest(
            MatchRunMode mode,
            Map<String, String> messages,
            List<TeamSnapshot> teams,
            List<PlayerSnapshot> players,
            Map<String, String> taskAttributes) {
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                UUID.randomUUID(),
                1,
                1,
                "worker",
                mode,
                60,
                1,
                "config",
                new BingoScoringRules(1, List.of(1), 0, 0, 0),
                new BingoRuntimeRules(
                        new BingoStartRules(90, 5, 100, 0, 10, 130, List.of()),
                        false,
                        45,
                        List.of(),
                        BingoIntroductionMode.ADVENTURE,
                        null,
                        null,
                        new WorldMatchPresentation(messages)),
                BingoDeck.shared(List.of(new BingoTaskSpec(0, "stone", "item", taskAttributes))),
                teams,
                players);
    }

    @Test
    void ruleVictoryPrecedesPointsAndZeroPointsDoNotInventAWinner() {
        var red = new TeamSnapshot(1, "Red", "red", "&c", List.of(UUID.randomUUID()), 0);
        var blue = new TeamSnapshot(2, "Blue", "blue", "&9", List.of(UUID.randomUUID()), 0);
        var teams = Map.of(1, red, 2, blue);
        var result =
                new ink.ziip.championshipscore.bingo.engine.BingoResult(
                        4,
                        false,
                        Map.of(1, 20, 2, 20),
                        Map.of(),
                        Map.of(1, 40L, 2, 30L),
                        1,
                        "hash");
        assertSame(red, WorkerOutcome.decide(result, teams, "win-condition").winner());
        var points =
                new ink.ziip.championshipscore.bingo.engine.BingoResult(
                        4,
                        false,
                        result.teamScores(),
                        Map.of(),
                        result.lastCompletionTicks(),
                        null,
                        "hash");
        assertSame(blue, WorkerOutcome.decide(points, teams, "timer").winner());
        var empty =
                new ink.ziip.championshipscore.bingo.engine.BingoResult(
                        0, false, Map.of(1, 0, 2, 0), Map.of(), Map.of(), null, "empty");
        assertNull(WorkerOutcome.decide(empty, teams, "force-end").winner());
    }

    @Test
    void runningBossBarFormatsBothRoundAndProtectionTimersWithTheStrictSixtySecondBoundary()
            throws Exception {
        var messages =
                Map.of(
                        "bingo.timer",
                        "剩余%time%",
                        "bingo.pvp-protection",
                        "PvP保护%time%",
                        "bingo.pvp-active",
                        "PvP已开启");
        var rules =
                new BingoRuntimeRules(
                        new BingoStartRules(90, 5, 100, 0, 10, 130, List.of()),
                        false,
                        45,
                        List.of(),
                        BingoIntroductionMode.ADVENTURE,
                        null,
                        null,
                        new WorldMatchPresentation(messages));
        var lifecycle = new MatchStateMachine();
        for (MatchState next :
                List.of(
                        MatchState.PREPARING,
                        MatchState.READY,
                        MatchState.ROUTING,
                        MatchState.COUNTDOWN,
                        MatchState.RUNNING)) lifecycle.transitionTo(next);
        var session = allocate(WorkerMatchSession.class);
        set(session, "lifecycle", lifecycle);
        set(session, "participants", new WorkerRoster(Map.of()));
        for (var entry : Map.of(700, "11分40秒", 61, "1分1秒", 60, "60秒").entrySet()) {
            var manifest =
                    new MatchManifest(
                            ProtocolVersion.CURRENT,
                            UUID.randomUUID(),
                            1,
                            1,
                            "worker",
                            MatchRunMode.DAILY,
                            entry.getKey(),
                            1,
                            "config",
                            new BingoScoringRules(1, List.of(1), 0, 0, 0),
                            rules,
                            BingoDeck.shared(
                                    List.of(
                                            new BingoTaskSpec(
                                                    0,
                                                    "stone",
                                                    "item",
                                                    Map.of("material", "STONE")))),
                            List.of(),
                            List.of());
            set(session, "manifest", manifest);
            var clock = new WorkerMatchClock(session, null, manifest, () -> 0);
            clock.markStarted();
            clock.tick();
            BossBar bar = clock.bar();
            assertEquals(
                    "剩余" + entry.getValue() + " • PvP保护2分10秒",
                    PlainTextComponentSerializer.plainText().serialize(bar.name()));
            assertEquals(1F, bar.progress());
            set(field(WorkerMatchClock.class, "countdown").get(clock), "pvpEnabled", true);
            clock.tick();
            assertEquals(
                    "剩余" + entry.getValue() + " • PvP已开启",
                    PlainTextComponentSerializer.plainText().serialize(bar.name()));
        }
    }

    @Test
    void resultDisplayRetainsSpectatorPresentationAndProtectionUntilReleaseInEveryMode()
            throws Exception {
        UUID player = UUID.randomUUID(), viewer = UUID.randomUUID();
        var roster =
                List.of(
                        new PlayerSnapshot(player, "Player", ParticipantRole.PLAYER, 1),
                        new PlayerSnapshot(viewer, "Viewer", ParticipantRole.SPECTATOR, null));
        for (MatchRunMode mode : MatchRunMode.values()) {
            var session = finishedSession(waitingManifest(mode, roster));
            session.awaitCoreSettlement(true);
            assertEquals(mode.formalEvent(), session.awaitingEventSettlement());
            assertTrue(session.showingResults());
            assertFalse(session.readyForReplacement());
            assertTrue(session.owns(player));
            assertTrue(session.isManagedSpectator(viewer));
            assertTrue(session.isProtectedParticipant(player));
            assertEquals(mode.formalEvent(), session.isEventWaitingPlayer(player));
            assertTrue(session.isSpectator(viewer));
            assertFalse(session.isRunningPlayer(player));
            assertFalse(session.isPlaying(player));
            assertFalse(session.isEventWaitingPlayer(viewer));
            set(session, "released", true);
            assertFalse(session.showingResults());
            assertFalse(session.readyForReplacement());
            assertFalse(session.isManagedSpectator(viewer));
            assertFalse(session.owns(player));
            assertFalse(session.isSpectator(viewer));
            assertFalse(session.awaitingEventSettlement());
        }
    }

    @Test
    void eventContinuationRequiresExactPreviousMatchEpochAndPlayingRoster() throws Exception {
        var player = new PlayerSnapshot(UUID.randomUUID(), "Player", ParticipantRole.PLAYER, 1);
        var manifest = waitingManifest(MatchRunMode.EVENT, List.of(player));
        var session = finishedSession(manifest);
        session.awaitCoreSettlement(true);
        var next = waitingManifest(MatchRunMode.EVENT, List.of(player));
        var attributes = new HashMap<String, String>();
        attributes.put("coreSettlement", "true");
        attributes.put("previousMatchId", manifest.matchId().toString());
        attributes.put("previousEpoch", Long.toString(manifest.epoch()));
        var command =
                MatchMessages.command(
                        next.matchId(),
                        next.epoch(),
                        MatchCommandType.PREPARE,
                        attributes,
                        java.time.Clock.systemUTC());
        assertTrue(session.round().canContinueEvent(next, command));
        assertFalse(
                session.round()
                        .canContinueEvent(
                                waitingManifest(MatchRunMode.GAME, List.of(player)), command));
        assertFalse(
                session.round()
                        .canContinueEvent(waitingManifest(MatchRunMode.EVENT, List.of()), command));
        attributes.put("previousEpoch", Long.toString(manifest.epoch() + 1));
        assertFalse(
                session.round()
                        .canContinueEvent(
                                next,
                                MatchMessages.command(
                                        next.matchId(),
                                        next.epoch(),
                                        MatchCommandType.PREPARE,
                                        attributes,
                                        java.time.Clock.systemUTC())));
        set(session, "released", true);
        assertFalse(session.round().canContinueEvent(next, command));
    }

    @Test
    void cancellingTheMatchRetiresAlreadyQueuedTimerAndHeartbeatCallbacks() throws Exception {
        var session = allocate(WorkerMatchSession.class);
        var manifest = waitingManifest(MatchRunMode.EVENT, List.of());
        var phase = new MatchStateMachine();
        field(MatchStateMachine.class, "state").set(phase, MatchState.COUNTDOWN);
        set(session, "lifecycle", phase);
        var time = new java.util.concurrent.atomic.AtomicLong();
        var cancelled = new java.util.concurrent.atomic.AtomicInteger();
        var queued = new ArrayList<Runnable>();
        var global =
                proxy(
                        io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler.class,
                        (p, m, a) -> {
                            @SuppressWarnings("unchecked")
                            var callback = (java.util.function.Consumer<Object>) a[1];
                            queued.add(() -> callback.accept(null));
                            return proxy(
                                    io.papermc.paper.threadedregions.scheduler.ScheduledTask.class,
                                    (task, method, args) -> {
                                        assertEquals("cancel", method.getName());
                                        cancelled.incrementAndGet();
                                        return null;
                                    });
                        });
        var server = proxy(org.bukkit.Server.class, (p, m, a) -> global);
        var plugin = proxy(Plugin.class, (p, m, a) -> server);
        var clock =
                new WorkerMatchClock(session, new PlatformScheduler(plugin), manifest, time::get);
        clock.countdown();
        clock.countdown();
        assertEquals(1, queued.size());
        clock.markStarted();
        phase.transitionTo(MatchState.RUNNING);
        clock.start();
        clock.start();
        assertEquals(4, queued.size());
        time.set(149_999_999);
        assertEquals(2, clock.elapsedTicks());
        clock.close();
        clock.close();
        assertEquals(queued.size(), cancelled.get());
        // The simulated scheduler already dispatched the work before it saw cancellation.
        queued.forEach(Runnable::run);
        clock.start();
        assertEquals(4, queued.size());
        assertNull(clock.bar());
    }

    private static MatchManifest waitingManifest(MatchRunMode mode, List<PlayerSnapshot> roster) {
        var members =
                roster.stream()
                        .filter(p -> p.role() == ParticipantRole.PLAYER)
                        .map(PlayerSnapshot::uuid)
                        .toList();
        var teams =
                members.isEmpty()
                        ? List.<TeamSnapshot>of()
                        : List.of(new TeamSnapshot(1, "Red", "red", "&c", members, 0));
        return presentationManifest(mode, Map.of(), teams, roster);
    }

    private static void installDeparture(
            WorkerMatchSession session,
            Plugin plugin,
            WorkerReturnRouter router,
            DurableEventOutbox events,
            Runnable reset)
            throws Exception {
        var cards =
                new WorkerCards(
                        new org.bukkit.NamespacedKey("test", "card"),
                        session.manifest(),
                        (team, player) ->
                                new WorkerCardMapRenderer(
                                        session.manifest(),
                                        team,
                                        player,
                                        BingoWorkerRuntime.of(session).board()),
                        ink.ziip.championshipscore.platform.bukkit.map.PacketMapSender
                                .PACKET_EVENTS);
        set(session.runtime(), "cards", cards);
        set(session, "travel", new WorkerTravel(session, plugin, new PlatformScheduler(plugin)));
        WorkerConfig config =
                new WorkerConfig(
                        true,
                        "worker",
                        null,
                        null,
                        "BungeeCord",
                        "cc",
                        null,
                        false,
                        ink.ziip.championshipscore.auth.ProxyForwardingTicket.Verifier.disabled(),
                        "");
        set(
                session,
                "departure",
                new WorkerDeparture(
                        session,
                        plugin,
                        config,
                        router,
                        events,
                        () -> {
                            reset.run();
                            return CompletableFuture.completedFuture(null);
                        },
                        org.mockito.Mockito.mock(
                                ink.ziip.championshipscore.worker.storage.WorkerMatchJournal.class),
                        () -> session));
    }

    private static WorkerMatchSession finishedSession(MatchManifest manifest) throws Exception {
        var session = allocate(WorkerMatchSession.class);
        var lifecycle = new MatchStateMachine();
        for (MatchState next :
                List.of(
                        MatchState.PREPARING,
                        MatchState.READY,
                        MatchState.ROUTING,
                        MatchState.COUNTDOWN,
                        MatchState.RUNNING,
                        MatchState.SETTLING,
                        MatchState.FINISHED)) lifecycle.transitionTo(next);
        set(session, "manifest", manifest);
        set(session, "lifecycle", lifecycle);
        installDeparture(session, proxy(Plugin.class, (p, m, a) -> null), null, null, () -> {});
        set(
                session,
                "participants",
                new WorkerRoster(
                        manifest.participants().stream()
                                .collect(
                                        java.util.stream.Collectors.toMap(
                                                PlayerSnapshot::uuid, p -> p))));
        return session;
    }

    @Nested
    class TeammateTeleport {
        @Test
        void onlyOriginalLivePlayerSnapshotsInTheSameTeamCanTeleport() throws Exception {
            var source = new PlayerSnapshot(UUID.randomUUID(), "Source", ParticipantRole.PLAYER, 1);
            var target = new PlayerSnapshot(UUID.randomUUID(), "Target", ParticipantRole.PLAYER, 1);
            var roster = new HashMap<UUID, PlayerSnapshot>();
            roster.put(source.uuid(), source);
            roster.put(target.uuid(), target);
            var session = allocate(WorkerMatchSession.class);
            set(session, "participants", new WorkerRoster(roster));
            set(
                    session,
                    "plugin",
                    proxy(
                            Plugin.class,
                            (p, m, a) -> {
                                assertEquals("isEnabled", m.getName());
                                return true;
                            }));
            var lifecycle = new MatchStateMachine();
            set(lifecycle, "state", MatchState.RUNNING);
            set(session, "lifecycle", lifecycle);
            assertTrue(teammates(session, source, target));
            for (var replacement :
                    List.of(
                            new PlayerSnapshot(
                                    target.uuid(), "Target", ParticipantRole.SPECTATOR, 1),
                            new PlayerSnapshot(target.uuid(), "Target", ParticipantRole.PLAYER, 2),
                            new PlayerSnapshot(
                                    target.uuid(), "Target", ParticipantRole.PLAYER, 1))) {
                roster.put(target.uuid(), replacement);
                assertFalse(teammates(session, source, target));
                assertEquals(
                        replacement.role() == ParticipantRole.PLAYER && replacement.teamId() == 1,
                        teammates(session, source, replacement),
                        replacement.toString());
            }
            roster.remove(target.uuid());
            assertFalse(teammates(session, source, target));
            roster.put(target.uuid(), target);
            roster.put(
                    source.uuid(),
                    new PlayerSnapshot(source.uuid(), "Source", ParticipantRole.SPECTATOR, 1));
            assertFalse(teammates(session, source, target));
            roster.put(source.uuid(), source);
            for (var state : MatchState.values())
                if (state != MatchState.RUNNING) {
                    set(lifecycle, "state", state);
                    assertFalse(teammates(session, source, target), state.name());
                }
        }

        private static boolean teammates(
                WorkerMatchSession session, PlayerSnapshot source, PlayerSnapshot target)
                throws Exception {
            return session.currentTeammates(source, target);
        }
    }

    @Nested
    class TaskCompletion {
        @Test
        void observationsFromRemovedOrReplacedRolesCannotReachScoringOrCompletionHistory()
                throws Exception {
            var original =
                    new PlayerSnapshot(UUID.randomUUID(), "Original", ParticipantRole.PLAYER, 2);
            var session = allocate(WorkerMatchSession.class);
            var lifecycle = new MatchStateMachine();
            field(MatchStateMachine.class, "state").set(lifecycle, MatchState.RUNNING);
            set(session, "lifecycle", lifecycle);
            var roster = new HashMap<UUID, PlayerSnapshot>();
            set(session, "participants", new WorkerRoster(roster));
            var player =
                    proxy(
                            org.bukkit.entity.Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> original.uuid();
                                        case "isOnline" -> true;
                                        case "getGameMode" -> org.bukkit.GameMode.SURVIVAL;
                                        default -> throw new AssertionError(m.getName());
                                    });
            var server = proxy(org.bukkit.Server.class, (p, m, a) -> player);
            set(session, "plugin", proxy(Plugin.class, (p, m, a) -> server));
            var observed = new WorkerObjectives(List.of());
            var board = allocate(WorkerBoard.class);
            var progress = new WorkerProgress(session, board, null, List.of());
            var check = new WorkerProgress.Check(player, original, observed);
            set(board, "differentialObjectives", Map.of());
            set(board, "objectives", observed);
            // Scoring and history are intentionally absent: stale observations must return first.
            progress.acceptCompletion(check, 0);
            for (var role : ParticipantRole.values()) {
                roster.put(
                        original.uuid(),
                        new PlayerSnapshot(
                                original.uuid(),
                                "Original",
                                role,
                                role == ParticipantRole.PLAYER ? 2 : null));
                progress.acceptCompletion(check, 0);
            }
            roster.put(original.uuid(), original);
            set(board, "objectives", observed.nextLayout(List.of()));
            progress.acceptCompletion(check, 0);
            field(MatchStateMachine.class, "state").set(lifecycle, MatchState.FINISHED);
            progress.acceptCompletion(check, 0);
        }

        @Test
        @SuppressWarnings("unchecked")
        void acceptedCooperativeCreditKeepsOriginalIdentityTimeAndClaimOrderAfterRosterRemoval()
                throws Exception {
            var player =
                    new PlayerSnapshot(UUID.randomUUID(), "Original", ParticipantRole.PLAYER, 2);
            var teams = new LinkedHashMap<Integer, TeamSnapshot>();
            teams.put(1, new TeamSnapshot(1, "First", "red", "#ff0000", List.of(), 0));
            teams.put(
                    2, new TeamSnapshot(2, "Second", "blue", "#0000ff", List.of(player.uuid()), 0));
            var third = new TeamSnapshot(3, "Third", "green", "#00ff00", List.of(), 0);
            var sourceTeams = List.of(teams.get(1), teams.get(2), third);
            teams.put(3, third);
            // Deliberately reverse the lookup map; source order belongs to manifest.teams().
            var lookup = new LinkedHashMap<Integer, TeamSnapshot>();
            for (int id : List.of(3, 2, 1)) lookup.put(id, teams.get(id));
            var tasks =
                    java.util.stream.IntStream.range(0, 9)
                            .mapToObj(
                                    i ->
                                            new BingoTaskSpec(
                                                    i,
                                                    "item-" + i,
                                                    "item",
                                                    WorkerPresentationFixture.stone()))
                            .toList();
            var scoring =
                    new BingoScoringRules(
                            3,
                            List.of(40, 30),
                            50,
                            3,
                            10,
                            new BingoVariantRules(
                                    BingoMode.POINTS, BingoDifficulty.NORMAL, 1, BingoRemix.COOP));
            var runtime =
                    new BingoRuntimeRules(
                            new BingoStartRules(5, 5, 64, 0, 16, 0, List.of()),
                            false,
                            45,
                            List.of(),
                            BingoIntroductionMode.ADVENTURE,
                            null,
                            null,
                            new WorldMatchPresentation(Map.of()));
            var manifest =
                    new MatchManifest(
                            ProtocolVersion.CURRENT,
                            UUID.randomUUID(),
                            1,
                            1,
                            "worker",
                            MatchRunMode.GAME,
                            900,
                            42,
                            "hash",
                            scoring,
                            runtime,
                            BingoDeck.shared(tasks),
                            sourceTeams,
                            List.of(player));
            var live = new WorkerBoard(manifest);
            var observed = live.objectivesFor(player.uuid());
            assertTrue(live.complete(player, 0, observed, 147680).isPresent());
            var frozen = live.view(null, null).details();
            assertEquals(
                    List.of(2, 1, 3),
                    frozen.get(0).stream().map(WorkerTaskCompletion::teamId).toList());
            assertThrows(UnsupportedOperationException.class, () -> frozen.get(0).clear());
            var facts = live.view(null, null).details();
            for (var completion : facts.get(0)) {
                assertEquals(player.uuid(), completion.playerId());
                assertEquals(
                        "Original <Second>",
                        PlainTextComponentSerializer.plainText()
                                .serialize(completion.playerName()));
                assertEquals(7384, completion.seconds());
            }
            assertTrue(live.complete(player, 1, observed, 147690).isPresent());
            var outcome = live.finish("force-end");
            assertSame(outcome, live.finish("timer"));
            assertSame(outcome.result(), live.result());
            assertEquals("force-end", outcome.reason());
            assertEquals("2", outcome.attributes().get("lastCompletionSeq"));
            assertEquals(outcome.result().resultHash(), outcome.attributes().get("resultHash"));
            assertEquals(outcome.winner().id(), live.view(null, null).winner());
            assertTrue(live.complete(player, 2, observed, 147700).isEmpty());
            assertTrue(live.advance().isEmpty());
            assertFalse(frozen.containsKey(1));
            assertEquals(
                    List.of(2, 1, 3),
                    frozen.get(0).stream().map(WorkerTaskCompletion::teamId).toList());
        }

        @Test
        void admissionReadsSharedChainAndClaimState() throws Exception {
            var session = allocate(WorkerMatchSession.class);
            UUID match = UUID.randomUUID(), player = UUID.randomUUID();
            var rules =
                    new BingoScoringRules(
                            3,
                            List.of(30),
                            50,
                            2,
                            25,
                            new BingoVariantRules(
                                    BingoMode.POINTS, BingoDifficulty.NORMAL, 1, BingoRemix.CHAIN));
            var engine =
                    new BingoScoringEngine(
                            match,
                            1,
                            rules,
                            List.of(new TeamSnapshot(1, "team", "red", "#ff0000", List.of(player))),
                            Map.of(player, 1));
            var live = engine.liveBoard(42, id -> id);
            assertTrue(live.canAttempt(1, 0));
            assertTrue(live.complete(0, 1, player, 0, 1).isPresent());
            assertFalse(live.canAttempt(1, 0));
            assertFalse(live.canAttempt(1, 8));
            assertTrue(live.canAttempt(1, 1));
            assertArrayEquals(new int[] {0}, engine.completedIndices(1));
        }
    }

    /** Session wiring of {@link WorkerRelease} effects: entity cleanup, router and outbox. */
    @Nested
    class TestResourceRelease {
        @TempDir Path directory;

        @Test
        void ordinaryExitHoldsTheWorldAndSlotUntilEntityRetirement() throws Exception {
            try (var f = new ReleaseFixture(directory)) {
                f.ordinary();
                var result = f.release();
                assertSame(result, f.release());
                assertFalse(f.session.readyForReplacement());
                assertEquals(0, f.resets);
                f.present = false;
                f.retired.run();
                f.confirmDeparture();
                result.get(3, TimeUnit.SECONDS);
                assertTrue(f.session.readyForReplacement());
                assertEquals(1, f.resets);
                assertSame(result, f.release());
            }
        }

        @Test
        void removedViewerEntityMustRetireBeforeAWorldCanBeReleased() throws Exception {
            try (var f = new ReleaseFixture(directory)) {
                f.ordinary();
                var viewer = f.session.participant(f.id);
                set(f.session, "participants", new WorkerRoster(List.of(viewer)));
                f.session.removeRoles(Set.of(f.id), ParticipantRole.SPECTATOR);
                f.session.departure().removed(viewer);
                var result = f.release();
                assertFalse(result.isDone());
                assertEquals(0, f.resets);
                f.present = false;
                f.retired.run();
                f.confirmDeparture();
                result.get(3, TimeUnit.SECONDS);
                assertEquals(1, f.resets);
            }
        }

        @Test
        void oldExitCannotClearOrRouteANewConnection() throws Exception {
            try (var f = new ReleaseFixture(directory)) {
                f.ordinary();
                var result = f.release();
                f.present = false;
                f.queued.run();
                f.confirmDeparture();
                result.get(3, TimeUnit.SECONDS);
                assertTrue(f.session.readyForReplacement());
                assertTrue(
                        ((Map<?, ?>) field(f.router.getClass(), "pending").get(f.router))
                                .isEmpty());
            }
        }

        @Test
        void cancellingEitherSideOfAHandoffKeepsTheBarrierUntilCleanupCompletes() throws Exception {
            try (var f = new ReleaseFixture(directory)) {
                f.ordinary();
                var viewer = new PlayerSnapshot(f.id, "testbot", ParticipantRole.SPECTATOR, null);
                var next = finishedSession(waitingManifest(MatchRunMode.EVENT, List.of(viewer)));
                var transfer = new WorkerRoundHandoff(f.session, next);
                assertTrue(transfer.retain(f.id));
                for (var side : List.of(next, f.session))
                    assertTrue(
                            transfer.matches(
                                    MatchMessages.command(
                                            side.matchId(), side.epoch(), MatchCommandType.ABORT)));
                assertFalse(
                        transfer.matches(
                                MatchMessages.command(
                                        UUID.randomUUID(), 1L, MatchCommandType.ABORT)));
                var result =
                        transfer.start(
                                (PlatformScheduler)
                                        field(f.session.getClass(), "scheduler").get(f.session),
                                failure ->
                                        failure == null && transfer.cancelled()
                                                ? f.session
                                                        .departure()
                                                        .release()
                                                        .thenApply(v -> true)
                                                : CompletableFuture.completedFuture(false));
                var abandoned = f.queued;
                assertSame(result, transfer.cancel());
                assertNotSame(
                        abandoned, f.queued, "abort starts fresh cleanup even if handoff is stuck");
                abandoned.run();
                assertEquals(0, f.resets);
                assertFalse(result.toCompletableFuture().isDone());
                f.present = false;
                f.retired.run();
                f.confirmDeparture();
                assertTrue(result.toCompletableFuture().get(3, TimeUnit.SECONDS));
                assertEquals(1, f.resets);
            }
        }

        @Test
        void retiredCleanupWithLiveConnectionFailsTheHandoffWithoutCancellingIt() throws Exception {
            try (var f = new ReleaseFixture(directory)) {
                f.ordinary();
                var viewer = new PlayerSnapshot(f.id, "testbot", ParticipantRole.SPECTATOR, null);
                var next = finishedSession(waitingManifest(MatchRunMode.EVENT, List.of(viewer)));
                var transfer = new WorkerRoundHandoff(f.session, next);
                var result =
                        transfer.start(
                                (PlatformScheduler)
                                        field(f.session.getClass(), "scheduler").get(f.session),
                                failure -> {
                                    assertNotNull(failure);
                                    assertFalse(transfer.cancelled());
                                    return CompletableFuture.completedFuture(false);
                                });
                assertFalse(result.toCompletableFuture().isDone());
                f.retired.run();
                assertFalse(result.toCompletableFuture().join());
                assertFalse(f.session.readyForReplacement());
            }
        }

        @Test
        void mixedRemovalOnlyRetiresSelectedPlayersAndNeverSpectators() throws Exception {
            var player = UUID.randomUUID();
            var viewer = UUID.randomUUID();
            var session = allocate(WorkerMatchSession.class);
            var roster = new ConcurrentHashMap<UUID, PlayerSnapshot>();
            roster.put(
                    viewer, new PlayerSnapshot(viewer, "viewer", ParticipantRole.SPECTATOR, null));
            roster.put(player, new PlayerSnapshot(player, "p", ParticipantRole.PLAYER, 1));
            set(session, "participants", new WorkerRoster(roster));
            var request = Set.of(player, viewer, UUID.randomUUID());
            assertEquals(
                    Set.of(roster.get(player)),
                    session.removeRoles(request, ParticipantRole.PLAYER));
            assertTrue(session.removeRoles(request, ParticipantRole.PLAYER).isEmpty());
            assertEquals(Set.of(viewer), roster.keySet());
            set(session, "released", true);
            assertTrue(session.removeRoles(request, ParticipantRole.SPECTATOR).isEmpty());
        }

        @Test
        void revokedSeatArrivingAfterAbortDisconnectsWithoutWaitingForCoreOrAnotherAbort()
                throws Exception {
            try (var f = new ReleaseFixture(directory)) {
                f.present = false;
                assertTrue(
                        f.session
                                .round()
                                .abort("test-stop", Set.of(f.id))
                                .toCompletableFuture()
                                .join());
                var release = f.release();
                assertTrue(f.session.round().abort("replay").toCompletableFuture().join());
                f.present = true;
                f.router.request(f.id, () -> !f.session.owns(f.id));
                f.retry();
                assertEquals(0, f.probes);
                assertNotNull(f.queued);
                f.queued.run();
                assertEquals(1, f.kicks);
                assertFalse(release.isDone());
                f.present = false;
                f.confirmDeparture();
                release.get(3, TimeUnit.SECONDS);
            }
        }

        @Test
        void ordinaryMatchesRejectEvenAnEnrolledDisconnectTarget() throws Exception {
            try (var f = new ReleaseFixture(directory)) {
                f.ordinary();
                var result =
                        f.session.round().abort("test-stop", Set.of(f.id)).toCompletableFuture();
                assertThrows(CompletionException.class, result::join);
                assertNull(f.queued);
            }
        }

        @Test
        void disconnectInstructionCannotTargetAnUnknownParticipant() throws Exception {
            try (var f = new ReleaseFixture(directory)) {
                var rejected =
                        f.session
                                .round()
                                .abort("test", Set.of(UUID.randomUUID()))
                                .toCompletableFuture();
                assertThrows(CompletionException.class, rejected::join);
                assertNull(f.retired);
                assertEquals(1L, f.published.getCount());
            }
        }

        @Test
        void retiredEntityTaskCannotReportCleanWhileItsConnectionStillExists() throws Exception {
            try (var f = new ReleaseFixture(directory)) {
                var released = f.release();
                assertFalse(released.isDone());
                f.retired.run();
                assertThrows(CompletionException.class, released::join);
                assertFalse(f.session.departure().complete());
                assertEquals(1L, f.published.getCount());
            }
        }

        @Test
        void departureAndDurablePublicationBothPrecedeTheReleaseAcknowledgement() throws Exception {
            try (var f = new ReleaseFixture(directory)) {
                var released = f.release();
                f.present = false;
                f.retired.run();
                assertFalse(released.isDone());
                f.retry();
                assertTrue(f.published.await(3, TimeUnit.SECONDS));
                assertFalse(released.isDone());
                assertFalse(f.session.departure().complete());
                f.receipt.complete(new DeliveryReceipt(f.event.messageId(), "events", "1-0", 1));
                released.get(3, TimeUnit.SECONDS);
                assertEquals(MatchEventType.RELEASED, f.event.type());
                assertTrue(f.session.departure().complete());
                assertSame(released, f.release());
            }
        }

        @Test
        void cancelReturnRequestIsNotProofThatThePlayerLeftTheBackend() throws Exception {
            try (var f = new ReleaseFixture(directory)) {
                var left = f.router.requestAndAwaitDeparture(f.id).toCompletableFuture();
                f.router.cancel(f.id);
                f.retry();
                assertFalse(left.isDone());
                f.present = false;
                f.retry();
                assertDoesNotThrow(left::join);
            }
        }
    }

    private static final class ReleaseFixture implements AutoCloseable {
        final UUID id = UUID.randomUUID();
        final CompletableFuture<DeliveryReceipt> receipt = new CompletableFuture<>();
        final CountDownLatch published = new CountDownLatch(1);
        MatchEvent event;
        Runnable retired;
        Runnable queued;
        int resets;

        void ordinary() throws Exception {
            set(
                    session,
                    "manifest",
                    presentationManifest(MatchRunMode.GAME, Map.of(), List.of(), List.of()));
            installDeparture(
                    session,
                    (Plugin) field(session.getClass(), "plugin").get(session),
                    router,
                    outbox,
                    () -> resets++);
        }

        boolean present = true;
        final WorkerMatchSession session = allocate(WorkerMatchSession.class);
        final WorkerReturnRouter router;
        int kicks;
        int probes;
        final DurableEventOutbox outbox;

        ReleaseFixture(Path directory) throws Exception {
            var entity =
                    proxy(
                            EntityScheduler.class,
                            (p, m, a) -> {
                                if (m.getName().equals("execute")) {
                                    queued = (Runnable) a[1];
                                    retired = (Runnable) a[2];
                                    return true;
                                }
                                throw new AssertionError(m.getName());
                            });
            var player =
                    proxy(
                            org.bukkit.entity.Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> id;
                                        case "getScheduler" -> entity;
                                        case "isOnline" -> present;
                                        case "kick" -> {
                                            kicks++;
                                            yield null;
                                        }
                                        default -> throw new AssertionError(m.getName());
                                    });
            var global =
                    proxy(
                            GlobalRegionScheduler.class,
                            (p, m, a) -> {
                                if (m.getName().equals("runAtFixedRate")) return null;
                                if (m.getName().equals("execute")) {
                                    ((Runnable) a[1]).run();
                                    return null;
                                }
                                throw new AssertionError(m.getName());
                            });
            var server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getPlayer" -> present ? player : null;
                                        case "getMessenger" ->
                                                proxy(
                                                        org.bukkit.plugin.messaging.Messenger.class,
                                                        (x, y, z) -> null);
                                        case "getGlobalRegionScheduler" -> global;
                                        default -> throw new AssertionError(m.getName());
                                    });
            var plugin =
                    proxy(
                            Plugin.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getServer" -> server;
                                        case "isEnabled" -> false;
                                        case "getLogger" ->
                                                java.util.logging.Logger.getAnonymousLogger();
                                        default -> throw new AssertionError(m.getName());
                                    });
            router =
                    new WorkerReturnRouter(
                            plugin,
                            new PluginMessagePlayerRouter(plugin, "BungeeCord"),
                            "core",
                            () -> {
                                probes++;
                                return CompletableFuture.completedFuture(false);
                            },
                            session::disconnectOnReturn);
            outbox =
                    new DurableEventOutbox(
                            e -> {
                                event = e;
                                published.countDown();
                                return receipt;
                            },
                            directory);
            outbox.initialize();
            var lifecycle = new MatchStateMachine();
            lifecycle.transitionTo(MatchState.ABORTED);
            set(session, "plugin", plugin);
            set(
                    session,
                    "manifest",
                    presentationManifest(MatchRunMode.TEST, Map.of(), List.of(), List.of()));
            set(session, "lifecycle", lifecycle);
            set(
                    session,
                    "participants",
                    new WorkerRoster(
                            Map.of(
                                    id,
                                    new PlayerSnapshot(
                                            id, "testbot", ParticipantRole.SPECTATOR, null))));
            var projection = new WorkerTeamProjection(plugin, session.manifest());
            set(session, "teamProjection", projection);
            set(session, "scheduler", new PlatformScheduler(plugin));
            set(session, "returnRouter", router);
            set(session, "events", new WorkerEvents(session.manifest(), outbox));
            installDeparture(session, plugin, router, outbox, () -> {});
        }

        CompletableFuture<Void> release() throws Exception {
            return session.departure().release().toCompletableFuture();
        }

        void confirmDeparture() throws Exception {
            retry();
            assertTrue(published.await(3, TimeUnit.SECONDS));
            assertEquals("reset", event.attributes().get("worlds"));
            receipt.complete(new DeliveryReceipt(event.messageId(), "events", "1-0", 1));
        }

        void retry() {
            router.retryPending();
        }

        @Override
        public void close() {
            outbox.close();
        }
    }
}
