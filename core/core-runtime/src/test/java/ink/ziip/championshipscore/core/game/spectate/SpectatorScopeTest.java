package ink.ziip.championshipscore.core.game.spectate;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

class SpectatorScopeTest {
    @Test
    void followingAPlayerDoesNotOccupyTheActionBar() throws Exception {
        var f = new Participant(true);
        var target = UUID.randomUUID();
        f.manager.showFocus(f.player, new SpectatorFocus(-1, null, target));
        f.manager.showFocus(f.player, new SpectatorFocus(2, null, target));
        verify(f.player, never()).sendActionBar(any(net.kyori.adventure.text.Component.class));
        f.manager.showFocus(f.player, new SpectatorFocus(2, null, null));
        verify(f.player).sendActionBar(any(net.kyori.adventure.text.Component.class));
    }

    @Test
    void lobbyReleaseClearsTemporaryProtectionAndFlight() {
        Player viewer = mock(Player.class);
        SpectatorManager.clearLobbyFlags(viewer);
        verify(viewer).setFlying(false);
        verify(viewer).setAllowFlight(false);
        verify(viewer).setCollidable(true);
        verify(viewer).setInvulnerable(false);
    }

    @ParameterizedTest
    @EnumSource(GameTypeEnum.class)
    void nativeModeNeverCreatesOwnershipEvenForARegisteredCompetitor(GameTypeEnum game)
            throws Exception {
        UUID id = UUID.randomUUID();
        Player nativeSpectator =
                proxy(Player.class, Map.of("getUniqueId", id, "getGameMode", GameMode.SPECTATOR));
        var server = field(Bukkit.class, "server");
        Object previous = server.get(null);
        try {
            server.set(null, proxy(Server.class, Map.of("getPlayer", nativeSpectator)));
            var plugin = allocate(TestPlugin.class);
            var games = allocate(GameManager.class);
            var players = new ParticipantFixture(games);

            var spectators = new SpectatorManager(plugin, games);
            var observers = new SpectatorFixture(spectators);
            set(games, "spectatorManager", spectators);
            set(spectators, "loaded", true);
            var area = allocate(TestArena.class);
            set(area, "gameTypeEnum", game);
            assertFalse(spectators.isGameSpectator(id));
            assertTrue(spectators.isExcludedFromGameplay(id));
            for (boolean onRoster : new boolean[] {false, true}) {
                if (onRoster) players.claim(area, id);
                spectators.onGameModeChange(
                        new PlayerGameModeChangeEvent(nativeSpectator, GameMode.SPECTATOR));
                assertNull(spectators.areaOf(id));
                assertFalse(spectators.isGameSpectator(id));
                assertTrue(spectators.isExcludedFromGameplay(id));
            }
            players.clear();
            observers.put(id, area);
            assertSame(area, spectators.areaOf(id));
            assertTrue(spectators.isGameSpectator(id));
            observers.remove(id);
            assertFalse(spectators.isGameSpectator(id));
            assertTrue(spectators.isExcludedFromGameplay(id));
            assertTrue(
                    ((Map<?, ?>) field(SpectatorManager.class, "sessions").get(spectators))
                            .isEmpty());
        } finally {
            server.set(null, previous);
        }
    }

    @Test
    void staticIntroductionRejectsRegionModeChangesUntilTheLessonEnds() throws Exception {
        var f = new Participant(false);
        when(f.area.getGameStageEnum()).thenReturn(GameStageEnum.PREPARATION);
        when(f.area.requiresIntroductionSpectator()).thenReturn(true, false);
        var clobber = new PlayerGameModeChangeEvent(f.player, GameMode.ADVENTURE);
        f.manager.protectViewerMode(clobber);
        assertTrue(clobber.isCancelled());
        var exit = new PlayerGameModeChangeEvent(f.player, GameMode.SURVIVAL);
        f.manager.protectViewerMode(exit);
        assertFalse(exit.isCancelled());
    }

