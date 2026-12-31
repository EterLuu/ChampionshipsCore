package ink.ziip.championshipscore.worker.runtime.minehunt;

import static ink.ziip.championshipscore.worker.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntReplayEngine;
import ink.ziip.championshipscore.platform.bukkit.minehunt.MineHuntMatch;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.worker.presentation.WorkerSidebar;
import ink.ziip.championshipscore.worker.presentation.WorkerTeamProjection;
import ink.ziip.championshipscore.worker.routing.WorkerArrivals;
import ink.ziip.championshipscore.worker.routing.WorkerDeparture;
import ink.ziip.championshipscore.worker.routing.WorkerPlayerRecovery;
import ink.ziip.championshipscore.worker.routing.WorkerRespawnFallback;
import ink.ziip.championshipscore.worker.routing.WorkerTravel;
import ink.ziip.championshipscore.worker.runtime.WorkerGameRuntime;
import ink.ziip.championshipscore.worker.session.WorkerEvents;
import ink.ziip.championshipscore.worker.session.WorkerMatchClock;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.session.WorkerRoster;
import ink.ziip.championshipscore.worker.session.WorkerSessionAudience;
import ink.ziip.championshipscore.worker.spectator.WorkerSpectators;
import ink.ziip.championshipscore.worker.world.WorkerTeamScatterService;
import ink.ziip.championshipscore.worker.world.WorkerWorldController;

import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Logger;

class MineHuntWorkerRuntimeTest {
    private final UUID runner = UUID.randomUUID();
    private final UUID hunter = UUID.randomUUID();
    private final PlayerSnapshot runnerRole =
            new PlayerSnapshot(runner, "runner", ParticipantRole.PLAYER, 1, false, 12.5);
    private final PlayerSnapshot hunterRole =
            new PlayerSnapshot(hunter, "hunter", ParticipantRole.PLAYER, 2);

