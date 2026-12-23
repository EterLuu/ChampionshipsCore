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
}