    @Test
    void moveWhileHiddenThenRestoreModeAndKitBeforeReconciliation() throws Exception {
        var f = new Participant(false);
        var calls = new ArrayList<String>();
        var packets = mock(SpectatorProtocolGateway.class);
        set(f.plugin, "playerPackets", packets);
        var viewer = mock(Player.class);
        UUID other = UUID.randomUUID();
        when(viewer.getUniqueId()).thenReturn(other);
        set(f.plugin, "teamManager", mock(ink.ziip.championshipscore.api.team.TeamManager.class));
        set(f.plugin, "isEnabled", true);
        set(f.visibility, "loaded", true);
        doAnswer(
                        call -> {
                            assertTrue(f.manager.isGameSpectator(f.id));
                            var event = new PlayerGameModeChangeEvent(f.player, GameMode.ADVENTURE);
                            f.manager.protectViewerMode(event);
                            assertFalse(event.isCancelled());
                            f.visibility.onPlayerGameModeChange(event);
                            calls.add("mode");
                            return null;
                        })
                .when(f.player)
                .setGameMode(GameMode.ADVENTURE);
        when(f.player.getGameMode()).thenReturn(GameMode.ADVENTURE);
        doAnswer(
                        call -> {
                            calls.add("visible");
                            return null;
                        })
                .when(packets)
                .setVisible(other, f.id, true);
        doAnswer(
                        call -> {
                            calls.add("projection");
                            return null;
                        })
                .when(packets)
                .refreshSpectatorScope(f.player);
        try (var bukkit = mockStatic(Bukkit.class);
                var flags = mockStatic(SpectatorStateService.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(f.player, viewer));
            f.manager.respawnParticipant(
                    f.player,
                    f.area,
                    7,
                    () -> {
                        assertTrue(f.manager.isGameSpectator(f.id));
                        calls.add("teleport");
                        return true;
                    },
                    GameMode.ADVENTURE,
                    () -> calls.add("equip"));
            flags.verify(() -> SpectatorStateService.clear(f.player));
            assertEquals(List.of("teleport", "mode", "equip", "projection", "visible"), calls);
            assertFalse(f.manager.isGameSpectator(f.id));
        }
    }

    @Test
    void roundReturnCanLeaveDodgeboltStandsButDoesNotPermitUnrelatedTeleports() throws Exception {
        var f = new Participant(false);
        when(f.area.getGameStageEnum()).thenReturn(GameStageEnum.PREPARATION);
        when(f.area.getGameTypeEnum()).thenReturn(GameTypeEnum.Dodgebolt);
        when(f.area.eventWorlds()).thenReturn(java.util.Set.of("arena"));
        var world = mock(org.bukkit.World.class);
        when(world.getName()).thenReturn("arena");
        var pad = new org.bukkit.Location(world, 10, 40, 50);
        var move = new org.bukkit.event.player.PlayerTeleportEvent(f.player, pad.clone(), pad);
        f.manager.respawnParticipant(
                f.player,
                f.area,
                7,
                () -> {
                    f.manager.guardTeleport(move);
                    assertFalse(move.isCancelled());
                    assertSame(pad, move.getTo());
                    var clobber = new PlayerGameModeChangeEvent(f.player, GameMode.ADVENTURE);
                    f.manager.protectViewerMode(clobber);
                    assertTrue(clobber.isCancelled());
                    return false;
                },
                GameMode.SURVIVAL,
                () -> fail("cancelled movement"));
        f.manager.guardTeleport(move);
        assertTrue(move.isCancelled());
    }

    @Test
    void cancelledMovementOrReplacedConnectionCannotReleaseTheSpectator() throws Exception {
        for (boolean moved : List.of(false, true)) {
            var f = new Participant(false);
            f.manager.respawnParticipant(
                    f.player,
                    f.area,
                    7,
                    () -> {
                        if (moved)
                            when(f.area.isCurrentParticipantConnection(7, f.player))
                                    .thenReturn(false);
                        return moved;
                    },
                    GameMode.SURVIVAL,
                    () -> fail("equipped stale connection"));
            assertTrue(f.manager.isGameSpectator(f.id));
            verify(f.player, never()).setGameMode(any());
        }
    }

    @Test
    void externalOrForeignSessionCannotBeMovedOrReleased() throws Exception {
        for (boolean external : List.of(true, false)) {
            var f = new Participant(external);
            var area = external ? f.area : mock(TestArena.class);
            when(area.isCurrentParticipantConnection(7, f.player)).thenReturn(true);
            f.manager.respawnParticipant(
                    f.player,
                    area,
                    7,
                    () -> fail("moved spectator"),
                    GameMode.SURVIVAL,
                    () -> fail("equipped spectator"));
            verify(f.player, never()).setGameMode(any());
        }
    }

