package ink.ziip.championshipscore.games.world.execution;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.game.world.LocalWorldExecutionGateway;
import ink.ziip.championshipscore.core.game.world.WorldExecutionRouter;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.games.bingo.execution.RemoteBingoSlot;
import ink.ziip.championshipscore.games.world.bingo.RemoteBingoRounds;
import ink.ziip.championshipscore.protocol.MatchCommand;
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
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.support.TestLeaseFixture;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;

@org.junit.jupiter.api.extension.ExtendWith(
        ink.ziip.championshipscore.core.config.ConfigurationStateExtension.class)
class RemoteWorldReleaseTest {
    @org.junit.jupiter.api.BeforeEach
    void enableGameTestsForFixture() {
        ink.ziip.championshipscore.core.config.CCConfig.TEST_ENABLED = true;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            value = MatchRunMode.class,
            names = {"GAME", "EVENT"})
    void formalReadyCommitsWhenNobodyOnCoreHasToTravel(MatchRunMode mode) throws Exception {
        UUID retained = UUID.randomUUID();
        UUID offline = UUID.randomUUID();
        var match = match(mode, false);
        var template = match.manifest();
        set(
                match,
                "manifest",
                new MatchManifest(
                        template.protocolVersion(),
                        template.matchId(),
                        template.epoch(),
                        template.createdAtEpochMilli(),
                        template.workerId(),
                        mode,
                        template.durationSeconds(),
                        template.cardSeed(),
                        template.configHash(),
                        template.scoring(),
                        template.runtimeRules(),
                        template.deck(),
                        List.of(
                                new TeamSnapshot(
                                        1, "red", "red", "red", List.of(retained, offline))),
                        List.of(
                                new PlayerSnapshot(
                                        retained, "staying", ParticipantRole.PLAYER, 1, false, 0D),
                                new PlayerSnapshot(
                                        offline,
                                        "offline",
                                        ParticipantRole.PLAYER,
                                        1,
                                        false,
                                        0D))));
        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        var arena = allocate(RemoteBingoSlot.class);
        set(arena, "plugin", plugin);
        set(arena, "gameStageEnum", ink.ziip.championshipscore.spi.game.GameStageEnum.LOADING);
        var commands = new ArrayList<MatchCommand>();
        var scheduler = globalScheduler(Runnable::run);
        var server =
                proxy(
                        org.bukkit.Server.class,
                        (p, m, a1) ->
                                m.getName().equals("getGlobalRegionScheduler") ? scheduler : null);
        set(plugin, "server", server);
        set(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
        set(
                match,
                "scheduler",
                new ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler(plugin));
        set(match, "plugin", plugin);
        set(match, "instance", arena);
        set(match, "workerServer", "worker");
        set(match, "seats", new RemoteWorldSeats(match));
        set(
                match,
                "router",
                (ink.ziip.championshipscore.protocol.transport.PlayerRoutingGateway)
                        route -> fail("Nobody on Core should travel"));
        set(
                match,
                "commands",
                new ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher() {
                    @Override
                    public CompletionStage<
                                    ink.ziip.championshipscore.protocol.transport.DeliveryReceipt>
                            publishManifest(MatchManifest ignored) {
                        throw new AssertionError("unexpected manifest");
                    }

                    @Override
                    public CompletionStage<
                                    ink.ziip.championshipscore.protocol.transport.DeliveryReceipt>
                            publishCommand(MatchCommand command) {
                        commands.add(command);
                        return CompletableFuture.completedFuture(null);
                    }

                    @Override
                    public void close() {}
                });
        match.markPreparing();
        assertTrue(
                match.apply(
                                MatchMessages.event(
                                        template.matchId(),
                                        1,
                                        1,
                                        MatchEventType.READY,
                                        Map.of(
                                                "configHash", template.configHash(),
                                                "retainedPlayers", retained.toString()),
                                        Clock.systemUTC()))
                        .toCompletableFuture()
                        .join());
        assertEquals(MatchState.COUNTDOWN, match.state());
        assertEquals(
                List.of(MatchCommandType.START_COMMIT),
                commands.stream().map(MatchCommand::type).toList());
        assertTrue(match.pendingArrivalPlayers().isEmpty());
    }

    @Test
    void retryAfterBingoPresentationFailureDoesNotRepeatLiveScoreOrSubmission() throws Exception {
        var template = match(MatchRunMode.TEST, false).manifest();
        var id = UUID.randomUUID();
        var manifest =
                new MatchManifest(
                        template.protocolVersion(),
                        template.matchId(),
                        template.epoch(),
                        template.createdAtEpochMilli(),
                        template.workerId(),
                        template.runMode(),
                        template.durationSeconds(),
                        template.cardSeed(),
                        template.configHash(),
                        template.scoring(),
                        template.runtimeRules(),
                        template.deck(),
                        List.of(new TeamSnapshot(1, "red", "red", "red", List.of(id))),
                        List.of(
                                new PlayerSnapshot(
                                        id, "player", ParticipantRole.PLAYER, 1, false, 0D)));
        var slot = mock(RemoteBingoSlot.class, RETURNS_DEEP_STUBS);
        var team = mock(ink.ziip.championshipscore.api.team.ChampionshipTeam.class);
        when(team.getId()).thenReturn(1);
        when(slot.getGameTeams()).thenReturn(List.of(team));
        when(slot.getGameConfig().getAreaName()).thenReturn("area");
        var event =
                MatchMessages.event(
                        manifest.matchId(),
                        1,
                        1,
                        MatchEventType.TASK_COMPLETED,
                        Map.of(
                                "teamId",
                                "1",
                                "playerId",
                                id.toString(),
                                "cellIndex",
                                "0",
                                "observedGameTick",
                                "1"),
                        Clock.systemUTC());
        var scoring =
                new ink.ziip.championshipscore.games.world.bingo.RemoteBingoScoring(
                        null, slot, manifest);
        var points = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(
                        call -> {
                            points.addAndGet(call.getArgument(1));
                            throw new IllegalStateException("presentation");
                        })
                .when(slot)
                .applyAward(eq(id), anyInt());
        assertThrows(IllegalStateException.class, () -> scoring.complete(event));
        assertEquals(1, points.get());
        scoring.complete(event);
        assertEquals(1, points.get());
        var engine = new ink.ziip.championshipscore.bingo.engine.BingoScoringEngine(manifest);
        engine.apply(MatchMessages.completionObservation(event));
        var finish =
                MatchMessages.event(
                        manifest.matchId(),
                        1,
                        2,
                        MatchEventType.FINISHED,
                        Map.of(
                                "resultHash",
                                engine.result().resultHash(),
                                "lastCompletionSeq",
                                "1"),
                        Clock.systemUTC());
        assertEquals(1, scoring.seal(finish).size());
    }

    @Test
    void failedRemoveCanBeRepublishedAndDuplicatesWaitForAck() throws Exception {
        var commands = new ArrayList<MatchCommand>();
        var spectators =
                new RemoteWorldSpectators(
                        match(MatchRunMode.TEST, false).manifest(),
                        command -> {
                            commands.add(command);
                            return commands.size() == 1
                                    ? CompletableFuture.failedFuture(new IllegalStateException())
                                    : CompletableFuture.completedFuture(null);
                        });
        var viewer = UUID.randomUUID();
        spectators.add(viewer, "viewer", 0, ignored -> fail());
        var first = spectators.remove(viewer);
        spectators.ready();
        assertThrows(CompletionException.class, () -> first.toCompletableFuture().join());
        assertFalse(spectators.spectator(viewer));
        var retry = spectators.remove(viewer).toCompletableFuture();
        var duplicate = spectators.remove(viewer).toCompletableFuture();
        assertEquals(2, commands.size());
        assertFalse(duplicate.isDone());
        var command = commands.getLast();
        spectators.acknowledge(
                MatchMessages.event(
                        command.matchId(),
                        1,
                        1,
                        MatchEventType.SPECTATOR_REMOVED,
                        Map.of(
                                "playerId",
                                viewer.toString(),
                                "commandId",
                                command.messageId().toString()),
                        Clock.systemUTC()));
        assertTrue(retry.join());
        assertTrue(duplicate.join());
        assertTrue(spectators.remove(viewer).toCompletableFuture().join());
        assertEquals(2, commands.size());
    }

    @Test
    void duplicateNormalTestStopWaitsForWorkerRelease() throws Exception {
        var match = match(MatchRunMode.TEST, false);
        var id = match.manifest().matchId();
        var lifecycle = (MatchStateMachine) field(RemoteWorldMatch.class, "lifecycle").get(match);
        for (var state :
                List.of(
                        MatchState.PREPARING,
                        MatchState.READY,
                        MatchState.ROUTING,
                        MatchState.COUNTDOWN,
                        MatchState.RUNNING)) lifecycle.transitionTo(state);
        var redis = mock(ink.ziip.championshipscore.redis.RedisMatchTransport.class);
        when(redis.publishCommand(any())).thenReturn(CompletableFuture.completedFuture(null));
        var service =
                new ink.ziip.championshipscore.games.world.execution.control.WorldStopService(
                        null, Map.of(id, match), () -> redis, null);
        var first = service.stopMatch(id, "stop", true).toCompletableFuture();
        var second = service.stopMatch(id, "stop", true).toCompletableFuture();
        lifecycle.transitionTo(MatchState.SETTLING);
        lifecycle.transitionTo(MatchState.FINISHED);
        ((CompletableFuture<?>) field(RemoteWorldMatch.class, "terminal").get(match))
                .complete(null);
        var late = service.stopMatch(id, "stop", true).toCompletableFuture();
        verify(redis, times(1)).publishCommand(any());
        for (var result : List.of(first, second, late)) assertFalse(result.isDone());
        ((CompletableFuture<?>) field(RemoteWorldMatch.class, "resourcesReleased").get(match))
                .complete(null);
        for (var result : List.of(first, second, late)) assertTrue(result.join());
    }

    @Test
    void spectatorLeaveClearsOwnershipBeforeReturnAndRetriesWithoutWaitingForWorkerAck()
            throws Exception {
        var match = match(MatchRunMode.EVENT, false);
        var viewer = UUID.randomUUID();
        var other = UUID.randomUUID();
        var arena = allocate(RemoteBingoSlot.class);
        set(match, "instance", arena);
        match.addSpectator(viewer, "viewer", 0, () -> true);
        match.addSpectator(other, "other", 0, () -> true);
        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        var manager = allocate(ink.ziip.championshipscore.core.game.manager.GameManager.class);
        set(plugin, "gameManager", manager);
        set(manager, "plugin", plugin);
        set(
                manager,
                "spectatorManager",
                new ink.ziip.championshipscore.core.game.spectate.SpectatorManager(
                        plugin, manager));
        set(arena, "plugin", plugin);
        ink.ziip.championshipscore.core.game.spectate.SpectatorFixture.assign(
                manager, viewer, arena);
        ink.ziip.championshipscore.core.game.spectate.SpectatorFixture.assign(
                manager, other, arena);
        set(
                plugin,
                "visibilityManager",
                new ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager(plugin));
        set(match, "plugin", plugin);
        var published = new ArrayList<MatchCommand>();
        set(
                match,
                "commands",
                proxy(
                        ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher.class,
                        (p, method, args) -> {
                            assertEquals("publishCommand", method.getName());
                            assertNull(match.roleOf(viewer));
                            assertNull(manager.getPlayerSpectatorStatus(viewer));
                            published.add((MatchCommand) args[0]);
                            return published.size() == 1
                                    ? CompletableFuture.failedFuture(
                                            new IllegalStateException("offline"))
                                    : CompletableFuture.completedFuture(null);
                        }));
        var event =
                MatchMessages.event(
                        match.manifest().matchId(),
                        1,
                        1,
                        MatchEventType.PLAYER_LEFT,
                        Map.of(
                                "playerId",
                                viewer.toString(),
                                "intent",
                                "spectator-leave",
                                "revision",
                                "1"),
                        Clock.systemUTC());
        var server = field(org.bukkit.Bukkit.class, "server");
        Object previous = server.get(null);
        try {
            server.set(null, proxy(org.bukkit.Server.class, (p, method, args) -> null));
            assertThrows(
                    CompletionException.class,
                    () -> match.apply(event).toCompletableFuture().join());
            assertTrue(match.apply(event).toCompletableFuture().join());
            assertTrue(match.apply(event).toCompletableFuture().join());
        } finally {
            server.set(null, previous);
        }
        assertEquals(2, published.size());
        assertEquals(published.getFirst().messageId(), published.getLast().messageId());
        assertEquals(MatchCommandType.REMOVE_SPECTATOR, published.getLast().type());
        assertEquals(viewer.toString(), published.getLast().attributes().get("playerId"));
        assertEquals(Set.of(other), arena.getSpectatorUniqueIds());
        assertSame(arena, manager.getPlayerSpectatorStatus(other));
    }

    @Test
    void onlyTheLatestViewerOperationIsPublishedAfterReadyAndMayRoute() throws Exception {
        var published = new ArrayList<MatchCommand>();
        var viewers =
                new RemoteWorldSpectators(
                        match(MatchRunMode.GAME, false).manifest(),
                        command -> {
                            published.add(command);
                            return new CompletableFuture<>(); // an event can arrive before the
                            // Redis receipt
                        });
        UUID id = UUID.randomUUID();
        var stale = viewers.add(id, "viewer", 1, ignored -> fail("routed superseded add"));
        var remove = viewers.remove(id);
        var latest =
                viewers.add(
                        id,
                        "viewer",
                        1,
                        current -> CompletableFuture.completedFuture(current.getAsBoolean()));
        assertTrue(published.isEmpty());
        viewers.ready();
        assertEquals(1, published.size());
        assertFalse(stale.toCompletableFuture().join());
        assertFalse(remove.toCompletableFuture().join());
        var command = published.getFirst();
        assertEquals("3", command.attributes().get("revision"));
        assertEquals(MatchCommandType.ADD_SPECTATOR, command.type());
        for (var fields :
                List.of(
                        Map.of(
                                "playerId",
                                id.toString(),
                                "commandId",
                                UUID.randomUUID().toString()),
                        Map.of("playerId", id.toString()))) {
            assertTrue(
                    viewers.acknowledge(
                            MatchMessages.event(
                                    command.matchId(),
                                    1,
                                    1,
                                    MatchEventType.SPECTATOR_ADDED,
                                    fields,
                                    Clock.systemUTC())));
            assertFalse(latest.toCompletableFuture().isDone());
        }
        var fields = Map.of("playerId", id.toString(), "commandId", command.messageId().toString());
        assertTrue(
                viewers.acknowledge(
                        MatchMessages.event(
                                command.matchId(),
                                1,
                                2,
                                MatchEventType.SPECTATOR_REMOVED,
                                fields,
                                Clock.systemUTC())));
        assertFalse(latest.toCompletableFuture().isDone());
        assertTrue(
                viewers.acknowledge(
                        MatchMessages.event(
                                command.matchId(),
                                1,
                                3,
                                MatchEventType.SPECTATOR_ADDED,
                                fields,
                                Clock.systemUTC())));
        assertTrue(latest.toCompletableFuture().join());
    }

    @Test
    void oldLeaveAndDelayedAckCannotAffectReentryEvenIfRemovalWasNotConfirmed() throws Exception {
        var published = new ArrayList<MatchCommand>();
        var viewers =
                new RemoteWorldSpectators(
                        match(MatchRunMode.GAME, false).manifest(),
                        command -> {
                            published.add(command);
                            return published.size() == 2
                                    ? CompletableFuture.failedFuture(
                                            new IllegalStateException("offline"))
                                    : CompletableFuture.completedFuture(null);
                        });
        UUID id = UUID.randomUUID();
        viewers.ready();
        var first = viewers.add(id, "viewer", 1, ignored -> fail("unexpected transfer"));
        var add = published.getFirst();
        var leave =
                MatchMessages.event(
                        add.matchId(),
                        1,
                        1,
                        MatchEventType.PLAYER_LEFT,
                        Map.of(
                                "playerId",
                                id.toString(),
                                "intent",
                                "spectator-leave",
                                "revision",
                                "1"),
                        Clock.systemUTC());
        assertThrows(
                CompletionException.class,
                () -> viewers.leave(leave, id, () -> {}).toCompletableFuture().join());
        assertFalse(first.toCompletableFuture().join());
        var latest = viewers.add(id, "viewer", 1, ignored -> fail("unexpected transfer"));
        assertNotEquals(add.messageId(), published.getLast().messageId());
        assertTrue(
                viewers.leave(leave, id, () -> fail("stale cleanup")).toCompletableFuture().join());
        assertEquals(3, published.size());
        assertTrue(viewers.dynamic(id));
        viewers.acknowledge(
                MatchMessages.event(
                        add.matchId(),
                        1,
                        2,
                        MatchEventType.SPECTATOR_ADDED,
                        Map.of("playerId", id.toString(), "commandId", add.messageId().toString()),
                        Clock.systemUTC()));
        assertFalse(latest.toCompletableFuture().isDone());
        viewers.close();
        assertFalse(latest.toCompletableFuture().join());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            value = MatchRunMode.class,
            names = {"TEST", "TEST_EVENT"})
    void revokedTestIdentitiesSurviveLossOfTheEphemeralPlayerCache(MatchRunMode mode)
            throws Exception {
        var match = match(mode, true);
        var bot = UUID.randomUUID();
        var developer = UUID.randomUUID();
        var old = match.manifest();
        set(
                match,
                "manifest",
                new MatchManifest(
                        old.protocolVersion(),
                        old.matchId(),
                        old.epoch(),
                        old.createdAtEpochMilli(),
                        old.workerId(),
                        old.runMode(),
                        old.durationSeconds(),
                        old.cardSeed(),
                        old.configHash(),
                        old.scoring(),
                        old.runtimeRules(),
                        old.deck(),
                        old.teams(),
                        List.of(
                                new PlayerSnapshot(bot, "testbot", ParticipantRole.SPECTATOR, null),
                                new PlayerSnapshot(
                                        developer, "developer", ParticipantRole.SPECTATOR, null))));
        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        var players = new PlayerManager(null);
        players.prepareEphemeralTestIdentity("testbot", bot);
        players.addPlayer(developer);
        set(plugin, "playerManager", players);
        set(match, "plugin", plugin);
        var sessions = new ink.ziip.championshipscore.core.test.TestSessionManager(null);
        sessions.createSession(
                ink.ziip.championshipscore.core.test.TestSessionMode.SINGLE_GAME,
                ink.ziip.championshipscore.core.test.TestRoster.fromBotUsernames(
                        java.util.stream.IntStream.range(0, 64)
                                .mapToObj(i -> i == 0 ? "testbot" : "testbot" + i)
                                .toList()));
        var now = java.time.Instant.now();
        TestLeaseFixture.grant(sessions, "testbot", bot, now.plusSeconds(3600), now);
        set(plugin, "testSessionManager", sessions);
        assertEquals(
                "",
                match.abortCommand("natural-first-round").attributes().get("disconnectPlayers"));
        sessions.closeActiveSession();
        players.removeEphemeralTestIdentity(bot);
        assertEquals(
                bot.toString(),
                match.abortCommand("explicit-stop").attributes().get("disconnectPlayers"));
        assertFalse(
                match(MatchRunMode.GAME, true)
                        .abortCommand("normal")
                        .attributes()
                        .containsKey("disconnectPlayers"));
    }

    private RemoteWorldMatch match(MatchRunMode mode, boolean terminal) throws Exception {
        return match(mode, terminal, UUID.randomUUID(), 1);
    }

    private RemoteWorldMatch match(MatchRunMode mode, boolean terminal, UUID id, long epoch)
            throws Exception {
        var manifest =
                new MatchManifest(
                        ProtocolVersion.CURRENT,
                        id,
                        epoch,
                        1,
                        "worker",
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
        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        var scheduler = globalScheduler(submit);
        set(
                plugin,
                "server",
                proxy(
                        org.bukkit.Server.class,
                        (p, method, args) ->
                                method.getName().equals("getGlobalRegionScheduler")
                                        ? scheduler
                                        : null));
        var arena = allocate(RemoteBingoSlot.class);
        set(arena, "plugin", plugin);
        set(arena, "teams", List.of());
        set(arena, "gameStageEnum", ink.ziip.championshipscore.spi.game.GameStageEnum.WAITING);
        set(arena, "run", allocate(ink.ziip.championshipscore.core.game.instance.GameRun.class));
        var match =
                new RemoteWorldMatch(
                        plugin,
                        manifest,
                        arena,
                        null,
                        null,
                        "worker",
                        null,
                        (event, owner) -> CompletableFuture.completedFuture(null));
        if (terminal) match.abortLocally();
        return match;
    }

    private static class Publisher
            implements ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher {
        final List<MatchCommand> commands = new ArrayList<>();
        final CompletableFuture<ink.ziip.championshipscore.protocol.transport.DeliveryReceipt>
                manifest = new CompletableFuture<>();
        final CompletableFuture<ink.ziip.championshipscore.protocol.transport.DeliveryReceipt>
                prepare = new CompletableFuture<>();
        int sent;

        @Override
        public CompletionStage<ink.ziip.championshipscore.protocol.transport.DeliveryReceipt>
                publishManifest(MatchManifest value) {
            sent++;
            return manifest;
        }

        @Override
        public CompletionStage<ink.ziip.championshipscore.protocol.transport.DeliveryReceipt>
                publishCommand(MatchCommand value) {
            commands.add(value);
            return prepare;
        }

        @Override
        public void close() {}
    }

    @Test
    void cancelledReservationNeverIssuesPrepareRegardlessOfWhichCallbackIsLate() throws Exception {
        for (String step : List.of("insert", "manifest", "manifest-failed", "retired", "publish")) {
            var match = match(MatchRunMode.TEST, false);
            var publisher = new Publisher();
            set(match, "commands", publisher);
            var saved = new CompletableFuture<Void>();
            var cancelled = new CompletableFuture<Void>();
            var started =
                    match.open(
                                    saved,
                                    () -> {
                                        if (step.equals("retired"))
                                            throw new CancellationException("retired generation");
                                    })
                            .toCompletableFuture();
            if (!step.equals("insert")) saved.complete(null);
            if (step.equals("manifest-failed"))
                publisher.manifest.completeExceptionally(new IllegalStateException("offline"));
            if (step.equals("retired") || step.equals("publish")) publisher.manifest.complete(null);
            if (step.equals("publish")) {
                assertEquals(MatchState.PREPARING, match.state());
                publisher.prepare.completeExceptionally(new IllegalStateException("unknown"));
                assertTrue(started.isCompletedExceptionally());
                assertFalse(
                        match.cancelUnsent(
                                () -> fail("a lost PREPARE receipt still owns the slot")));
                assertEquals(1, publisher.commands.size());
                assertFalse(match.resourcesReleased());
                continue;
            }
            assertTrue(
                    match.cancelUnsent(
                            () -> {
                                assertTrue(saved.isDone());
                                return cancelled;
                            }));
            assertTrue(started.isDone());
            assertEquals(MatchState.ABORTED, match.state());
            assertFalse(match.markAbortRequested());
            assertFalse(match.releaseDue(System.currentTimeMillis() + 9999999));
            saved.complete(null);
            publisher.manifest.complete(null);
            assertEquals(step.equals("insert") ? 0 : 1, publisher.sent);
            assertTrue(publisher.commands.isEmpty());
            assertFalse(match.resourcesReleased());
            cancelled.complete(null);
            assertTrue(match.resourcesReleased());
        }
    }

    private static class Journal extends ink.ziip.championshipscore.core.rank.RankManager {
        private Journal() {
            super(null);
        }

        int attempts;
        CompletableFuture<Boolean> accepted;

        @Override
        public CompletionStage<Boolean> addPlayerPointsBatch(
                Collection<ink.ziip.championshipscore.core.rank.PointSubmission> rows,
                ink.ziip.championshipscore.spi.game.GameExecutionContext context) {
            attempts++;
            return accepted;
        }
    }

    @Test
    void
            delayedOrRejectedJournalSubmissionHasOneTerminalDecisionAndCannotBeTimedOutAsAnOfflineWorker()
                    throws Exception {
        for (String response : List.of("durable", "rejected", "invalid", "bad-hash")) {
            var match = match(MatchRunMode.EVENT, false);
            var journal = allocate(Journal.class);
            journal.accepted = new CompletableFuture<>();
            set(field(RemoteWorldMatch.class, "plugin").get(match), "rankManager", journal);
            var lifecycle =
                    (MatchStateMachine) field(RemoteWorldMatch.class, "lifecycle").get(match);
            for (var state :
                    List.of(
                            MatchState.PREPARING,
                            MatchState.READY,
                            MatchState.ROUTING,
                            MatchState.COUNTDOWN,
                            MatchState.RUNNING)) lifecycle.transitionTo(state);
            var manifest = match.manifest();
            var result =
                    new ink.ziip.championshipscore.bingo.engine.BingoScoringEngine(manifest)
                            .result();
            var event =
                    MatchMessages.event(
                            manifest.matchId(),
                            manifest.epoch(),
                            1,
                            MatchEventType.FINISHED,
                            Map.of(
                                    "resultHash",
                                    response.equals("bad-hash") ? "invalid" : result.resultHash(),
                                    "lastCompletionSeq",
                                    "0"),
                            Clock.systemUTC());
            var applied = match.apply(event).toCompletableFuture();
            var duplicate = match.apply(event).toCompletableFuture();
            if (!response.equals("bad-hash")) {
                assertEquals(MatchState.SETTLING, match.state());
                assertFalse(match.heartbeatExpired(System.currentTimeMillis() + 999999, 1));
                assertFalse(match.terminalFuture().isDone());
                assertFalse(applied.isDone());
                assertFalse(duplicate.isDone());
                if (response.equals("invalid"))
                    journal.accepted.completeExceptionally(
                            new IllegalStateException("invalid batch"));
                else journal.accepted.complete(response.equals("durable"));
            }
            assertTrue(applied.get(2, TimeUnit.SECONDS));
            assertTrue(duplicate.get(2, TimeUnit.SECONDS));
            assertEquals(response.equals("bad-hash") ? 0 : 1, journal.attempts);
            assertTrue(match.terminalFuture().isDone());
            assertFalse(match.resourcesReleased());
            assertEquals(
                    response.equals("durable") ? MatchState.FINISHED : MatchState.ABORTED,
                    match.state());
            assertTrue(
                    match.apply(event(match, 2, MatchEventType.RELEASED, "reset"))
                            .toCompletableFuture()
                            .join());
        }
    }

    private static void finishRound(RemoteWorldMatch match) throws Exception {
        var lifecycle = (MatchStateMachine) field(RemoteWorldMatch.class, "lifecycle").get(match);
        for (var next :
                List.of(
                        MatchState.PREPARING,
                        MatchState.READY,
                        MatchState.ROUTING,
                        MatchState.COUNTDOWN,
                        MatchState.RUNNING,
                        MatchState.SETTLING,
                        MatchState.FINISHED)) lifecycle.transitionTo(next);
    }

    private static void confirmHandoff(
            RemoteBingoRounds rounds, RemoteWorldMatch owner, RemoteWorldMatch next) {
        var event =
                MatchMessages.event(
                        owner.manifest().matchId(),
                        owner.manifest().epoch(),
                        1,
                        MatchEventType.RELEASED,
                        Map.of(
                                "worlds",
                                "handoff",
                                "nextMatchId",
                                next.manifest().matchId().toString(),
                                "nextEpoch",
                                Long.toString(next.manifest().epoch())),
                        Clock.systemUTC());
        assertTrue(owner.apply(event).toCompletableFuture().join());
        owner.confirmResourcesReleased();
        rounds.released(owner);
    }

    @Test
    void threeFormalRoundsSelectExactlyThePredecessorEvenWithEarlierHistory() throws Exception {
        var matches = new ConcurrentHashMap<UUID, RemoteWorldMatch>();
        var rounds = new RemoteBingoRounds(matches);
        var schedule = UUID.randomUUID();
        var first = match(MatchRunMode.EVENT, false, new UUID(0, 1), 101);
        var second = match(MatchRunMode.EVENT, false, new UUID(0, 2), 102);
        var third = match(MatchRunMode.EVENT, false, new UUID(0, 3), 103);
        assertNull(rounds.previous(schedule, 1));
        matches.put(first.manifest().matchId(), first);
        assertThrows(
                IllegalStateException.class,
                () -> rounds.hold(schedule, 1, first.manifest().matchId(), 101));
        finishRound(first);
        rounds.hold(schedule, 1, first.manifest().matchId(), 101);
        assertFalse(rounds.permits(null, 0));
        assertFalse(rounds.permits(UUID.randomUUID(), 2));
        assertFalse(rounds.permits(schedule, 3));
        assertTrue(rounds.permits(schedule, 2));
        var handoff = rounds.previous(schedule, 2);
        assertThrows(IllegalStateException.class, () -> rounds.previous(UUID.randomUUID(), 2));
        assertThrows(IllegalStateException.class, () -> rounds.previous(schedule, 3));
        var abandoned = match(MatchRunMode.EVENT, true, new UUID(0, 4), 104);
        set(abandoned, "previousRound", handoff);
        matches.put(abandoned.manifest().matchId(), abandoned);
        rounds.released(abandoned);
        assertTrue(rounds.current(handoff));
        matches.remove(abandoned.manifest().matchId());
        set(second, "previousRound", handoff);
        rounds.released(second);
        assertSame(handoff, rounds.previous(schedule, 2));
        matches.put(second.manifest().matchId(), second);
        assertFalse(rounds.permits(schedule, 2));
        rounds.bindSuccessor(second);
        assertTrue(matches.containsKey(first.manifest().matchId()));
        confirmHandoff(rounds, first, second);
        assertFalse(matches.containsKey(first.manifest().matchId()));
        assertFalse(rounds.current(handoff));
        matches.put(first.manifest().matchId(), first);
        finishRound(second);
        rounds.hold(schedule, 2, second.manifest().matchId(), 102);
        rounds.released(second);
        var next = rounds.previous(schedule, 3);
        assertEquals(
                Map.of(
                        "coreSettlement",
                        "true",
                        "previousMatchId",
                        second.manifest().matchId().toString(),
                        "previousEpoch",
                        "102"),
                next.attributes());
        set(third, "previousRound", next);
        matches.put(third.manifest().matchId(), third);
        rounds.bindSuccessor(third);
        confirmHandoff(rounds, second, third);
        assertEquals(Set.of(first, third), Set.copyOf(matches.values()));
        rounds.released(second);
        assertSame(first, matches.get(first.manifest().matchId()));
        finishRound(third);
        rounds.hold(schedule, 3, third.manifest().matchId(), 103);
        var cancelled = rounds.previous(schedule, 4);
        rounds.clear();
        assertFalse(rounds.current(cancelled));
        assertThrows(IllegalStateException.class, () -> rounds.previous(schedule, 4));
    }

    private static io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler globalScheduler(
            java.util.function.Consumer<Runnable> submit) {
        return proxy(
                io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler.class,
                (p, m, args) -> {
                    assertEquals("execute", m.getName());
                    submit.accept((Runnable) args[1]);
                    return null;
                });
    }

    private java.util.function.Consumer<Runnable> submit = Runnable::run;

    private RemoteWorldMatch daily(
            List<UUID> players,
            List<MatchCommand> published,
            Queue<CompletableFuture<?>> responses,
            List<UUID> routed)
            throws Exception {
        var old = match(MatchRunMode.DAILY, false).manifest();
        var manifest =
                new MatchManifest(
                        old.protocolVersion(),
                        old.matchId(),
                        old.epoch(),
                        old.createdAtEpochMilli(),
                        old.workerId(),
                        old.runMode(),
                        old.durationSeconds(),
                        old.cardSeed(),
                        old.configHash(),
                        old.scoring(),
                        old.runtimeRules(),
                        old.deck(),
                        List.of(new TeamSnapshot(1, "red", "red", "red", players)),
                        players.stream()
                                .map(
                                        id ->
                                                new PlayerSnapshot(
                                                        id, "player", ParticipantRole.PLAYER, 1))
                                .toList());
        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        var scheduler = globalScheduler(submit);
        set(
                plugin,
                "server",
                proxy(
                        org.bukkit.Server.class,
                        (p, m, args) ->
                                m.getName().equals("getGlobalRegionScheduler") ? scheduler : null));
        var arena = allocate(RemoteBingoSlot.class);
        set(arena, "plugin", plugin);
        set(arena, "gameStageEnum", ink.ziip.championshipscore.spi.game.GameStageEnum.LOADING);
        set(
                arena,
                "teams",
                List.of(
                        new ink.ziip.championshipscore.api.team.ChampionshipTeam(
                                1, "red", "red", "#ff0000", Set.copyOf(players), null) {}));
        var match =
                new RemoteWorldMatch(
                        plugin,
                        manifest,
                        arena,
                        proxy(
                                ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher
                                        .class,
                                (p, method, args) -> {
                                    published.add((MatchCommand) args[0]);
                                    return responses.isEmpty()
                                            ? CompletableFuture.completedFuture(null)
                                            : responses.remove();
                                }),
                        route -> {
                            routed.add(route.playerId());
                            return CompletableFuture.completedFuture(
                                    new ink.ziip.championshipscore.protocol.transport.RouteReceipt(
                                            route.playerId(), route.serverName(), true, ""));
                        },
                        "worker",
                        null,
                        (e, m) -> CompletableFuture.completedFuture(null));
        match.markPreparing();
        return match;
    }

    private MatchEvent dailyEvent(RemoteWorldMatch match, long seq, MatchEventType type, UUID id) {
        return MatchMessages.event(
                match.manifest().matchId(),
                1,
                seq,
                type,
                type == MatchEventType.READY
                        ? Map.of("configHash", match.manifest().configHash())
                        : Map.of("role", "PLAYER", "playerId", id.toString()),
                Clock.systemUTC());
    }

    @Test
    void failedRequiredRouteCanStillArriveAndAlreadySentPlayersAreNotRoutedTwice()
            throws Exception {
        UUID first = UUID.randomUUID(), late = UUID.randomUUID();
        var published = new ArrayList<MatchCommand>();
        var routed = new ArrayList<UUID>();
        var match = daily(List.of(first, late), published, new ArrayDeque<>(), routed);
        set(
                match,
                "router",
                (ink.ziip.championshipscore.protocol.transport.PlayerRoutingGateway)
                        route -> {
                            routed.add(route.playerId());
                            if (route.playerId().equals(late))
                                return CompletableFuture.failedFuture(
                                        new IllegalStateException("offline"));
                            return CompletableFuture.completedFuture(
                                    new ink.ziip.championshipscore.protocol.transport.RouteReceipt(
                                            first, route.serverName(), true, "ok"));
                        });
        var ready = dailyEvent(match, 1, MatchEventType.READY, first);
        assertTrue(match.apply(ready).toCompletableFuture().join());
        assertEquals(MatchState.ROUTING, match.state());
        assertEquals(
                "arrival-timeout", match.routingFailure(System.currentTimeMillis() + 2000L, 1000L));
        assertTrue(
                match.apply(dailyEvent(match, 2, MatchEventType.PLAYER_ARRIVED, first))
                        .toCompletableFuture()
                        .join());
        assertTrue(match.apply(ready).toCompletableFuture().join());
        assertEquals(List.of(first, late), routed);
        assertEquals(List.of(late), match.pendingArrivalPlayers());
        assertTrue(published.isEmpty());
        assertTrue(
                match.apply(dailyEvent(match, 3, MatchEventType.PLAYER_ARRIVED, late))
                        .toCompletableFuture()
                        .join());
        assertEquals(MatchState.COUNTDOWN, match.state());
        assertEquals(
                List.of(MatchCommandType.START_COMMIT),
                published.stream().map(MatchCommand::type).toList());
    }

    @Test
    void aStalledProxyReceiptDoesNotBlockArrivalsOrTheOrderedStream() throws Exception {
        var player = UUID.randomUUID();
        var published = new ArrayList<MatchCommand>();
        var match = daily(List.of(player), published, new ArrayDeque<>(), new ArrayList<>());
        var stalled =
                new CompletableFuture<ink.ziip.championshipscore.protocol.transport.RouteReceipt>();
        set(
                match,
                "router",
                (ink.ziip.championshipscore.protocol.transport.PlayerRoutingGateway)
                        route -> stalled);
        assertTrue(
                match.apply(dailyEvent(match, 1, MatchEventType.READY, player))
                        .toCompletableFuture()
                        .get(1, TimeUnit.SECONDS));
        assertEquals(List.of(player), match.pendingArrivalPlayers());
        assertTrue(
                match.apply(dailyEvent(match, 2, MatchEventType.PLAYER_ARRIVED, player))
                        .toCompletableFuture()
                        .join());
        assertEquals(MatchState.COUNTDOWN, match.state());
        stalled.completeExceptionally(new IllegalStateException("late reply"));
        assertEquals(1, published.size());
        assertEquals(MatchState.COUNTDOWN, match.state());
    }

    @Test
    void redisReceiptsWaitForTheServerThreadBeforeTouchingTheLiveInstance() throws Exception {
        var player = UUID.randomUUID();
        var queue = new ArrayDeque<Runnable>();
        submit = queue::addLast;
        var match =
                daily(List.of(player), new ArrayList<>(), new ArrayDeque<>(), new ArrayList<>());
        var ready =
                match.apply(dailyEvent(match, 1, MatchEventType.READY, player))
                        .toCompletableFuture();
        queue.removeFirst().run();
        assertTrue(ready.join());
        var admission =
                match.apply(dailyEvent(match, 2, MatchEventType.PLAYER_ARRIVED, player))
                        .toCompletableFuture();
        queue.removeFirst().run();
        assertFalse(admission.isDone());
        assertEquals(MatchState.ROUTING, match.state());
        assertEquals(
                ink.ziip.championshipscore.spi.game.GameStageEnum.PREPARATION,
                match.instance().getGameStageEnum());
        queue.removeFirst().run();
        assertTrue(admission.join());
        assertEquals(MatchState.COUNTDOWN, match.state());
        assertTrue(queue.isEmpty());
    }

    @Test
    void dailyPartyRemovalBlocksCommitUntilPublishedAndIgnoresLateArrivals() throws Exception {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var c = UUID.randomUUID();
        var published = new ArrayList<MatchCommand>();
        var pending = new CompletableFuture<Void>();
        var match =
                daily(
                        List.of(a, b, c),
                        published,
                        new ArrayDeque<>(List.of(pending)),
                        new ArrayList<>());
        assertTrue(
                match.apply(dailyEvent(match, 1, MatchEventType.READY, a))
                        .toCompletableFuture()
                        .join());
        assertTrue(
                match.apply(dailyEvent(match, 2, MatchEventType.PLAYER_ARRIVED, a))
                        .toCompletableFuture()
                        .join());
        assertTrue(
                match.apply(dailyEvent(match, 3, MatchEventType.PLAYER_LEFT, a))
                        .toCompletableFuture()
                        .join());
        assertEquals(ParticipantRole.PLAYER, match.roleOf(a));
        var removing = match.removeParticipants(Set.of(a, c));
        var duplicate = match.removeParticipants(Set.of(a, c));
        assertNull(match.roleOf(a));
        assertEquals(List.of(b), match.pendingArrivalPlayers());
        assertFalse(
                match.apply(dailyEvent(match, 4, MatchEventType.PLAYER_ARRIVED, UUID.randomUUID()))
                        .toCompletableFuture()
                        .join());
        assertTrue(
                match.apply(dailyEvent(match, 4, MatchEventType.PLAYER_ARRIVED, a))
                        .toCompletableFuture()
                        .join());
        var arrived = match.apply(dailyEvent(match, 5, MatchEventType.PLAYER_ARRIVED, b));
        assertEquals(1, published.size());
        assertEquals(
                Set.of(a.toString(), c.toString()),
                Set.of(published.getFirst().attributes().get("players").split(",")));
        assertEquals(MatchState.ROUTING, match.state());
        pending.complete(null);
        assertTrue(removing.toCompletableFuture().join());
        assertTrue(duplicate.toCompletableFuture().join());
        assertTrue(arrived.toCompletableFuture().join());
        assertEquals(
                List.of(MatchCommandType.REMOVE_PARTICIPANTS, MatchCommandType.START_COMMIT),
                published.stream().map(MatchCommand::type).toList());
        assertEquals(MatchState.COUNTDOWN, match.state());
        assertEquals(3, match.manifest().participants().size());
    }

    @Test
    void lastWithdrawalBeforeReadyCannotOvertakePreparationOrStartAnEmptyGame() throws Exception {
        var a = UUID.randomUUID();
        var published = new ArrayList<MatchCommand>();
        var routed = new ArrayList<UUID>();
        var match =
                daily(
                        List.of(a),
                        published,
                        new ArrayDeque<>(
                                List.of(
                                        CompletableFuture.failedFuture(
                                                new IllegalStateException("offline")))),
                        routed);
        assertTrue(match.removeParticipants(Set.of(a)).toCompletableFuture().join());
        assertTrue(published.isEmpty());
        var ready = dailyEvent(match, 1, MatchEventType.READY, a);
        assertThrows(
                CompletionException.class, () -> match.apply(ready).toCompletableFuture().join());
        assertTrue(match.apply(ready).toCompletableFuture().join());
        assertEquals(2, published.size());
        assertSame(published.getFirst(), published.getLast());
        assertEquals(MatchCommandType.REMOVE_PARTICIPANTS, published.getFirst().type());
        assertTrue(routed.isEmpty());
        assertEquals(MatchState.ROUTING, match.state());
    }

    private MatchEvent event(RemoteWorldMatch match, long seq, MatchEventType type, String worlds) {
        return MatchMessages.event(
                match.manifest().matchId(),
                1,
                seq,
                type,
                Map.of("worlds", worlds),
                Clock.systemUTC());
    }

    @Test
    void unclaimedReleaseRequiresDisabledAdmissionBeforeAnyWorkerReadyEvenAfterLocalAbort()
            throws Exception {
        for (boolean locallyAborted : List.of(false, true)) {
            var match = match(MatchRunMode.TEST_EVENT, locallyAborted);
            assertFalse(
                    match.apply(event(match, 1, MatchEventType.RELEASED, "unclaimed"))
                            .toCompletableFuture()
                            .join());
            var failed =
                    MatchMessages.event(
                            match.manifest().matchId(),
                            1,
                            1,
                            MatchEventType.PREPARE_FAILED,
                            Map.of("reason", "test-disabled"),
                            Clock.systemUTC());
            assertTrue(match.apply(failed).toCompletableFuture().join());
            assertTrue(
                    match.apply(event(match, 2, MatchEventType.RELEASED, "unclaimed"))
                            .toCompletableFuture()
                            .join());
            match.confirmResourcesReleased();
            assertTrue(match.resourcesReleased());
        }
        var acquired = match(MatchRunMode.TEST, false);
        // Even a READY rejected before routing is evidence that the backend may own resources.
        assertFalse(
                acquired.apply(
                                MatchMessages.event(
                                        acquired.manifest().matchId(),
                                        1,
                                        1,
                                        MatchEventType.READY,
                                        Map.of(),
                                        Clock.systemUTC()))
                        .toCompletableFuture()
                        .join());
        assertTrue(
                acquired.apply(
                                MatchMessages.event(
                                        acquired.manifest().matchId(),
                                        1,
                                        1,
                                        MatchEventType.PREPARE_FAILED,
                                        Map.of("reason", "test-disabled"),
                                        Clock.systemUTC()))
                        .toCompletableFuture()
                        .join());
        assertFalse(
                acquired.apply(event(acquired, 2, MatchEventType.RELEASED, "unclaimed"))
                        .toCompletableFuture()
                        .join());
        assertThrows(IllegalStateException.class, acquired::confirmResourcesReleased);
    }

    @Test
    void abortAndInFlightEventsAreNotReleaseAndSequenceGapsStillReject() throws Exception {
        var match = match(MatchRunMode.TEST_EVENT, true);
        assertFalse(
                match.apply(event(match, 2, MatchEventType.RELEASED, "reused"))
                        .toCompletableFuture()
                        .join());
        assertTrue(
                match.apply(event(match, 1, MatchEventType.PLAYER_LEFT, "ignored"))
                        .toCompletableFuture()
                        .join());
        assertFalse(match.resourcesReleasedFuture().isDone());
        assertTrue(
                match.apply(event(match, 2, MatchEventType.RELEASED, "reused"))
                        .toCompletableFuture()
                        .join());
        assertFalse(match.resourcesReleasedFuture().isDone());
        match.confirmResourcesReleased();
        assertTrue(match.resourcesReleased());
        assertTrue(
                match.apply(event(match, 2, MatchEventType.RELEASED, "reused"))
                        .toCompletableFuture()
                        .join());
    }

    @Test
    void everyModeRequiresTerminalStateAndValidReleaseProof() throws Exception {
        for (var mode : MatchRunMode.values()) {
            var match = match(mode, false);
            assertFalse(
                    match.apply(event(match, 1, MatchEventType.RELEASED, "reused"))
                            .toCompletableFuture()
                            .join());
            assertThrows(IllegalStateException.class, match::confirmResourcesReleased);
            var terminal = match(mode, true);
            assertFalse(
                    terminal.apply(event(terminal, 1, MatchEventType.RELEASED, "queued"))
                            .toCompletableFuture()
                            .join());
            assertTrue(
                    terminal.apply(event(terminal, 1, MatchEventType.RELEASED, "reset"))
                            .toCompletableFuture()
                            .join());
        }
    }

    @Test
    void aTransferShortfallNamesItsReasonAndReleasesResourcesOnce() throws Exception {
        var f = new FormalMatchFixture(MatchRunMode.EVENT, 8);
        f.ready();
        f.players.subList(0, 4).forEach(f::arrive);
        assertNull(f.match.routingFailure(f.now, 1));
        f.tick(45_000);
        assertEquals("formal-arrival-shortfall", f.match.routingFailure(f.now, Long.MAX_VALUE));
        assertEquals(f.players.subList(4, 8), f.match.pendingArrivalPlayers());
        assertTrue(f.ticks.isEmpty());
        assertTrue(f.commands.isEmpty());
        assertFalse(f.match.claimReconnect(f.players.getLast()));

        f.match.abortLocally();
        assertNull(f.match.routingFailure(f.now, 1));
        var released = new java.util.concurrent.atomic.AtomicInteger();
        f.match.resourcesReleasedFuture().thenRun(released::incrementAndGet);
        assertTrue(f.apply(MatchEventType.RELEASED, Map.of("worlds", "reset")));
        f.match.confirmResourcesReleased();
        f.match.confirmResourcesReleased();
        assertEquals(1, released.get());
        assertTrue(f.commands.isEmpty());
    }

    @Test
    void anAbortDuringTheTransferStopsTheGate() throws Exception {
        var f = new FormalMatchFixture(MatchRunMode.EVENT, 16);
        f.ready();
        assertEquals(8, f.routed.size());
        f.match.abortLocally();
        f.tick(35_000);
        assertTrue(f.ticks.isEmpty());
        assertEquals(8, f.routed.size());
        assertTrue(f.commands.isEmpty());
    }

    @Test
    void releaseAcknowledgementCompletesTestOwnershipBeforeLocalCleanup() throws Exception {
        var match = match(MatchRunMode.TEST, true);
        var event = event(match, 1, MatchEventType.RELEASED, "reset");
        assertTrue(match.apply(event).toCompletableFuture().join());
        var ids = ConcurrentHashMap.<UUID>newKeySet();
        ids.add(event.matchId());
        match.resourcesReleasedFuture().thenRun(ids::clear);
        match.confirmResourcesReleased();
        assertTrue(ids.isEmpty());
        assertTrue(match.resourcesReleased());
    }

    @Test
    void shutdownDrainsQueuedAndSubsequentDeliveriesWithoutSchedulingBukkit() throws Exception {
        var queue = new ArrayDeque<Runnable>();
        submit = queue::addLast;
        var match = match(MatchRunMode.TEST_EVENT, false);
        var first = event(match, 1, MatchEventType.HEARTBEAT, "ignored");
        var queued = match.apply(first).toCompletableFuture();
        assertFalse(queued.isDone());
        assertEquals(1, queue.size());
        assertFalse(
                match.apply(event(match, 1, MatchEventType.RELEASED, "reset"))
                        .toCompletableFuture()
                        .join());
        match.abortLocally();
        assertTrue(queued.isDone());
        assertTrue(queued.join());
        assertFalse(
                match.apply(event(match, 3, MatchEventType.RELEASED, "reset"))
                        .toCompletableFuture()
                        .join());
        assertTrue(
                match.apply(event(match, 2, MatchEventType.ABORTED, "ignored"))
                        .toCompletableFuture()
                        .join());
        assertThrows(IllegalStateException.class, match::confirmResourcesReleased);
        assertTrue(
                match.apply(event(match, 3, MatchEventType.RELEASED, "reset"))
                        .toCompletableFuture()
                        .join());
        assertFalse(match.resourcesReleased());
        match.confirmResourcesReleased();
        assertTrue(match.resourcesReleased());
        queue.removeFirst().run();
        assertTrue(queue.isEmpty());
        assertEquals(MatchState.ABORTED, match.state());
    }

    @Test
    void shutdownAfterCommitReceiptUnblocksTheDeliveryEvenIfGlobalTaskWasCancelled()
            throws Exception {
        var queue = new ArrayDeque<Runnable>();
        submit = queue::addLast;
        var id = UUID.randomUUID();
        var commands = new ArrayList<MatchCommand>();
        var match = daily(List.of(id), commands, new ArrayDeque<>(), new ArrayList<>());
        var ready =
                match.apply(dailyEvent(match, 1, MatchEventType.READY, id)).toCompletableFuture();
        queue.removeFirst().run();
        assertTrue(ready.join());
        var admission =
                match.apply(dailyEvent(match, 2, MatchEventType.PLAYER_ARRIVED, id))
                        .toCompletableFuture();
        queue.removeFirst().run();
        assertEquals(MatchCommandType.START_COMMIT, commands.getFirst().type());
        assertFalse(admission.isDone());
        match.abortLocally();
        assertTrue(admission.isDone());
        assertTrue(admission.join());
        queue.removeFirst().run();
        assertTrue(queue.isEmpty());
        assertEquals(MatchState.ABORTED, match.state());
        assertEquals(
                ink.ziip.championshipscore.spi.game.GameStageEnum.PREPARATION,
                match.instance().getGameStageEnum());
    }

    @Test
    void shutdownKeepsRejectionEvidenceEvenIfTheDeliveryWasStillQueued() throws Exception {
        var queue = new ArrayDeque<Runnable>();
        submit = queue::addLast;
        var match = match(MatchRunMode.TEST, false);
        var failed =
                MatchMessages.event(
                        match.manifest().matchId(),
                        1,
                        1,
                        MatchEventType.PREPARE_FAILED,
                        Map.of("reason", "test-disabled"),
                        Clock.systemUTC());
        var result = match.apply(failed).toCompletableFuture();
        match.abortLocally();
        assertTrue(result.isDone());
        assertTrue(result.join());
        assertTrue(
                match.apply(event(match, 2, MatchEventType.RELEASED, "unclaimed"))
                        .toCompletableFuture()
                        .join());
        match.confirmResourcesReleased();
        assertTrue(match.resourcesReleased());
        assertEquals(1, queue.size());
    }

    @Test
    void finalSettlementAndScheduleCloseShareOneAbortUntilPublicationFails() throws Exception {
        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        set(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
        var manager = new RemoteWorldManager(plugin);
        var match = match(MatchRunMode.EVENT, false);
        finishRound(match);
        var instance = allocate(RemoteBingoSlot.class);
        set(instance, "matchId", match.manifest().matchId());
        set(match, "instance", instance);
        var sent = new ArrayList<MatchCommand>();
        var receipts = new ArrayList<CompletableFuture<Void>>();
        set(
                match,
                "commands",
                proxy(
                        ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher.class,
                        (p, method, args) -> {
                            sent.add((MatchCommand) args[0]);
                            var result = new CompletableFuture<Void>();
                            receipts.add(result);
                            return result;
                        }));
        @SuppressWarnings("unchecked")
        var matches =
                (Map<UUID, RemoteWorldMatch>)
                        field(RemoteWorldManager.class, "matches").get(manager);
        matches.put(instance.matchId(), match);
        var wrong = allocate(RemoteBingoSlot.class);
        set(wrong, "matchId", instance.matchId());
        manager.releaseEventMatch(wrong);
        assertTrue(sent.isEmpty());
        manager.releaseEventMatch(instance);
        manager.releaseFinishedEventMatches();
        assertEquals(1, sent.size());
        assertEquals(MatchCommandType.ABORT, sent.getFirst().type());
        receipts.getFirst().completeExceptionally(new IllegalStateException("offline"));
        assertSame(match, matches.get(instance.matchId()));
        manager.releaseFinishedEventMatches();
        assertEquals(2, sent.size());
        receipts.getLast().complete(null);
        assertSame(match, matches.get(instance.matchId()));
        assertTrue(match.releaseDue(System.currentTimeMillis() + 30_000));
        manager.releaseEventMatch(instance);
        assertEquals(3, sent.size());
        assertEquals(sent.get(1).messageId(), sent.get(2).messageId());
    }

    @Test
    void pluginShutdownTransfersAStoppedTestClaimWithoutInventingARelease() throws Exception {
        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        var games = allocate(ink.ziip.championshipscore.core.game.manager.GameManager.class);
        set(plugin, "gameManager", games);
        set(
                games,
                "worldExecutionRouter",
                new WorldExecutionRouter(
                        new LocalWorldExecutionGateway(ignored -> true, ignored -> false)));
        var manager = new RemoteWorldManager(plugin);
        var match = match(MatchRunMode.TEST, true);
        var sent = new Publisher();
        set(match, "commands", sent);
        @SuppressWarnings("unchecked")
        var matches =
                (Map<UUID, RemoteWorldMatch>)
                        field(RemoteWorldManager.class, "matches").get(manager);
        matches.put(match.manifest().matchId(), match);
        var wait = manager.awaitTestResources().toCompletableFuture();
        assertFalse(wait.isDone());
        manager.unload();
        manager.unload();
        assertTrue(matches.isEmpty());
        assertFalse(match.resourcesReleased());
        assertFalse(wait.isDone());
        assertEquals(1, sent.commands.size());
        assertEquals(MatchCommandType.ABORT, sent.commands.getFirst().type());
        sent.prepare.complete(null);
        assertFalse(match.resourcesReleased());
    }

    @Test
    void gameConfigurationReloadDoesNotSwitchTheRunningBackend() {
        ink.ziip.championshipscore.core.config.CCConfig.BINGO_EXECUTION_MODE = "REMOTE";
        var games = new ink.ziip.championshipscore.games.bingo.BingoManager(null);
        ink.ziip.championshipscore.core.config.CCConfig.BINGO_EXECUTION_MODE = "LOCAL";
        assertTrue(games.remoteExecutionConfigured());
        assertFalse(
                new ink.ziip.championshipscore.games.bingo.BingoManager(null)
                        .remoteExecutionConfigured());
    }
}
