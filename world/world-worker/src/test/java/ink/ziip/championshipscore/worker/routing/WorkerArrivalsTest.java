package ink.ziip.championshipscore.worker.routing;

import static ink.ziip.championshipscore.worker.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.proxy.PluginMessagePlayerRouter;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.transport.DeliveryReceipt;
import ink.ziip.championshipscore.worker.preparation.WorkerPreparation;
import ink.ziip.championshipscore.worker.session.WorkerEvents;
import ink.ziip.championshipscore.worker.session.WorkerMatchClock;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.session.WorkerRoster;
import ink.ziip.championshipscore.worker.storage.DurableEventOutbox;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

class WorkerArrivalsTest {
    private final UUID id = UUID.randomUUID();
    private final PlayerSnapshot role = new PlayerSnapshot(id, "Player", ParticipantRole.PLAYER, 1);
    private final Map<UUID, PlayerSnapshot> roster = new HashMap<>(Map.of(id, role));
    private final AtomicReference<Player> connected = new AtomicReference<>();
    private final GlobalRegionScheduler global =
            proxy(
                    GlobalRegionScheduler.class,
                    (p, m, a) -> {
                        if (m.getName().equals("execute")) ((Runnable) a[1]).run();
                        return null;
                    });
    private final Server server =
            proxy(
                    Server.class,
                    (p, m, a) ->
                            switch (m.getName()) {
                                case "getPlayer" -> connected.get();
                                case "getGlobalRegionScheduler" -> global;
                                case "getMessenger" ->
                                        proxy(
                                                org.bukkit.plugin.messaging.Messenger.class,
                                                (x, y, z) -> null);
                                default -> throw new AssertionError(m.getName());
                            });
    private final Logger logger = Logger.getAnonymousLogger();
    private final Plugin plugin =
            proxy(
                    Plugin.class,
                    (p, m, a) ->
                            switch (m.getName()) {
                                case "getServer" -> server;
                                case "getLogger" -> logger;
                                case "isEnabled" -> true;
                                default -> throw new AssertionError(m.getName());
                            });
    private final Set<UUID> revoked = new HashSet<>();
    private final WorkerReturnRouter router =
            new WorkerReturnRouter(
                    plugin,
                    new PluginMessagePlayerRouter(plugin, "BungeeCord"),
                    "core",
                    () -> CompletableFuture.completedFuture(true),
                    revoked::contains);
    private boolean active = true;
    private int returns;
    private int kicks;
    private final MatchStateMachine state = new MatchStateMachine();
    private final WorkerArrivals arrivals;
    private final WorkerMatchSession session;

    WorkerArrivalsTest() throws Exception {
        logger.setUseParentHandlers(false);
        session = allocate(WorkerMatchSession.class);
        set(session, "plugin", plugin);
        set(session, "participants", new WorkerRoster(roster));
        set(session, "lifecycle", state);
        set(
                session,
                "manifest",
                ink.ziip.championshipscore.worker.support.WorkerPresentationFixture.manifest(
                        3, BingoRemix.NONE, Map.of()));
        state.transitionTo(MatchState.PREPARING);
        state.transitionTo(MatchState.READY);
        state.transitionTo(MatchState.ROUTING);
        arrivals =
                new WorkerArrivals(
                        session, plugin, new PlatformScheduler(plugin), null, () -> active);
        set(session, "arrivals", arrivals);
        var clock = new WorkerMatchClock(session, null, session.manifest(), System::nanoTime);
        clock.close();
        set(session, "clock", clock);
        var preparation = new WorkerPreparation(null, 0, 0, 0);
        preparation.close();
        set(session.runtime(), "preparation", preparation);
    }

    @SuppressWarnings("unchecked")
    private Set<UUID> arrived() throws Exception {
        return (Set<UUID>) field(WorkerArrivals.class, "arrived").get(arrivals);
    }