    @Test
    void aNewReasonDoesNotReequipOrReopenAnExistingSpectator() throws Exception {
        var f = new Participant(false);
        when(f.area.captureGameGeneration()).thenReturn(7L);
        when(f.player.getGameMode()).thenReturn(GameMode.SPECTATOR);
        f.manager.sideline(f.player, f.area, SidelineReason.WAITING, null);
        assertEquals(SidelineReason.WAITING, f.games.presence().presenceOf(f.id).sideline());
        verify(f.player, never()).closeInventory();
        verify(f.player, never()).getInventory();
    }

    @Test
    void deferredTransitionCannotOverwriteALaterDecisionInTheSameRun() throws Exception {
        var f = new Participant(false);
        when(f.area.captureGameGeneration()).thenReturn(7L);
        when(f.player.getGameMode()).thenReturn(GameMode.SPECTATOR);
        var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        f.manager.scheduleSideline(f.player, f.area, SidelineReason.FINISHED, null, false);
        assertEquals(SidelineReason.FINISHED, f.games.presence().presenceOf(f.id).sideline());
        verify(f.area).scheduleParticipantRecovery(eq(f.player), task.capture(), eq(1L));
        f.manager.sideline(f.player, f.area, SidelineReason.WAITING, null);
        task.getValue().run();
        assertEquals(SidelineReason.WAITING, f.games.presence().presenceOf(f.id).sideline());
        verify(f.player, never()).closeInventory();
    }