    private MatchManifest manifest() {
        var messages = new HashMap<String, String>();
        messages.put("game.name", "MineHunt");
        messages.put("spectator.viewer-badge", "[Viewer]");
        messages.put("spectator.waiting-badge", "[Waiting]");
        messages.put("spectator.eliminated-badge", "[Out]");
        messages.put("tab.eliminated-status", " Out");
        messages.put("tab.waiting-status", " Waiting");
        messages.put("sidebar.eliminated-status", " Out");
        messages.put("sidebar.waiting-status", " Waiting");
        for (String key :
                List.of(
                        "teleport.name",
                        "teleport.hint",
                        "speed.name",
                        "speed.faster",
                        "speed.slower",
                        "speed.feedback")) messages.put("spectator." + key, key);
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                UUID.randomUUID(),
                1,
                1,
                "world-1",
                MatchRunMode.DAILY,
                0,
                UUID.nameUUIDFromBytes(
                                (MineHuntSettings.defaults().toString()
                                                + WorldBorderSpec.defaults(GameType.MINEHUNT))
                                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))
                        .toString(),
                new MineHuntManifestPayload(
                        MineHuntSettings.defaults(), Set.of(runner), Set.of(hunter), messages),
                WorldBorderSpec.defaults(GameType.MINEHUNT),
                List.of(
                        new TeamSnapshot(1, "runner", "RED", "#FF0000", List.of(runner)),
                        new TeamSnapshot(2, "hunter", "BLUE", "#0000FF", List.of(hunter))),
                List.of(runnerRole, hunterRole),
                null);
    }

    @Test
    void eliminatedSeatInvalidatesGameplayWithoutLosingRosterOwnership() {
        var roster = new WorkerRoster(List.of(runnerRole, hunterRole));
        var viewer = roster.eliminate(runner);
        assertNotNull(viewer);
        assertFalse(roster.current(runnerRole));
        assertTrue(roster.current(viewer));
        assertEquals(ParticipantRole.SPECTATOR, viewer.role());
        assertEquals(runnerRole.points(), viewer.points());
        assertNull(viewer.teamId());
        assertTrue(roster.members(1).isEmpty());
        assertEquals(List.of(hunterRole), roster.members(2));
        assertNull(roster.eliminate(runner));
        assertNull(roster.eliminate(UUID.randomUUID()));
        assertTrue(roster.remove(Set.of(runner), ParticipantRole.PLAYER).isEmpty());
        assertTrue(roster.changeSpectator(runner, 1, null));
        assertNull(roster.get(runner));
    }

    @Test
    void scatterMustFinishBeforeStartAndLateCallbackCannotReviveClosedRound() throws Exception {
        var manifest = manifest();
        var host = mock(WorkerMatchSession.class);
        var round = mock(ink.ziip.championshipscore.worker.session.WorkerRoundLifecycle.class);
        when(host.round()).thenReturn(round);
        var plugin = mock(Plugin.class);
        var server = mock(Server.class);
        var scheduler = mock(GlobalRegionScheduler.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.isEnabled()).thenReturn(true);
        when(server.getGlobalRegionScheduler()).thenReturn(scheduler);
        doAnswer(
                        inv -> {
                            Consumer<ScheduledTask> callback = inv.getArgument(1);
                            callback.accept(null);
                            return null;
                        })
                .when(scheduler)
                .run(eq(plugin), any());
        when(host.manifest()).thenReturn(manifest);
        when(host.plugin()).thenReturn(plugin);
        var controller = mock(WorkerWorldController.class);
        when(host.worlds()).thenReturn(controller);
        when(host.isCurrentRound()).thenReturn(true);
        when(host.state()).thenReturn(MatchState.COUNTDOWN);
        for (boolean closing : List.of(true, false)) {
            var future = new CompletableFuture<Void>();
            var runtime = (MineHuntWorkerRuntime) WorkerGameRuntime.create(manifest);
            try (var construction =
                    mockConstruction(
                            MineHuntMatch.class,
                            (game, context) -> when(game.prepare()).thenReturn(future))) {
                assertTrue(runtime.prepare(host));
                runtime.start(host);
                verify(round, never()).beginRunning();
                if (closing) runtime.close();
                future.complete(null);
                verify(round, times(closing ? 0 : 1)).beginRunning();
                runtime.close();
                verify(construction.constructed().getFirst()).close();
            }
        }
    }

    @Test
    void allPlayersMustArriveEvenIfManifestHasOptionalSeats() throws Exception {
        var host = mock(WorkerMatchSession.class);
        var round = mock(ink.ziip.championshipscore.worker.session.WorkerRoundLifecycle.class);
        when(host.round()).thenReturn(round);
        var manifest = manifest();
        when(host.roster()).thenReturn(manifest.participants());
        when(host.runtime()).thenReturn(new MineHuntWorkerRuntime(manifest));
        when(host.manifest()).thenReturn(manifest);
        var arrivals = new WorkerArrivals(host, null, null, null, () -> true);
        @SuppressWarnings("unchecked")
        var arrived = (Set<UUID>) field(WorkerArrivals.class, "arrived").get(arrivals);
        arrived.add(hunter);
        assertFalse(arrivals.ready());
        arrived.add(runner);
        assertFalse(arrivals.ready(), "historical receipts do not imply live placement");
    }

    @Test
    void withdrawnPlayersDeathDoesNotTeleportReturningDynamicSpectator() throws Exception {
        var runtime = new MineHuntWorkerRuntime(manifest());
        var host = mock(WorkerMatchSession.class);
        var fallback =
                new WorkerRespawnFallback(
                        host, mock(PlatformScheduler.class), id -> false, p -> {});
        set(runtime, "returns", fallback);
        var roster = new WorkerRoster(List.of(runnerRole));
        runtime.death(runner);
        roster.remove(Set.of(runner), ParticipantRole.PLAYER);
        runtime.forget(runner);

        var viewer = new PlayerSnapshot(runner, "runner", ParticipantRole.SPECTATOR, null);
        assertTrue(roster.changeSpectator(runner, 1, viewer));
        var player = mock(Player.class);
        var controller = mock(WorkerWorldController.class);
        var worlds = mock(WorldTriad.class);
        var world = mock(World.class);
        var destination = new Location(world, 0, 64, 0);
        when(host.isCurrentRound()).thenReturn(true);
        when(host.connected(player, viewer)).thenReturn(true);
        when(host.worlds()).thenReturn(controller);
        when(controller.triad()).thenReturn(worlds);
        when(worlds.contains(world)).thenReturn(true);
        when(host.spectatorLocation()).thenReturn(destination);
        when(player.isValid()).thenReturn(true);
        when(player.getWorld()).thenReturn(world);
        when(player.teleportAsync(destination)).thenReturn(new CompletableFuture<>());

        fallback.recover(player, viewer);
        verify(player, never()).teleportAsync(any(Location.class));

        runtime.death(runner);
        fallback.recover(player, viewer);
        verify(player).teleportAsync(destination);
    }

    @Test
    void partyWithdrawalRetiresConvertedPlayersButNotDynamicViewersOnReplay() throws Exception {
        var host = allocate(WorkerMatchSession.class);
        var lifecycle = new MatchStateMachine();
        for (var phase :
                List.of(
                        MatchState.PREPARING,
                        MatchState.READY,
                        MatchState.ROUTING,
                        MatchState.COUNTDOWN,
                        MatchState.RUNNING)) lifecycle.transitionTo(phase);
        set(host, "lifecycle", lifecycle);
        var game = mock(MineHuntWorkerRuntime.class);
        when(game.closedRoster()).thenReturn(true);
        var events = mock(WorkerEvents.class);
        var departure = mock(WorkerDeparture.class);
        var player = mock(org.bukkit.entity.Player.class);
        when(player.getUniqueId()).thenReturn(runner);
        var external = UUID.randomUUID();
        var viewer = new PlayerSnapshot(external, "viewer", ParticipantRole.SPECTATOR, null);
        var participants = new WorkerRoster(List.of(runnerRole, hunterRole, viewer));
        var eliminated = participants.eliminate(runner);
        set(host, "manifest", manifest());
        set(host, "runtime", game);
        when(game.presentation())
                .thenReturn(
                        new WorldMatchPresentation(Map.of("worker.play.leave.started", "leaving")));
        set(host, "participants", participants);
        set(host, "events", events);
        when(events.emit(eq(MatchEventType.FINISHED), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        set(host, "departure", departure);
        set(host, "travel", mock(WorkerTravel.class));
        set(host, "teamProjection", mock(WorkerTeamProjection.class));
        set(host, "arrivals", mock(WorkerArrivals.class));
        set(host, "recovery", mock(WorkerPlayerRecovery.class));
        host.seats().requestVoluntaryLeave(player, true);
        verify(events)
                .emit(
                        MatchEventType.PLAYER_LEFT,
                        Map.of("playerId", runner.toString(), "intent", "voluntary"));
        var command = Set.of(runner, hunter, external);
        var plugin = mock(Plugin.class);
        when(plugin.getLogger()).thenReturn(mock(Logger.class));
        set(host, "plugin", plugin);
        doThrow(new IllegalStateException("Departure failed")).when(departure).removed(hunterRole);
        assertTrue(host.seats().removeParticipants(command).toCompletableFuture().join());
        var order = inOrder(game, departure);
        order.verify(game).forfeit(hunter);
        order.verify(game).forget(hunter);
        order.verify(departure).removed(hunterRole);
        order.verify(departure).removed(eliminated);
        verify(game, never()).forfeit(runner);
        assertSame(viewer, participants.get(external));
        var rejoined = new PlayerSnapshot(runner, "runner", ParticipantRole.SPECTATOR, null);
        assertTrue(participants.changeSpectator(runner, 1, rejoined));
        assertTrue(host.seats().removeParticipants(command).toCompletableFuture().join());
        assertSame(rejoined, participants.get(runner));
        verifyNoMoreInteractions(departure);
        host.seats().requestVoluntaryLeave(player, false);
        verify(events)
                .emit(
                        MatchEventType.PLAYER_LEFT,
                        Map.of(
                                "playerId",
                                runner.toString(),
                                "intent",
                                "spectator-leave",
                                "revision",
                                "1"));
    }

    @Nested
    class ResultRespawn {
        private final WorkerMatchSession host = mock(WorkerMatchSession.class);
        private final WorkerSpectators spectators = mock(WorkerSpectators.class);
        private final Server server = mock(Server.class);
        private final Player player = mock(Player.class);
        private final Player.Spigot spigot = mock(Player.Spigot.class);
        private final PlayerSnapshot viewer =
                new WorkerRoster(List.of(runnerRole)).eliminate(runner);
        private final Queue<Runnable> tasks = new ArrayDeque<>();

        @BeforeEach
        void settleWithDeadRunner() {
            var plugin = mock(Plugin.class);
            var scheduler = mock(PlatformScheduler.class);
            when(host.showingResults()).thenReturn(true);
            when(host.connected(player, viewer)).thenReturn(true);
            when(host.spectators()).thenReturn(spectators);
            when(host.participant(runner)).thenReturn(viewer);
            when(player.getUniqueId()).thenReturn(runner);
            when(player.spigot()).thenReturn(spigot);
            when(player.isDead()).thenReturn(true);
            when(plugin.isEnabled()).thenReturn(true);
            when(plugin.getServer()).thenReturn(server);
            when(server.isOwnedByCurrentRegion(player)).thenReturn(true);
            when(scheduler.runEntity(eq(player), any()))
                    .thenAnswer(inv -> tasks.add(inv.getArgument(1)));
            var recovery =
                    new WorkerPlayerRecovery(host, plugin, scheduler, manifest(), null, null);
            recovery.close(); // stopRound runs before the result is displayed.
            when(host.recovery()).thenReturn(recovery);
        }

        @Test
        void finalRunnerSeesResultsOnlyAfterNativeRespawnOnTheNewRegion() throws Exception {
            var manifest = manifest();
            var runtime = new MineHuntWorkerRuntime(manifest);
            var audience = mock(WorkerSessionAudience.class);
            var sidebar = mock(WorkerSidebar.class);
            set(runtime, "sidebar", sidebar);
            when(host.manifest()).thenReturn(manifest);
            when(host.audience()).thenReturn(audience);
            assertTrue(runtime.prepare(host));
            doAnswer(
                            inv -> {
                                BiConsumer<Player, PlayerSnapshot> action = inv.getArgument(0);
                                action.accept(player, viewer);
                                return null;
                            })
                    .when(audience)
                    .forEachOnlineParticipant(any());

            var replay = new MineHuntReplayEngine(Set.of(runner), Set.of(hunter));
            runtime.result(replay.death(runner, hunter, 1000L).orElseThrow());
            verify(spigot).respawn();
            verify(player, never()).setFireTicks(anyInt());
            verifyNoInteractions(spectators, sidebar);

            tasks.remove().run();
            verify(spigot).respawn();
            // A health reset alone does not imply placement or ownership.
            when(player.isDead()).thenReturn(false);
            when(player.getHealth()).thenReturn(20D);
            tasks.remove().run();
            when(player.isValid()).thenReturn(true);
            when(server.isOwnedByCurrentRegion(player)).thenReturn(false);
            tasks.remove().run();
            verifyNoInteractions(spectators, sidebar);
            verify(player, never()).showTitle(any(Title.class));

            when(server.isOwnedByCurrentRegion(player)).thenReturn(true);
            tasks.remove().run();
            var order = inOrder(spectators, sidebar, player);
            order.verify(spectators).applySpectatorState(player);
            order.verify(sidebar).result(eq(player), any(), any());
            order.verify(player).sendMessage(any(Component.class));
            order.verify(player).showTitle(any(Title.class));
            assertTrue(tasks.isEmpty());
        }

        @Test
        void deathDuringResultsCannotRestoreAReplacedConnection() {
            host.recovery().recover(player, true, () -> true);
            verify(spigot, never()).respawn();
            tasks.remove().run();
            verify(spigot).respawn();
            verifyNoInteractions(spectators);
            when(host.connected(player, viewer)).thenReturn(false);
            when(player.isDead()).thenReturn(false);
            when(player.getHealth()).thenReturn(20D);
            when(player.isValid()).thenReturn(true);
            tasks.remove().run();
            verifyNoInteractions(spectators);
            verify(player, never()).setFireTicks(anyInt());
            assertTrue(tasks.isEmpty());
        }
    }

    @Test
    void resultIsPublishedOnlyOnceWithFrozenEvidenceBeforeRelease() throws Exception {
        var host = allocate(WorkerMatchSession.class);
        var lifecycle = new MatchStateMachine();
        for (var phase :
                List.of(
                        MatchState.PREPARING,
                        MatchState.READY,
                        MatchState.ROUTING,
                        MatchState.COUNTDOWN,
                        MatchState.RUNNING)) lifecycle.transitionTo(phase);
        set(host, "lifecycle", lifecycle);
        var game = mock(MineHuntWorkerRuntime.class);
        when(game.closedRoster()).thenReturn(true);
        var events = mock(WorkerEvents.class);
        var scheduler = mock(PlatformScheduler.class);
        set(host, "runtime", game);
        set(host, "events", events);
        when(events.emit(eq(MatchEventType.FINISHED), any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        set(host, "scheduler", scheduler);
        set(host, "recovery", mock(WorkerPlayerRecovery.class));
        set(host, "scatter", mock(WorkerTeamScatterService.class));
        set(host, "travel", mock(WorkerTravel.class));
        set(host, "worlds", mock(WorkerWorldController.class));
        set(host, "clock", mock(WorkerMatchClock.class));
        set(host, "departure", mock(WorkerDeparture.class));
        var replay = new MineHuntReplayEngine(Set.of(runner), Set.of(hunter));
        replay.death(hunter, runner, 201L);
        var result = replay.dragonSlain(12345L).orElseThrow();
        host.round()
                .settle(
                        new WorkerGameRuntime.Settlement(
                                result.attributes(), () -> game.result(result)));
        host.round()
                .settle(
                        new WorkerGameRuntime.Settlement(
                                result.attributes(), () -> game.result(result)));
        assertEquals(MatchState.FINISHED, host.state());
        var order = inOrder(game, events, scheduler);
        order.verify(game).close();
        order.verify(events).emit(MatchEventType.FINISHED, result.attributes());
        order.verify(game).result(result);
        order.verify(scheduler).runGlobalLater(any(), eq(200L));
        verifyNoMoreInteractions(events);
    }

    @Test
    void workerRejectsMismatchedSettingsHash() {
        var original = manifest();
        var host = mock(WorkerMatchSession.class);
        var incoming = mock(MatchManifest.class);
        when(incoming.worldBorder()).thenReturn(original.worldBorder());
        when(incoming.runMode()).thenReturn(MatchRunMode.DAILY);
        when(incoming.configHash()).thenReturn("stale");
        when(host.manifest()).thenReturn(incoming);
        assertFalse(new MineHuntWorkerRuntime(original).prepare(host));
    }
}
