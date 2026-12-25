package ink.ziip.championshipscore.core.game.manager;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.junit.jupiter.api.Test;

import java.util.UUID;

class GameManagerHandlerTest {
    @Test
    void reconnectPublishesTheRoleChosenByTheLiveGame() throws Exception {
        GameManager games = mock(GameManager.class);
        var plugin = allocate(TestPlugin.class);
        set(plugin, "gameManager", games);
        var handler = allocate(GameManagerHandler.class);
        set(handler, "plugin", plugin);
        var player = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getHealth()).thenReturn(20D);
        var area = mock(ArenaSlot.class);
        var spectators = mock(SpectatorManager.class);
        var recovery =
                mock(ink.ziip.championshipscore.core.game.instance.ParticipantRecovery.class);
        when(games.getSpectatorManager()).thenReturn(spectators);
        doReturn(area).when(games).getBasePlayerArea(id);
        when(area.recovery()).thenReturn(recovery);

        handler.initializeOnlinePlayer(player);

        var order = inOrder(spectators, recovery, area);
        order.verify(spectators).beforeParticipantJoin(player, area);
        order.verify(recovery).rejoin(player);
        order.verify(area).handlePlayerJoin(player);
        order.verify(area).publishTestState(player);
        verify(area, times(1)).publishTestState(player);
    }

    @Test
    void deathTickReconnectRevivesBeforeParticipantRestoration() throws Exception {
        var plugin = mock(ink.ziip.championshipscore.core.RuntimePlugin.class);
        var games = mock(GameManager.class);
        when(plugin.getGameManager()).thenReturn(games);
        var handler = allocate(GameManagerHandler.class);
        set(handler, "plugin", plugin);
        var player = mock(Player.class, RETURNS_DEEP_STUBS);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.isOnline()).thenReturn(true);
        when(player.getServer().getPlayer(id)).thenReturn(player);
        when(player.isDead()).thenReturn(true, false);
        when(player.getHealth()).thenReturn(20D);
        var area = mock(ArenaSlot.class, RETURNS_DEEP_STUBS);
        doReturn(area).when(games).getBasePlayerArea(id);
        var spectators = mock(SpectatorManager.class);
        when(games.getSpectatorManager()).thenReturn(spectators);
        handler.initializeOnlinePlayer(player);
        var order = inOrder(player.spigot(), player, area);
        order.verify(player.spigot()).respawn();
        order.verify(player).setNoPhysics(false);
        order.verify(area).handlePlayerJoin(player);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "true,true,false",
        "true,false,true",
        "false,false,false",
        "false,true,false",
        "false,true,true"
    })
    void lobbyReturnHonorsOnlyNativeAdminSpectator(boolean marked, boolean admin, boolean bot)
            throws Exception {
        var plugin = mock(ink.ziip.championshipscore.core.RuntimePlugin.class, RETURNS_DEEP_STUBS);
        when(plugin.getVisibilityManager()).thenReturn(null);
        var handler = allocate(GameManagerHandler.class);
        set(handler, "plugin", plugin);
        var player = mock(Player.class, RETURNS_DEEP_STUBS);
        var games = mock(GameManager.class);
        when(plugin.getGameManager()).thenReturn(games);
        when(games.getSpectatorManager()).thenReturn(mock(SpectatorManager.class));
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.isOnline()).thenReturn(true);
        when(player.getServer().getPlayer(id)).thenReturn(player);
        when(plugin.getServer().getPlayer(id)).thenReturn(player);
        when(plugin.isLoaded()).thenReturn(true);
        when(player.isDead()).thenReturn(false);
        when(player.getHealth()).thenReturn(0D, 20D);
        when(player.getGameMode()).thenReturn(GameMode.SPECTATOR, GameMode.ADVENTURE);
        when(player.hasPermission("cc.admin")).thenReturn(admin);
        when(plugin.isFormalBot(id)).thenReturn(bot);
        var data = player.getPersistentDataContainer();
        when(data.has(any(NamespacedKey.class), eq(org.bukkit.persistence.PersistentDataType.BYTE)))
                .thenReturn(marked);
        var scheduler = plugin.getServer().getScheduler();
        var world = mock(World.class);
        var lobby = new Location(world, 1, 70, 3);
        try (var config = mockStatic(ink.ziip.championshipscore.core.config.CCConfig.class);
                var locations =
                        mockStatic(
                                ink.ziip.championshipscore.core.game.spatial.LobbyReturnLocations
                                        .class)) {
            config.when(ink.ziip.championshipscore.core.config.CCConfig::lobbyLocation)
                    .thenReturn(lobby);
            locations
                    .when(
                            () ->
                                    ink.ziip.championshipscore.core.game.spatial
                                            .LobbyReturnLocations.resolve(player, lobby))
                    .thenReturn(lobby);
            handler.initializeOnlinePlayer(player);
            if (admin && !marked && !bot) {
                verify(player, never()).setGameMode(any());
                verify(scheduler, never()).runTask(eq(plugin), any(Runnable.class));
                return;
            }
            var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(plugin), task.capture());
            task.getValue().run();
            var order = inOrder(player.spigot(), player, player.getInventory(), data);
            order.verify(player.spigot()).respawn();
            order.verify(player).setGameMode(GameMode.ADVENTURE);
            order.verify(player.getInventory()).clear();
            order.verify(player).setAllowFlight(false);
            order.verify(player).setCollidable(true);
            order.verify(player).setNoPhysics(false);
            order.verify(player).setInvulnerable(false);
            order.verify(data).remove(any(NamespacedKey.class));
            order.verify(player).teleport(lobby);
            java.lang.ref.Reference.reachabilityFence(world);
        }
    }

    @Test
    void gameRestorationIsNeverAnIndependentRawJoinListener() {
        for (var method : GameManagerHandler.class.getDeclaredMethods()) {
            if (!method.isAnnotationPresent(org.bukkit.event.EventHandler.class)) continue;
            assertFalse(
                    java.util.Arrays.asList(method.getParameterTypes())
                            .contains(org.bukkit.event.player.PlayerJoinEvent.class),
                    method::toString);
        }
    }

    @Test
    void heldPlayersMoveFreelyAndOnlyTheVoidTriggersRescue() throws Exception {
        Manager manager = allocate(Manager.class);
        var plugin = allocate(TestPlugin.class);
        set(plugin, "gameManager", manager);
        set(manager, "spectatorManager", new SpectatorManager(plugin, manager));
        set(manager, "eventRouter", new ScopedEventRouter(plugin, manager.presence()));
        var handler = allocate(GameManagerHandler.class);
        set(handler, "plugin", plugin);
        UUID id = UUID.randomUUID();
        World world =
                proxy(
                        World.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getMinHeight" -> -64;
                                    case "equals" -> p == a[0];
                                    case "hashCode" -> System.identityHashCode(p);
                                    default -> null;
                                });
        Player player = org.mockito.Mockito.mock(Player.class);
        org.mockito.Mockito.when(player.getWorld()).thenReturn(world);
        org.mockito.Mockito.when(player.getUniqueId()).thenReturn(id);
        var held = org.mockito.Mockito.mock(ArenaSlot.class);
        manager.held = held;
        var recovery =
                org.mockito.Mockito.mock(
                        ink.ziip.championshipscore.core.game.instance.ParticipantRecovery.class);
        org.mockito.Mockito.when(held.recovery()).thenReturn(recovery);
        Location start = new Location(world, 2, 80, 4, 0, 0);
        Location falling = new Location(world, 3, 79, 4, 90, 10);
        PlayerMoveEvent move = new PlayerMoveEvent(player, start, falling);
        Object previousServer = field(Bukkit.class, "server").get(null);
        try {
            field(Bukkit.class, "server").set(null, proxy(Server.class, (p, m, a) -> null));
            handler.onLobbyFall(move);
            assertSame(falling, move.getTo());
            org.mockito.Mockito.verifyNoInteractions(recovery);
            handler.onLobbyFall(new PlayerMoveEvent(player, start, new Location(world, 3, -65, 4)));
            org.mockito.Mockito.verify(recovery).rescueFromVoid(player);
            assertEquals(90F, move.getTo().getYaw());
            assertEquals(10F, move.getTo().getPitch());
            Location nextSpawn = new Location(world, 20, 90, 40);
            var teleport =
                    new PlayerTeleportEvent(
                            player, start, nextSpawn, PlayerTeleportEvent.TeleportCause.PLUGIN);
            handler.onLobbyFall(teleport);
            assertEquals(nextSpawn, teleport.getTo());
            assertFalse(teleport.isCancelled());
        } finally {
            field(Bukkit.class, "server").set(null, previousServer);
        }
    }

    private static final class Manager extends GameManager {
        private Manager() {
            super(null, GameManagerFixture::unusedRegistry);
        }

        ArenaSlot<?> held;

        @Override
        public ArenaSlot<?> getNextRoundHoldArea(UUID id) {
            return held;
        }

        public boolean isWaitingForNextRound(UUID id) {
            return true;
        }

        public ArenaSlot<?> getPlayerSpectatorStatus(UUID id) {
            return null;
        }

        public ArenaSlot<?> getBasePlayerArea(UUID id) {
            return null;
        }
    }

    @Test
    void admissionWaitsForNativeRespawnAndIgnoresReplacedConnection() throws Exception {
        for (boolean replace : java.util.List.of(true, false)) {
            var plugin =
                    mock(ink.ziip.championshipscore.core.RuntimePlugin.class, RETURNS_DEEP_STUBS);
            when(plugin.getVisibilityManager()).thenReturn(null);
            when(plugin.isLoaded()).thenReturn(true);
            var games = mock(GameManager.class);
            when(plugin.getGameManager()).thenReturn(games);
            when(games.getSpectatorManager()).thenReturn(mock(SpectatorManager.class));
            var handler = allocate(GameManagerHandler.class);
            set(handler, "plugin", plugin);
            var id = UUID.randomUUID();
            var player = mock(Player.class, RETURNS_DEEP_STUBS);
            when(player.getUniqueId()).thenReturn(id);
            when(player.isOnline()).thenReturn(true);
            when(player.getServer().getPlayer(id)).thenReturn(player);
            when(player.isDead()).thenReturn(true, true, true, false);
            when(player.getHealth()).thenReturn(20d);
            var area = mock(ArenaSlot.class, RETURNS_DEEP_STUBS);
            doReturn(area).when(games).getBasePlayerArea(id);
            var tasks = new java.util.ArrayDeque<Runnable>();
            var scheduler = plugin.getServer().getScheduler();
            doAnswer(
                            call -> {
                                tasks.add(call.getArgument(1));
                                return null;
                            })
                    .when(scheduler)
                    .runTask(eq(plugin), any(Runnable.class));
            handler.initializeOnlinePlayer(player);
            tasks.remove().run();
            verify(area, never()).handlePlayerJoin(player);
            if (replace) when(player.getServer().getPlayer(id)).thenReturn(mock(Player.class));
            tasks.remove().run();
            verify(area, times(replace ? 0 : 1)).handlePlayerJoin(player);
            verify(player.spigot()).respawn();
            assertTrue(tasks.isEmpty());
        }
    }
}
