package ink.ziip.championshipscore.games.tgttos.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

class TGTTOSFaultRecoveryTest {
    final Player player = mock(Player.class);
    final UUID id = UUID.randomUUID();
    final ArenaSlot<?> slot = mock(ArenaSlot.class);
    final TGTTOSSession session = mock(TGTTOSSession.class, CALLS_REAL_METHODS);
    final PlayerDeathEvent event = mock(PlayerDeathEvent.class);
    final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);

    TGTTOSFaultRecoveryTest() throws Exception {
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
    void finishRequiresLiveOwnedChickenAndConsumesItOnce() throws Exception {
        var session = ink.ziip.championshipscore.support.TestObjects.allocate(TGTTOSSession.class);
        var chicken = org.mockito.Mockito.mock(org.bukkit.entity.Chicken.class);
        var id = java.util.UUID.randomUUID();
        org.mockito.Mockito.when(chicken.getUniqueId()).thenReturn(id);
        var owned = new java.util.HashSet<java.util.UUID>();
        ink.ziip.championshipscore.support.TestObjects.set(session, "finishChickens", owned);
        owned.add(id);
        org.junit.jupiter.api.Assertions.assertFalse(session.claimFinish(chicken));
        org.mockito.Mockito.when(chicken.isValid()).thenReturn(true);
        org.junit.jupiter.api.Assertions.assertTrue(session.claimFinish(chicken));
        org.junit.jupiter.api.Assertions.assertFalse(session.claimFinish(chicken));
    }

    @Test
    void unfinishedDeathReusesTheJoinLoadoutExceptDuringFlight() throws Exception {
        var cfg = mock(ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig.class);
        set(session, "config", cfg);
        set(session, "arrivedPlayers", List.of());
        doNothing().when(session).handlePlayerJoin(player);
        doNothing().when(session).resetElytraPlayerToStart(eq(player), any());
        for (String type : List.of("NONE", "BOAT", "ROAD", "ELYTRA")) {
            when(cfg.getAreaType()).thenReturn(type);
            for (var stage :
                    List.of(
                            GameStageEnum.PREPARATION,
                            GameStageEnum.COUNTDOWN,
                            GameStageEnum.PROGRESS)) {
                doReturn(stage).when(session).stage();
                clearInvocations(slot);
                respawn();
            }
        }
        verify(session, times(11)).handlePlayerJoin(player);
        verify(session).resetElytraPlayerToStart(eq(player), any());
    }

    @Test
    void loadingAndSettlementMovementCannotUseAnUnboundWorld() {
        var listener = new TGTTOSEvents(session);
        var movement = mock(org.bukkit.event.player.PlayerMoveEvent.class);
        when(movement.getPlayer()).thenReturn(player);
        for (var phase : List.of(GameStageEnum.LOADING, GameStageEnum.END)) {
            doReturn(phase).when(session).stage();
            listener.handleRoutedPlayerMoveLow(movement);
        }
        verify(session, never()).spectatorSpawn();
        verify(session, never()).handlePlayerJoin(player);
        verify(player, never()).getLocation();
    }

    @Test
    void countdownBoundaryRecoveryUsesTheAssignedStartAndRaceKit() {
        var listener = new TGTTOSEvents(session);
        var movement = mock(org.bukkit.event.player.PlayerMoveEvent.class);
        when(movement.getPlayer()).thenReturn(player);
        var outside = new Location(null, 0, -70, 0);
        when(player.getLocation()).thenReturn(outside);
        when(slot.notInArea(outside)).thenReturn(true);
        doNothing().when(session).handlePlayerJoin(player);
        listener.handleRoutedPlayerMoveLow(movement);
        verify(session).handlePlayerJoin(player);
    }
}
