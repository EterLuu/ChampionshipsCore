package ink.ziip.championshipscore.games.laserbox.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

class LaserBoxFaultRecoveryTest {
    final Player player = mock(Player.class);
    final UUID id = UUID.randomUUID();
    final ArenaSlot<?> slot = mock(ArenaSlot.class);
    final LaserBoxSession session = mock(LaserBoxSession.class, CALLS_REAL_METHODS);
    final PlayerDeathEvent event = mock(PlayerDeathEvent.class);
    final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);

    LaserBoxFaultRecoveryTest() throws Exception {
        set(session, "slot", slot);
        set(session, "plugin", plugin);
        set(session, "combat", new LaserBoxCombat(session, plugin));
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
    void countdownDeathSchedulesRespawnWithoutChangingPersistentBed() throws Exception {
        set(session, "loadout", mock(LaserBoxLoadout.class));
        set(
                session,
                "pickupHints",
                new ink.ziip.championshipscore.core.game.arena.GamePickup.Hints());
        when(player.getInventory()).thenReturn(mock(org.bukkit.inventory.PlayerInventory.class));
        doNothing().when(session).handlePlayerJoin(player);
        respawn();
        verify(session).handlePlayerJoin(player);
        verify(player, never()).setRespawnLocation(any(), anyBoolean());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void lessonAndBoutReconnectRespectOriginalDeadline(boolean lesson) throws Exception {
        var round = new LaserBoxRound(20);
        var kits = mock(ink.ziip.championshipscore.core.game.framework.KitAndEquipmentTrait.class);
        var respawns =
                mock(ink.ziip.championshipscore.core.game.framework.RespawnAndSpectateTrait.class);
        var spot = new Location(null, 1, 2, 3);
        set(session, "round", round);
        set(session, "loadout", mock(LaserBoxLoadout.class));
        set(session, "kits", kits);
        set(session, "respawns", respawns);
        when(slot.isIntroductionPhase()).thenReturn(lesson);
        doReturn(spot).when(session).spectatorSpawn();
        doReturn(lesson ? GameStageEnum.PREPARATION : GameStageEnum.PROGRESS).when(session).stage();
        if (lesson) {
            var run = mock(LaserBoxIntroductionRun.class);
            when(run.respawn(id)).thenReturn(spot);
            set(session, "introductionRun", run);
        }
        round.disconnect(id);
        for (int i = 0; i < 79; i++) round.advance();
        session.handlePlayerJoin(player);
        verify(respawns).sideline(player, SidelineReason.RESPAWNING, spot);
        verify(respawns, never()).restore(any(), any(), any(), any());
        round.disconnect(id);
        round.advance();
        session.handlePlayerJoin(player);
        verify(respawns).restore(eq(player), any(), eq(GameMode.ADVENTURE), any());
        assertTrue(round.respawn(id));
        assertFalse(round.respawn(id));
    }

    @Test
    void liveDeathWaitsExactlyEightyTicksEvenWhenReconnecting() throws Exception {
        var round = new LaserBoxRound(20);
        var kits = mock(ink.ziip.championshipscore.core.game.framework.KitAndEquipmentTrait.class);
        var respawns =
                mock(ink.ziip.championshipscore.core.game.framework.RespawnAndSpectateTrait.class);
        var spot = new Location(null, 10, 20, 30);
        set(session, "round", round);
        set(session, "loadout", mock(LaserBoxLoadout.class));
        set(session, "kits", kits);
        set(session, "respawns", respawns);
        set(
                session,
                "pickupHints",
                new ink.ziip.championshipscore.core.game.arena.GamePickup.Hints());
        when(player.getInventory()).thenReturn(mock(org.bukkit.inventory.PlayerInventory.class));
        when(player.getOpenInventory())
                .thenReturn(mock(org.bukkit.inventory.InventoryView.class, RETURNS_DEEP_STUBS));
        doReturn(spot).when(session).spectatorSpawn();
        doReturn(GameStageEnum.PROGRESS).when(session).stage();
        respawn();
        verify(kits).clear(player);
        verify(respawns).sideline(player, SidelineReason.RESPAWNING, spot);
        for (int tick = 1; tick <= 79; tick++) {
            round.advance();
            if (tick == 45) session.handlePlayerJoin(player);
            assertFalse(round.respawn(id));
        }
        round.advance();
        assertTrue(round.respawn(id));
        assertFalse(round.respawn(id));
    }
}
