package ink.ziip.championshipscore.games.parkourwarrior.runtime;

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

class ParkourWarriorFaultRecoveryTest {
    final Player player = mock(Player.class);
    final UUID id = UUID.randomUUID();
    final ArenaSlot<?> slot = mock(ArenaSlot.class);
    final ParkourWarriorSession session = mock(ParkourWarriorSession.class, CALLS_REAL_METHODS);
    final PlayerDeathEvent event = mock(PlayerDeathEvent.class);
    final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);

    ParkourWarriorFaultRecoveryTest() throws Exception {
        set(session, "slot", slot);
        doReturn(true).when(session).current();
        set(session, "plugin", plugin);
        when(player.getUniqueId()).thenReturn(id);
        when(event.getEntity()).thenReturn(player);
        doReturn(GameStageEnum.COUNTDOWN).when(session).stage();
    }

    @Test
    void pendingRespawnBecomesEliminationAndReconnectCannotResurrect() throws Exception {
        doReturn(GameStageEnum.PROGRESS).when(session).stage();
        var runner = new ParkourRunner(new Location(null, 1, 2, 3));
        var respawns = mock(RespawnAndSpectateTrait.class);
        set(session, "respawns", respawns);
        set(session, "runners", Map.of(id, runner));
        set(session, "backConfirmUntil", new HashMap<>());
        doReturn(new Location(null, 3, 4, 5)).when(session).spectatorSpawn();
        doNothing().when(session).hideAndShowPlayer(player);
        doNothing().when(session).checkCompletion();
        session.handlePlayerDeath(event);
        var callback = ArgumentCaptor.forClass(Runnable.class);
        verify(slot).scheduleParticipantRespawn(eq(player), callback.capture());
        set(session, "suddenDeath", true);
        callback.getValue().run();
        assertTrue(runner.eliminated());
        session.handlePlayerJoin(player);
        session.teleportPlayerToSpawnPoint(player, true);
        verify(session, times(1)).checkCompletion();
        verify(player, never()).teleport(any(Location.class));
        verify(respawns, times(2))
                .sideline(eq(player), eq(SidelineReason.ELIMINATED), any(Location.class));
    }

    @Test
    void finisherRejoinsAsFinishedRatherThanEliminated() throws Exception {
        doReturn(GameStageEnum.PROGRESS).when(session).stage();
        var runner = new ParkourRunner(new Location(null, 1, 2, 3));
        assertTrue(
                runner.finish(
                        mock(
                                ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckpoint
                                        .class)));
        var respawns = mock(RespawnAndSpectateTrait.class);
        set(session, "respawns", respawns);
        set(session, "runners", Map.of(id, runner));
        var viewpoint = new Location(null, 3, 4, 5);
        doReturn(viewpoint).when(session).spectatorSpawn();
        doNothing().when(session).hideAndShowPlayer(player);
        session.handlePlayerJoin(player);
        verify(respawns).sideline(player, SidelineReason.FINISHED, viewpoint);
    }

    @Test
    void earlierRoundRespawnIsIgnored() throws Exception {
        session.handlePlayerDeath(event);
        var callback = ArgumentCaptor.forClass(Runnable.class);
        verify(slot).scheduleParticipantRespawn(eq(player), callback.capture());
        set(session, "roundGeneration", 1L);
        callback.getValue().run();
        verify(session, never()).handlePlayerJoin(player);
    }

    void respawn() {
        session.handlePlayerDeath(event);
        var callback = ArgumentCaptor.forClass(Runnable.class);
        verify(slot).scheduleParticipantRespawn(eq(player), callback.capture());
        callback.getValue().run();
    }

    @Test
    void deathUsesCurrentCheckpointAndRestoresBoots() throws Exception {
        doReturn(GameStageEnum.PROGRESS).when(session).stage();
        var runner = mock(ParkourRunner.class);
        var point = new Location(null, 2, 3, 4);
        when(runner.spawn()).thenReturn(point);
        set(session, "runners", Map.of(id, runner));
        doReturn(false).when(session).isFinishedPlayer(id);
        doReturn(true).when(session).isGameplayParticipant(player);
        doNothing().when(session).hideAndShowPlayer(player);
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        var boots = mock(org.bukkit.inventory.ItemStack.class);
        when(plugin.getTeamManager().getTeamByPlayer(player).getBoots()).thenReturn(boots);
        respawn();
        verify(player).teleport(point);
        verify(player).setAllowFlight(false);
        verify(inventory).setBoots(boots);
        verify(session).hideAndShowPlayer(player);
    }
}