    @Test
    void aDeferredEliminationRevokesEligibilityBeforeAnyNativeChange() throws Exception {
        var f = new Participant(false);
        f.manager.forget(f.id);
        when(f.area.captureGameGeneration()).thenReturn(7L);
        when(f.player.getGameMode()).thenReturn(GameMode.ADVENTURE);
        var helmet = mock(org.bukkit.inventory.ItemStack.class);
        when(f.player.getInventory().getHelmet()).thenReturn(helmet);
        when(helmet.clone()).thenReturn(helmet);
        try (var snapshots = mockStatic(InventorySnapshot.class);
                var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayer(f.id)).thenReturn(f.player);
            var snapshot = mock(InventorySnapshot.class);
            snapshots.when(() -> InventorySnapshot.capture(f.player)).thenReturn(snapshot);
            assertFalse(f.manager.isExcludedFromGameplay(f.id));
            f.manager.scheduleSideline(f.player, f.area, SidelineReason.ELIMINATED, null, true);
            assertTrue(f.manager.isExcludedFromGameplay(f.id));
            assertEquals(SidelineReason.ELIMINATED, f.games.presence().presenceOf(f.id).sideline());
            verify(f.player, never()).closeInventory();
            verify(f.player, never()).setGameMode(any());
            var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(f.area).scheduleParticipantRecovery(eq(f.player), task.capture(), eq(1L));
            f.manager.forget(f.id);
            task.getValue().run();
            assertFalse(f.manager.isExcludedFromGameplay(f.id));
            verify(f.player, never()).spigot();
        }
    }

    @Test
    void aSupersededDeferralStillRevivesTheBodyAndLeavesTheLandingToTheNewerDecision()
            throws Exception {
        for (boolean superseded : List.of(true, false)) {
            var f = new Participant(false);
            when(f.area.captureGameGeneration()).thenReturn(7L);
            when(f.player.getGameMode()).thenReturn(GameMode.SPECTATOR);
            when(f.player.isDead()).thenReturn(true);
            when(f.player.isOnline()).thenReturn(true);
            var server = mock(Server.class);
            when(f.player.getServer()).thenReturn(server);
            when(server.getPlayer(f.id)).thenReturn(f.player);
            var body = mock(Player.Spigot.class);
            when(f.player.spigot()).thenReturn(body);
            var respawned = mock(org.bukkit.event.player.PlayerRespawnEvent.class);
            when(respawned.getPlayer()).thenReturn(f.player);
            doAnswer(
                            call -> {
                                when(f.player.isDead()).thenReturn(false);
                                when(f.player.getHealth()).thenReturn(20D);
                                f.manager.onRespawn(respawned);
                                return null;
                            })
                    .when(body)
                    .respawn();
            var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            f.manager.scheduleSideline(f.player, f.area, SidelineReason.ELIMINATED, null, true);
            verify(f.area).scheduleParticipantRecovery(eq(f.player), task.capture(), eq(1L));
            if (superseded) f.manager.sideline(f.player, f.area, SidelineReason.WAITING, null);
            var landings = mock(org.bukkit.scheduler.BukkitScheduler.class);
            try (var bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(Bukkit::getScheduler).thenReturn(landings);
                task.getValue().run();
            }
            verify(body).respawn();
            verify(landings, times(superseded ? 1 : 0)).runTask(eq(f.plugin), any(Runnable.class));
            assertEquals(
                    superseded ? SidelineReason.WAITING : SidelineReason.ELIMINATED,
                    f.games.presence().presenceOf(f.id).sideline());
        }
    }

    private static final class Participant {
        final UUID id = UUID.randomUUID();
        final Player player = mock(Player.class);
        final TestArena area = mock(TestArena.class);
        final TestPlugin plugin = allocate(TestPlugin.class);
        final GameManager games = allocate(GameManager.class);
        final SpectatorManager manager = new SpectatorManager(plugin, games);
        final PlayerVisibilityManager visibility = new PlayerVisibilityManager(plugin);

        @SuppressWarnings("unchecked")
        Participant(boolean external) throws Exception {
            set(plugin, "gameManager", games);
            set(plugin, "visibilityManager", visibility);
            set(
                    plugin,
                    "movementAuthority",
                    new ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority());
            set(games, "spectatorManager", manager);
            set(manager, "loaded", true);
            when(player.getUniqueId()).thenReturn(id);
            when(player.getInventory())
                    .thenReturn(mock(org.bukkit.inventory.PlayerInventory.class));
            when(area.getGameStageEnum()).thenReturn(GameStageEnum.PROGRESS);
            when(area.isCurrentParticipantConnection(7, player)).thenReturn(true);
            var participants = new ParticipantFixture(games);
            participants.claim(area, id);
            participants.spectating(id, area, true);
            var constructor =
                    Class.forName(SpectatorManager.class.getName() + "$SpectatorSession")
                            .getDeclaredConstructor(UUID.class, ArenaSlot.class, boolean.class);
            constructor.setAccessible(true);
            var sessions =
                    (Map<UUID, Object>) field(SpectatorManager.class, "sessions").get(manager);
            sessions.put(id, constructor.newInstance(id, area, external));
        }
    }

    private static <T> T proxy(Class<T> type, Map<String, ?> responses) {
        return type.cast(
                Proxy.newProxyInstance(
                        type.getClassLoader(),
                        new Class<?>[] {type},
                        (self, method, arguments) -> {
                            if (responses.containsKey(method.getName()))
                                return responses.get(method.getName());
                            if (method.getName().equals("equals")) return self == arguments[0];
                            if (method.getName().equals("hashCode"))
                                return System.identityHashCode(self);
                            throw new AssertionError(method.getName());
                        }));
    }

    @Test
    void refusedModeAndFailedEquipmentRetainSpectatorOwnership() throws Exception {
        for (boolean refused : List.of(true, false)) {
            var f = new Participant(false);
            when(f.player.getGameMode())
                    .thenReturn(
                            refused ? GameMode.SPECTATOR : GameMode.SURVIVAL, GameMode.SPECTATOR);
            try (var bukkit = mockStatic(Bukkit.class);
                    var state = mockStatic(SpectatorStateService.class)) {
                bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
                Runnable restore =
                        () ->
                                f.manager.respawnParticipant(
                                        f.player,
                                        f.area,
                                        7,
                                        () -> true,
                                        GameMode.SURVIVAL,
                                        () -> {
                                            assertTrue(f.manager.isGameSpectator(f.id));
                                            throw new IllegalStateException("equip");
                                        });
                if (refused) restore.run();
                else assertThrows(IllegalStateException.class, restore::run);
                assertTrue(f.manager.isGameSpectator(f.id));
            }
        }
    }

    @Test
    void replacedConnectionQuitCannotDropCurrentRole() throws Exception {
        var f = new Participant(false);
        var quit = mock(org.bukkit.event.player.PlayerQuitEvent.class);
        var old = mock(Player.class);
        when(old.getUniqueId()).thenReturn(f.id);
        when(quit.getPlayer()).thenReturn(old);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayer(f.id)).thenReturn(f.player);
            f.manager.onQuit(quit);
            assertTrue(f.manager.isGameSpectator(f.id));
            verify(old, never()).getInventory();
        }
    }
}
