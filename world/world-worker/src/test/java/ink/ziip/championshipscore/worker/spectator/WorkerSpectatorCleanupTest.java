package ink.ziip.championshipscore.worker.spectator;

import static ink.ziip.championshipscore.worker.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.WorldWorkerPlugin;
import ink.ziip.championshipscore.worker.presentation.WorkerSidebar;
import ink.ziip.championshipscore.worker.session.WorkerMatchRegistry;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.session.WorkerRoster;
import ink.ziip.championshipscore.worker.session.WorkerRoundHandoff;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;

import org.bukkit.GameMode;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

class WorkerSpectatorCleanupTest {
    private final Map<UUID, GameMode> modes = new HashMap<>();
    private final Map<UUID, Runnable> duringCapture = new HashMap<>();
    private final Map<UUID, Player> online = new HashMap<>();
    private final Map<UUID, PlayerSnapshot> roles = new HashMap<>();
    private final Server server = proxy(Server.class, (p, m, a) -> online.get(a[0]));
    private final Plugin plugin = proxy(Plugin.class, (p, m, a) -> server);
    private final PlatformScheduler scheduler = new PlatformScheduler(plugin);
    private final List<Runnable> tasks = new ArrayList<>();
    private final List<WorkerSpectatorCleanup.Applied> restored = new ArrayList<>();
    private final WorkerMatchSession session;
    private final WorkerSpectatorCleanup cleanup;

    WorkerSpectatorCleanupTest() throws Exception {
        session = session(roles);
        cleanup = new WorkerSpectatorCleanup(session);
    }

    private WorkerMatchSession session(Map<UUID, PlayerSnapshot> participants) throws Exception {
        var result = allocate(WorkerMatchSession.class);
        set(result, "participants", new WorkerRoster(participants));
        set(result, "plugin", plugin);
        return result;
    }

