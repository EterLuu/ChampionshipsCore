package ink.ziip.championshipscore.games.skyisland.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.framework.RespawnAndSpectateTrait;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

class SkyIslandFaultRecoveryTest {
    final Player player = mock(Player.class);
    final UUID id = UUID.randomUUID();
    final ArenaSlot<?> slot = mock(ArenaSlot.class);
    final SkyIslandSession session = mock(SkyIslandSession.class, CALLS_REAL_METHODS);
    final PlayerDeathEvent event = mock(PlayerDeathEvent.class);
    final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);

    SkyIslandFaultRecoveryTest() throws Exception {
        set(session, "slot", slot);
        set(session, "plugin", plugin);
        when(player.getUniqueId()).thenReturn(id);
        when(event.getEntity()).thenReturn(player);
        doReturn(GameStageEnum.COUNTDOWN).when(session).stage();
    }

    void respawn() {
        session.handlePlayerDeath(event);
        var callback = ArgumentCaptor.forClass(Runnable.class);
        verify(slot).scheduleParticipantRespawn(eq(player), callback.capture());
        callback.getValue().run();
    }

    @Test
    void countdownDeathReturnsToAssignedIsland() throws Exception {
        var team = mock(ink.ziip.championshipscore.api.team.ChampionshipTeam.class);
        var point = new Location(null, 4, 18, 6);
        when(plugin.getTeamManager().getTeamByPlayer(player)).thenReturn(team);
        set(session, "initialSeats", Map.of(id, point));
        when(player.teleport(point)).thenReturn(true);
        set(session, "teamSpawnLocations", Map.of(team, point));
        set(session, "eliminatedPlayers", Set.of());
        respawn();
        verify(event).setKeepInventory(true);
        verify(player).teleport(point);
        verify(player).setGameMode(GameMode.SURVIVAL);
    }

    @Test
    void eliminationReconnectDropsSurvivalGearBeforeBindingControls() throws Exception {
        doReturn(GameStageEnum.PROGRESS).when(session).stage();
        set(session, "eliminatedPlayers", Set.of(id));
        var location = new Location(null, 0, 80, 0);
        doReturn(location).when(session).spectatorSpawn();
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        var respawns = mock(RespawnAndSpectateTrait.class);
        set(session, "respawns", respawns);
        when(slot.isCurrentParticipantConnection(0L, player)).thenReturn(true, false);
        session.handlePlayerJoin(player);
        var order = inOrder(inventory, respawns);
        order.verify(inventory).clear();
        order.verify(respawns).sideline(player, SidelineReason.ELIMINATED, location);
        session.landEliminated(player);
        verify(inventory, times(1)).clear();
        verify(session, never()).addDeathPlayer(player);
    }

    @Test
    void unsupportedCornersUseDistinctSupportedSidesWithoutMovingTheTeamAnchor() {
        World world = mock(World.class);
        Location center = new Location(world, 157.5, 76, -31.5);
        var air = mock(org.bukkit.block.Block.class);
        var leaves = mock(org.bukkit.block.Block.class);
        when(air.isPassable()).thenReturn(true);
        when(air.getType()).thenReturn(org.bukkit.Material.AIR);
        when(leaves.getType()).thenReturn(org.bukkit.Material.OAK_LEAVES);
        when(leaves.isSolid()).thenReturn(true);
        when(world.getBlockAt(any(Location.class)))
                .thenAnswer(
                        call -> {
                            Location p = call.getArgument(0);
                            var feet = mock(org.bukkit.block.Block.class);
                            when(feet.isPassable()).thenReturn(true);
                            when(feet.getType()).thenReturn(org.bukkit.Material.AIR);
                            when(feet.getRelative(0, 1, 0)).thenReturn(air);
                            when(feet.getRelative(0, -1, 0))
                                    .thenReturn(
                                            p.getX() == 157.5 || p.getZ() == -31.5 ? leaves : air);
                            return feet;
                        });
        Set<Location> points = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            Location spawn = SkyIslandSession.teamSpawn(center, i);
            assertEquals(1, center.distance(spawn));
            points.add(spawn);
        }
        assertEquals(4, points.size());
        assertEquals(new Location(world, 157.5, 76, -31.5), center);
    }
}