    @Test
    void dailyCommitUsesOnlyRemainingLiveSeatsAndNeverChangesScoringTeams() throws Exception {
        var frozen = session.manifest().participants();
        roster.clear();
        frozen.forEach(player -> roster.put(player.uuid(), player));
        var leaving = frozen.get(0);
        var joining = frozen.get(1);
        arrived().add(leaving.uuid());
        assertFalse(session.round().startCommit().toCompletableFuture().join());
        var party = Set.of(leaving.uuid(), frozen.get(2).uuid());
        assertEquals(Set.of(leaving), session.removeRoles(party, ParticipantRole.PLAYER));
        arrivals.forget(leaving.uuid());
        assertTrue(session.removeRoles(party, ParticipantRole.PLAYER).isEmpty());
        assertFalse(session.round().startCommit().toCompletableFuture().join());
        arrived().add(joining.uuid());
        assertTrue(session.round().startCommit().toCompletableFuture().join());
        assertTrue(session.round().startCommit().toCompletableFuture().join());
        assertEquals(MatchState.COUNTDOWN, state.state());
        assertEquals(3, session.manifest().participants().size());
        assertTrue(session.manifest().teams().getFirst().members().contains(leaving.uuid()));
    }

    @Test
    void retainedDailySeatMustArriveAndEmptyRosterCannotStart() throws Exception {
        var retained = new PlayerSnapshot(id, "Player", ParticipantRole.PLAYER, 1, false);
        roster.put(id, retained);
        connected.set(proxy(Player.class, (p, m, a) -> id));
        assertEquals(id.toString(), arrivals.retainOnlinePlayers());
        assertFalse(arrivals.ready());
        arrived().add(id);
        assertTrue(arrivals.ready());
        session.removeRoles(Set.of(id), ParticipantRole.PLAYER);
        assertFalse(session.round().startCommit().toCompletableFuture().join());
        assertEquals(MatchState.ROUTING, state.state());
    }