    private Player connect(UUID id, GameMode mode, String dispatch) {
        var entity =
                proxy(
                        EntityScheduler.class,
                        (p, m, a) -> {
                            if (dispatch.equals("retired")) ((Runnable) a[2]).run();
                            if (dispatch.equals("run")) tasks.add((Runnable) a[1]);
                            return !dispatch.equals("reject");
                        });
        var player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> id;
                                    case "getScheduler" -> entity;
                                    case "getInventory" ->
                                            proxy(
                                                    org.bukkit.inventory.PlayerInventory.class,
                                                    (inventory, method, args) ->
                                                            switch (method.getName()) {
                                                                case "getSize" -> 1;
                                                                case "getItem" -> null;
                                                                default ->
                                                                        throw new AssertionError(
                                                                                method.getName());
                                                            });
                                    case "getGameMode" -> modes.get(id);
                                    case "getFlySpeed" ->
                                            modes.get(id) == GameMode.SPECTATOR ? 0.3F : 0.1F;
                                    case "getWalkSpeed" -> 0.2F;
                                    case "getFallDistance" -> 0F;
                                    case "getFireTicks" -> 0;
                                    case "getActivePotionEffects" -> {
                                        var callback = duringCapture.remove(id);
                                        if (callback != null) callback.run();
                                        yield List.of();
                                    }
                                    case "isCollidable",
                                            "getAffectsSpawning",
                                            "getCanPickupItems" ->
                                            true;
                                    case "isInvulnerable",
                                            "isMarkedInvulnerable",
                                            "hasNoPhysics",
                                            "isSleepingIgnored" ->
                                            false;
                                    case "isOnline" -> true;
                                    case "getAllowFlight", "isFlying" ->
                                            modes.get(id) == GameMode.SPECTATOR;
                                    default -> throw new AssertionError(m.getName());
                                });
        modes.put(id, mode);
        online.put(id, player);
        roles.putIfAbsent(id, new PlayerSnapshot(id, "viewer", ParticipantRole.SPECTATOR, null));
        return player;
    }

    @Test
    void disabledConfigurationDoesNotEvenQueryTheServerForNativeSpectators() throws Exception {
        var disabled = allocate(WorldWorkerPlugin.class);
        set(
                disabled,
                "server",
                proxy(
                        Server.class,
                        (p, m, a) -> {
                            throw new AssertionError(m.getName());
                        }));
        disabled.onDisable();
    }

    @Test
    void onlyAppliedConnectionIsRestoredOnceEvenWithRejectedOrRetiredTasks() {
        connect(UUID.randomUUID(), GameMode.SPECTATOR, "run");
        for (String dispatch : List.of("retired", "reject", "run")) {
            var id = UUID.randomUUID();
            var player = connect(id, GameMode.ADVENTURE, dispatch);
            cleanup.apply(player, roles.get(id), () -> {});
            cleanup.apply(player, roles.get(id), () -> {});
        }
        cleanup.close(scheduler, session::current, restored::add);
        assertEquals(1, tasks.size());
        tasks.getFirst().run();
        tasks.getFirst().run();
        assertEquals(1, restored.size());
        assertEquals(GameMode.ADVENTURE, restored.getFirst().original().mode());
        assertSame(online.get(restored.getFirst().role().uuid()), restored.getFirst().player());
    }

    @Test
    void disableDuringApplicationSchedulesRestorationOnTheSameConnection() {
        var id = UUID.randomUUID();
        var player = connect(id, GameMode.ADVENTURE, "run");
        assertTrue(
                cleanup.apply(
                        player,
                        roles.get(id),
                        () -> cleanup.close(scheduler, session::current, restored::add)));
        assertTrue(restored.isEmpty());
        assertEquals(1, tasks.size());
        tasks.getFirst().run();
        assertSame(player, restored.getFirst().player());
    }

    @Test
    void reloadReconnectRoleReplacementAndClearedModesRevokeQueuedRestoration() throws Exception {
        for (var change : List.of("reload", "reconnect", "new-role", "clear", "release")) {
            var cleanup = new WorkerSpectatorCleanup(session);
            var id = UUID.randomUUID();
            var player = connect(id, GameMode.ADVENTURE, "run");
            assertTrue(cleanup.apply(player, roles.get(id), () -> {}));
            var current = new AtomicBoolean(true);
            cleanup.close(scheduler, role -> current.get() && session.current(role), restored::add);
            assertEquals(1, tasks.size());
            assertFalse(cleanup.apply(player, roles.get(id), () -> fail("stale application")));
            switch (change) {
                case "reload" -> current.set(false);
                case "reconnect" -> connect(id, GameMode.SPECTATOR, "run");
                case "new-role" ->
                        roles.put(
                                id,
                                new PlayerSnapshot(id, "viewer", ParticipantRole.SPECTATOR, null));
                case "clear" -> cleanup.claim(player, roles.get(id), false);
                case "release" -> set(session, "released", true);
            }
            tasks.forEach(Runnable::run);
            tasks.clear();
            assertTrue(restored.isEmpty(), change);
        }
    }

    @Test
    void threeRoundsCarryTheOriginalStateOnceWithoutReapplyingBetweenRounds() throws Exception {
        UUID id = UUID.randomUUID();
        var player = connect(id, GameMode.SURVIVAL, "run");
        var owner = session;
        var current = cleanup;
        for (int i = 1; i <= 3; i++) {
            assertTrue(
                    current.apply(
                            player,
                            owner.participant(id),
                            () -> modes.put(id, GameMode.SPECTATOR)));
            if (i == 3) break;
            set(owner, "released", true);
            var next =
                    session(
                            Map.of(
                                    id,
                                    new PlayerSnapshot(
                                            id,
                                            "viewer",
                                            ParticipantRole.SPECTATOR,
                                            null,
                                            false,
                                            i)));
            var following = new WorkerSpectatorCleanup(next);
            current.handoffTo(following);
            current.close(scheduler, ignored -> true, restored::add);
            assertTrue(tasks.isEmpty());
            owner = next;
            current = following;
        }
        current.close(scheduler, owner::current, restored::add);
        assertEquals(1, tasks.size());
        tasks.getFirst().run();
        assertEquals(1, restored.size());
        assertSame(owner.participant(id), restored.getFirst().role());
        var original = restored.getFirst().original();
        assertEquals(GameMode.SURVIVAL, original.mode());
        assertEquals(0.1F, original.flySpeed());
        assertFalse(original.allowFlight());
        assertFalse(original.flying());
        assertTrue(original.collidable());
    }

    @Test
    void handoffDoesNotAdoptDisconnectedRemovedOrRepurposedSeats() throws Exception {
        Map<UUID, PlayerSnapshot> retained = new HashMap<>();
        for (var reason : List.of("missing", "different-role", "reconnect", "changed", "quit")) {
            UUID id = UUID.randomUUID();
            var player = connect(id, GameMode.SURVIVAL, "run");
            assertTrue(cleanup.apply(player, roles.get(id), () -> {}));
            retained.put(id, new PlayerSnapshot(id, "viewer", ParticipantRole.SPECTATOR, null));
            switch (reason) {
                case "missing" -> retained.remove(id);
                case "different-role" ->
                        retained.put(
                                id, new PlayerSnapshot(id, "viewer", ParticipantRole.PLAYER, 2));
                case "reconnect" -> connect(id, GameMode.ADVENTURE, "run");
                case "changed" -> roles.put(id, retained.get(id));
                case "quit" -> {
                    assertSame(player, cleanup.claim(player, null, false).player());
                    assertNull(cleanup.claim(player, null, false));
                }
            }
        }
        var next = session(retained);
        var following = new WorkerSpectatorCleanup(next);
        cleanup.handoffTo(following);
        following.close(scheduler, next::current, restored::add);
        assertTrue(tasks.isEmpty());
    }

    @Test
    void disableDuringHandoffRestoresAppliedEffectsEvenBeforeAbsentViewersReturn()
            throws Exception {
        var registry = allocate(WorkerMatchRegistry.class);
        set(registry, "active", session);
        UUID retained = UUID.randomUUID();
        UUID absent = UUID.randomUUID();
        for (UUID id : List.of(retained, absent)) {
            var player = connect(id, GameMode.SURVIVAL, "run");
            assertTrue(cleanup.apply(player, roles.get(id), () -> {}));
        }
        set(session, "released", true);
        var next =
                session(
                        Map.of(
                                retained,
                                new PlayerSnapshot(
                                        retained, "viewer", ParticipantRole.SPECTATOR, null)));
        var handoff = new WorkerRoundHandoff(session, next);
        set(registry, "handoff", handoff);
        cleanup.close(scheduler, role -> registry.ownsState(session, role), restored::add);
        tasks.forEach(Runnable::run);
        assertEquals(
                Set.of(retained, absent),
                restored.stream()
                        .map(state -> state.role().uuid())
                        .collect(java.util.stream.Collectors.toSet()));
        set(registry, "active", next);
        assertFalse(registry.ownsState(session, roles.get(retained)));
    }

    @Test
    void detachOrRevocationStillRestoresUntilActualEntityCleanupButNeverAfterReplacement()
            throws Exception {
        var registry = allocate(WorkerMatchRegistry.class);
        set(registry, "active", session);
        var withdrawn = UUID.randomUUID();
        var detached = UUID.randomUUID();
        var restoredAtQuit = UUID.randomUUID();
        var newRole = UUID.randomUUID();
        var newConnection = UUID.randomUUID();
        for (var id : List.of(withdrawn, detached, restoredAtQuit, newRole, newConnection)) {
            var player = connect(id, GameMode.SURVIVAL, "run");
            assertTrue(
                    cleanup.apply(player, roles.get(id), () -> modes.put(id, GameMode.SPECTATOR)));
        }
        var old = roles.get(withdrawn);
        session.removeRoles(
                Set.of(withdrawn, restoredAtQuit, newRole, newConnection),
                ParticipantRole.SPECTATOR);
        assertNull(session.participant(withdrawn));
        assertFalse(session.current(old));
        assertFalse(cleanup.apply(online.get(withdrawn), old, () -> fail("revoked admission")));
        set(session, "released", true);
        cleanup.close(scheduler, role -> registry.ownsState(session, role), restored::add);
        assertEquals(5, tasks.size());
        var quit = cleanup.claim(online.get(restoredAtQuit), null, false);
        assertEquals(GameMode.SURVIVAL, quit.original().mode());
        roles.put(newRole, new PlayerSnapshot(newRole, "player", ParticipantRole.PLAYER, 1));
        connect(newConnection, GameMode.ADVENTURE, "run");
        tasks.forEach(Runnable::run);
        assertEquals(
                Set.of(withdrawn, detached),
                restored.stream()
                        .map(state -> state.role().uuid())
                        .collect(java.util.stream.Collectors.toSet()));
        assertNull(cleanup.claim(online.get(withdrawn), old, false));
    }

    @Test
    void reconnectDuringSnapshotCaptureCannotOverwriteTheNewConnection() {
        var id = UUID.randomUUID();
        var old = connect(id, GameMode.SURVIVAL, "run");
        var role = roles.get(id);
        duringCapture.put(
                id,
                () -> {
                    var replacement = connect(id, GameMode.ADVENTURE, "run");
                    assertTrue(
                            cleanup.apply(
                                    replacement, role, () -> modes.put(id, GameMode.SPECTATOR)));
                });
        assertFalse(cleanup.apply(old, role, () -> fail("stale connection mutated")));
        assertNull(cleanup.claim(old, role, false));
        var state = cleanup.claim(online.get(id), role, false);
        assertEquals(GameMode.ADVENTURE, state.original().mode());
    }

    @Test
    void sameConnectionRejoinExplicitlyTransfersTheOriginalAndRejectsTheOldTask() {
        var id = UUID.randomUUID();
        var player = connect(id, GameMode.SURVIVAL, "run");
        var original = roles.get(id);
        assertTrue(cleanup.apply(player, original, () -> modes.put(id, GameMode.SPECTATOR)));
        assertSame(
                original,
                session.removeRoles(Set.of(id), ParticipantRole.SPECTATOR).iterator().next());
        new WorkerRoster(roles)
                .changeSpectator(
                        id,
                        1,
                        new PlayerSnapshot(
                                id, "viewer", ParticipantRole.SPECTATOR, null, false, 0));
        var next = roles.get(id);
        assertFalse(cleanup.apply(player, next, () -> fail("rebind must be explicit")));
        cleanup.rebind(player, null, next);
        assertNull(cleanup.claim(player, original, false));
        assertTrue(cleanup.apply(player, next, () -> {}));
        var state = cleanup.claim(player, next, false);
        assertSame(next, state.role());
        assertEquals(GameMode.SURVIVAL, state.original().mode());
        assertNull(cleanup.claim(player, next, false));
    }

    @Test
    void rebindRequiresOriginalConnectionAndCannotCrossIntoAPlayerRole() {
        var id = UUID.randomUUID();
        var player = connect(id, GameMode.SURVIVAL, "run");
        var previous = roles.get(id);
        cleanup.apply(player, previous, () -> modes.put(id, GameMode.SPECTATOR));
        var changed = new PlayerSnapshot(id, "viewer", ParticipantRole.PLAYER, 1);
        roles.put(id, changed);
        cleanup.rebind(player, previous, changed);
        assertNull(cleanup.claim(player, changed, false));
        roles.remove(id);
        var next = connect(id, GameMode.ADVENTURE, "run");
        cleanup.rebind(next, null, roles.get(id));
        assertNull(cleanup.claim(next, null, false));
        cleanup.apply(next, roles.get(id), () -> modes.put(id, GameMode.SPECTATOR));
        assertNull(cleanup.claim(player, null, false));
        assertEquals(GameMode.ADVENTURE, cleanup.claim(next, null, false).original().mode());
    }

    @Test
    void ordinaryViewerCleanupNeverClearsInventoryOrResetsVitalsEvenIfAlreadyRestored()
            throws Exception {
        var id = UUID.randomUUID();
        var player = connect(id, GameMode.ADVENTURE, "run");
        var role = roles.get(id);
        var spectators = allocate(WorkerSpectators.class);
        set(spectators, "cleanup", cleanup);
        set(session, "spectators", spectators);
        set(
                session.runtime(),
                "sidebar",
                new WorkerSidebar(
                        ink.ziip.championshipscore.worker.support.WorkerPresentationFixture
                                .manifest(
                                        3,
                                        ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix
                                                .NONE,
                                        Map.of()),
                        ignored -> {}));
        // The entity has already reverted its mode. Any bulk inventory or player state operation
        // fails the proxy.
        assertTrue(cleanup.apply(player, role, () -> {}));
        var movement = new ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority();
        set(session, "movement", movement);
        movement.grantTemporaryFlightExemption(player, 200);
        session.seats().clearPlayer(player, role, true);
        assertFalse(
                movement.isExempt(
                        id,
                        ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority
                                .ExemptionKind.FLIGHT));
        assertNotNull(cleanup.claim(player, role, true));
        session.removeRoles(Set.of(id), ParticipantRole.SPECTATOR);
        session.seats().clearPlayer(player, role, false);
        assertNull(cleanup.claim(player, role, true));
        session.seats().clearPlayer(player, role, false);
    }

    @Test
    void queuedDisableCannotRestoreAReplacedSessionEvenIfRoleAndConnectionAreShared()
            throws Exception {
        var registry = allocate(WorkerMatchRegistry.class);
        set(registry, "active", session);
        var id = UUID.randomUUID();
        var player = connect(id, GameMode.SURVIVAL, "run");
        cleanup.apply(player, roles.get(id), () -> {});
        cleanup.close(scheduler, role -> registry.ownsState(session, role), restored::add);
        set(registry, "active", session(roles));
        tasks.forEach(Runnable::run);
        assertTrue(restored.isEmpty());
    }

    @Test
    void repeatedAddKeepsCurrentSeatButRemovalAndRejoinCreateANewOne() {
        var roster = new WorkerRoster(roles);
        var id = UUID.randomUUID();
        var viewer = new PlayerSnapshot(id, "person", ParticipantRole.SPECTATOR, null, false, 4);
        assertTrue(roster.changeSpectator(id, 1, viewer));
        var same = new PlayerSnapshot(id, "person", ParticipantRole.SPECTATOR, null, false, 4);
        assertFalse(roster.changeSpectator(id, 1, same));
        assertSame(viewer, roster.get(id));
        assertTrue(roster.changeSpectator(id, 2, null));
        assertTrue(roster.changeSpectator(id, 3, same));
        assertFalse(roster.changeSpectator(id, 2, null));
        assertSame(same, roster.get(id));
    }

    @Test
    void invalidOrConflictingSpectatorChangesCannotAdvanceTheRevision() {
        var id = UUID.randomUUID();
        var member = new PlayerSnapshot(id, "runner", ParticipantRole.PLAYER, 1);
        var roster = new WorkerRoster(java.util.List.of(member));
        assertThrows(IllegalArgumentException.class, () -> roster.changeSpectator(id, 2, null));
        assertEquals(0, roster.spectatorRevision(id));
        assertSame(member, roster.get(id));
        roster.remove(Set.of(id), ParticipantRole.PLAYER);
        assertThrows(IllegalArgumentException.class, () -> roster.changeSpectator(id, 3, member));
        assertTrue(
                roster.changeSpectator(
                        id, 1, new PlayerSnapshot(id, "viewer", ParticipantRole.SPECTATOR, null)));
        assertEquals(1, roster.spectatorRevision(id));
    }
}