    private Player connect(EntityScheduler entity) {
        var player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> id;
                                    case "getScheduler" -> entity;
                                    case "isOnline" -> true;
                                    case "kick" -> {
                                        kicks++;
                                        yield null;
                                    }
                                    case "sendPluginMessage" -> {
                                        returns++;
                                        yield null;
                                    }
                                    default -> throw new AssertionError(m.getName());
                                });
        connected.set(player);
        return player;
    }

    private Player connect() {
        return connect(
                proxy(
                        EntityScheduler.class,
                        (p, m, a) -> {
                            ((Runnable) a[1]).run();
                            return true;
                        }));
    }

    private void useTestMode() throws Exception {
        var manifest = session.manifest();
        set(
                session,
                "manifest",
                new MatchManifest(
                        manifest.protocolVersion(),
                        manifest.matchId(),
                        manifest.epoch(),
                        manifest.createdAtEpochMilli(),
                        manifest.workerId(),
                        MatchRunMode.TEST,
                        manifest.durationSeconds(),
                        manifest.cardSeed(),
                        manifest.configHash(),
                        manifest.scoring(),
                        manifest.runtimeRules(),
                        manifest.deck(),
                        manifest.teams(),
                        manifest.participants()));
    }

    @Test
    void rejectedAndRetiredEntityWorkDoesNotAdmitAndReturnsTheRetainedPlayer() {
        for (boolean retire : List.of(true, false)) {
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            var player =
                    connect(
                            proxy(
                                    EntityScheduler.class,
                                    (p, m, a) -> {
                                        if (calls.incrementAndGet() == 1) {
                                            if (retire) ((Runnable) a[2]).run();
                                            return retire;
                                        }
                                        ((Runnable) a[1]).run();
                                        return true;
                                    }));
            int before = returns;
            arrivals.admitRetained(router);
            arrivals.admit(player, role, router);
            router.retryPending();
            assertEquals(before + 1, returns);
            assertEquals(2, calls.get());
            assertFalse(arrivals.ready());
        }
    }

    @Test
    void waitingModeRunsOnlyAfterPlacementOnTheCurrentEntityAndPhase() {
        var recovery =
                new WorkerPlayerRecovery(
                        session,
                        plugin,
                        new PlatformScheduler(plugin),
                        session.manifest(),
                        null,
                        null);
        for (var outcome : java.util.List.of("success", "cancelled", "new-phase", "reconnected")) {
            var tasks = new java.util.ArrayDeque<Runnable>();
            var player =
                    connect(
                            proxy(
                                    EntityScheduler.class,
                                    (p, m, a) -> {
                                        tasks.add((Runnable) a[1]);
                                        return true;
                                    }));
            var moved = new CompletableFuture<Boolean>();
            var applied = new java.util.concurrent.atomic.AtomicBoolean();
            var complete =
                    recovery.afterPlacement(
                            player,
                            role,
                            moved,
                            () -> !outcome.equals("new-phase"),
                            () -> applied.set(true));
            assertTrue(tasks.isEmpty());
            moved.complete(!outcome.equals("cancelled"));
            assertFalse(applied.get());
            if (outcome.equals("reconnected")) connect();
            if (!outcome.equals("cancelled")) tasks.remove().run();
            assertEquals(outcome.equals("success"), applied.get());
            assertEquals(
                    outcome.equals("success") || outcome.equals("new-phase"),
                    complete.toCompletableFuture().join());
        }
    }

    @Test
    void reconnectWaitsForSuccessfulPlacementBeforePublishing() {
        var placement = arrivals.begin(connect(), role, router);
        assertFalse(placement.isDone());
        assertFalse(arrivals.ready());
        placement.complete(false);
        router.retryPending();
        assertEquals(1, returns);
        assertFalse(arrivals.ready());
    }

    @Test
    void staleTeleportCannotPublishForANewConnectionRoleOrFinishedMatch() {
        var first = arrivals.begin(connect(), role, router);
        var second = arrivals.begin(connect(), role, router);
        assertFalse(first.complete(true));
        roster.put(id, new PlayerSnapshot(id, "Player", ParticipantRole.PLAYER, 1));
        second.complete(true);
        var third = arrivals.begin(connect(), roster.get(id), router);
        state.transitionTo(MatchState.ABORTED);
        third.complete(true);
        assertFalse(arrivals.ready());
        assertEquals(0, returns);
    }

    @Test
    void timeoutOwnsTheOutcomeEvenIfTheSameConnectionTeleportsLater() throws Exception {
        useTestMode();
        var player = connect();
        var placement = arrivals.begin(player, role, router);
        assertTrue(placement.completeExceptionally(new TimeoutException()));
        router.retryPending();
        assertEquals(1, returns);
        assertFalse(placement.complete(true));
        arrivals.admitRetained(router);
        assertFalse(arrivals.ready());
        assertEquals(1, returns);
    }

    @Test
    void newConnectionCannotBeReturnedByPreviousTimeoutOrQuit() {
        var original = connect();
        var previous = arrivals.begin(original, role, router);
        var player = connect();
        var current = arrivals.begin(player, role, router);
        arrivals.disconnected(original);
        previous.completeExceptionally(new TimeoutException());
        assertFalse(current.isDone());
        assertNull(arrivals.begin(player, role, router));
        active = false;
        current.completeExceptionally(new TimeoutException());
        assertEquals(0, returns);
    }

    @Test
    void delayedPublicationCannotReturnAnAdmittedConnection(@TempDir Path directory)
            throws Exception {
        useTestMode();
        var sent = new CompletableFuture<MatchEvent>();
        var receipt = new CompletableFuture<DeliveryReceipt>();
        try (var outbox =
                new DurableEventOutbox(
                        event -> {
                            sent.complete(event);
                            return receipt;
                        },
                        directory)) {
            outbox.initialize();
            set(session, "events", new WorkerEvents(session.manifest(), outbox));
            var player = connect();
            var placement = arrivals.begin(player, role, router);
            arrivals.admitRetained(router);
            assertTrue(placement.complete(true));
            assertTrue(arrivals.ready());
            var event = sent.get(3, TimeUnit.SECONDS);
            assertEquals(MatchEventType.PLAYER_ARRIVED, event.type());
            assertFalse(placement.completeExceptionally(new TimeoutException()));
            assertNull(arrivals.begin(player, role, router));
            assertEquals(0, returns);
            receipt.complete(new DeliveryReceipt(event.messageId(), "events", "1-0", 1));
            outbox.closeGracefully(java.time.Duration.ofSeconds(2));
        }
    }

    @Test
    void aRevocationSupersedesAnInflightProbeAndQueuedProxyWrite() {
        var probe = new CompletableFuture<Boolean>();
        var queue =
                new WorkerReturnRouter(
                        plugin,
                        new PluginMessagePlayerRouter(plugin, "BungeeCord"),
                        "core",
                        () -> probe,
                        revoked::contains);
        var work = new ArrayDeque<Runnable>();
        connect(proxy(EntityScheduler.class, (p, m, a) -> work.add((Runnable) a[1])));
        var left = queue.requestAndAwaitDeparture(id).toCompletableFuture();
        queue.retryPending();
        revoked.add(id);
        probe.complete(true);
        assertTrue(work.isEmpty());
        queue.retryPending();
        work.remove().run();
        assertEquals(1, kicks);
        assertFalse(left.isDone());
        revoked.clear();
        queue.retryPending();
        revoked.add(id);
        work.remove().run();
        assertEquals(0, returns);
        connected.set(null);
        queue.retryPending();
        assertTrue(left.isDone());
    }

    @Test
    void disconnectRequiresTheCurrentConnectionRequestAndRevokedSeat() {
        var work = new ArrayDeque<Runnable>();
        var later = proxy(EntityScheduler.class, (p, m, a) -> work.add((Runnable) a[1]));
        revoked.add(id);
        connect(later);
        router.requestAndAwaitDeparture(id);
        router.retryPending();
        connect(later);
        work.remove().run();
        router.retryPending();
        router.requestAndAwaitDeparture(id);
        work.remove().run();
        router.retryPending();
        revoked.clear();
        work.remove().run();
        assertEquals(0, kicks);
        router.retryPending();
        work.remove().run();
        assertEquals(1, returns);
    }

    @Test
    void rejectedDisconnectRetriesWhileThePlayerIsStillPresent() {
        revoked.add(id);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        connect(
                proxy(
                        EntityScheduler.class,
                        (p, m, a) -> {
                            if (calls.incrementAndGet() == 1) return false;
                            ((Runnable) a[1]).run();
                            return true;
                        }));
        router.requestAndAwaitDeparture(id);
        router.retryPending();
        assertEquals(0, kicks);
        router.retryPending();
        assertEquals(1, kicks);
        assertEquals(0, returns);
    }

    @Test
    void returnRequiresAFreshLobbyAndTheSameRequestEvenWhenReadyArrivesLate() {
        var probes = new ArrayList<CompletableFuture<Boolean>>();
        var queue =
                new WorkerReturnRouter(
                        plugin,
                        new PluginMessagePlayerRouter(plugin, "BungeeCord"),
                        "core",
                        () -> {
                            var probe = new CompletableFuture<Boolean>();
                            probes.add(probe);
                            return probe;
                        },
                        revoked::contains);
        var connection = connect();
        var retired = queue.request(id, () -> connected.get() == connection).toCompletableFuture();
        queue.retryPending();
        queue.retryPending();
        assertEquals(1, probes.size());
        probes.getFirst().complete(false);
        queue.retryPending();
        probes.getLast().completeExceptionally(new IllegalStateException("Redis offline"));
        assertEquals(0, returns);
        assertFalse(retired.isDone());
        queue.retryPending();
        connect();
        probes.getLast().complete(true);
        assertEquals(0, returns);
        var left = queue.requestAndAwaitDeparture(id).toCompletableFuture();
        assertTrue(retired.isDone());
        queue.retryPending();
        queue.cancel(id);
        probes.getLast().complete(true);
        assertEquals(0, returns);
        assertFalse(left.isDone());
        queue.requestAndAwaitDeparture(id);
        queue.retryPending();
        probes.getLast().complete(true);
        assertEquals(1, returns);
        assertFalse(left.isDone());
        connected.set(null);
        queue.retryPending();
        assertTrue(left.isDone());
    }

    @Test
    void placementIsConnectionScopedAndSeparateFromHistoricalArrival() throws Exception {
        var player = connect();
        var runtime =
                org.mockito.Mockito.mock(
                        ink.ziip.championshipscore.worker.runtime.WorkerGameRuntime.class);
        org.mockito.Mockito.when(runtime.closedRoster()).thenReturn(true);
        org.mockito.Mockito.when(runtime.requiredArrival(role, false)).thenReturn(true);
        set(session, "runtime", runtime);
        arrived().add(id);
        var attempt = arrivals.begin(player, role, router);
        assertFalse(arrivals.ready());
        assertFalse(arrivals.placed(player, role));
        attempt.complete(true);
        assertTrue(arrivals.placed(player, role));
        assertTrue(arrivals.ready());
        arrivals.disconnected(player);
        assertFalse(arrivals.ready());
        assertFalse(arrivals.placed(player, role));
        assertTrue(arrived().contains(id));
    }

    @Test
    void returningScatteredHunterEntersSurvivalOnlyAfterPlacement() throws Exception {
        var host =
                org.mockito.Mockito.mock(
                        WorkerMatchSession.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
        var player = org.mockito.Mockito.mock(Player.class);
        var entity = org.mockito.Mockito.mock(EntityScheduler.class);
        org.mockito.Mockito.when(player.getScheduler()).thenReturn(entity);
        var world = org.mockito.Mockito.mock(org.bukkit.World.class);
        org.mockito.Mockito.when(player.getWorld()).thenReturn(world);
        org.mockito.Mockito.when(player.getGameMode()).thenReturn(org.bukkit.GameMode.SURVIVAL);
        org.mockito.Mockito.when(host.connected(player, role)).thenReturn(true);
        org.mockito.Mockito.when(host.isPlaying(id)).thenReturn(true);
        org.mockito.Mockito.when(host.worlds().triad().contains(world)).thenReturn(true);
        var tasks = new java.util.ArrayDeque<Runnable>();
        org.mockito.Mockito.doAnswer(
                        call -> {
                            tasks.add(call.getArgument(1));
                            return true;
                        })
                .when(entity)
                .execute(
                        org.mockito.Mockito.eq(plugin),
                        org.mockito.Mockito.any(),
                        org.mockito.Mockito.any(),
                        org.mockito.Mockito.anyLong());
        var recovery =
                new WorkerPlayerRecovery(
                        host,
                        plugin,
                        new PlatformScheduler(plugin),
                        session.manifest(),
                        null,
                        null);
        var location = new org.bukkit.Location(world, 1, 60, 1);
        var moved = new CompletableFuture<Boolean>();
        var result = recovery.restoreScatter(player, role, location, moved);
        assertTrue(tasks.isEmpty());
        moved.complete(true);
        org.mockito.Mockito.verify(player, org.mockito.Mockito.never())
                .setGameMode(org.bukkit.GameMode.SURVIVAL);
        tasks.remove().run();
        org.mockito.Mockito.verify(player).setGameMode(org.bukkit.GameMode.SURVIVAL);
        assertTrue(result.toCompletableFuture().join());
    }
}
