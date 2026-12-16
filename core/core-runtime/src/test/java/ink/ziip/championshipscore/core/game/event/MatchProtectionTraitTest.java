package ink.ziip.championshipscore.core.game.event;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.*;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.*;
import org.junit.jupiter.api.Test;

import java.util.UUID;

class MatchProtectionTraitTest {
    private final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
    private final ArenaSlot<?> slot = mock(ArenaSlot.class);
    private final Player player = mock(Player.class);
    private final MatchProtectionTrait protection =
            new MatchProtectionTrait(plugin, slot, mock(EventScope.class));
    private final UUID id = UUID.randomUUID();
    private final World arena = mock(World.class);

    MatchProtectionTraitTest() {
        when(player.getUniqueId()).thenReturn(id);
        when(slot.getGameStageEnum()).thenReturn(GameStageEnum.PROGRESS);
    }

    private boolean drop() {
        var event = new PlayerDropItemEvent(player, mock(Item.class));
        protection.onPlayerDropItems(event);
        return event.isCancelled();
    }

    @Test
    void passiveActionsAndInteractiveIntroductionDamage() {
        assertFalse(drop());
        when(slot.isIntroductionPhase()).thenReturn(true);
        assertTrue(drop());
        when(slot.allowsIntroductionWorldInteraction(player)).thenReturn(true);
        assertFalse(drop());
        var damage = mock(EntityDamageEvent.class);
        when(damage.getEntity()).thenReturn(player);
        protection.onPlayerDamaged(damage);
        verify(damage).setCancelled(true);
        when(slot.isIntroductionPhase()).thenReturn(false);
        when(slot.getGameStageEnum()).thenReturn(GameStageEnum.COUNTDOWN);
        assertTrue(drop());
        when(slot.getGameStageEnum()).thenReturn(GameStageEnum.END);
        when(slot.isPostGamePending()).thenReturn(true);
        assertTrue(drop());
        when(slot.notAreaPlayer(player)).thenReturn(true);
        assertFalse(drop());
        when(slot.isSpectator(player)).thenReturn(true);
        assertTrue(drop());
    }

    private PlayerMoveEvent move(double y) {
        var event =
                new PlayerMoveEvent(
                        player, new Location(arena, 0, 10, 0), new Location(arena, 1, y, 2));
        protection.onPlayerMove(event);
        return event;
    }

    @Test
    void countdownFreezesAllAxesExceptBingoGravity() {
        when(slot.getGameStageEnum()).thenReturn(GameStageEnum.COUNTDOWN);
        when(slot.freezeMovementDuringCountdown()).thenReturn(true);
        when(slot.getGameTypeEnum()).thenReturn(GameTypeEnum.TNTRun);
        assertTrue(move(8).isCancelled());
        when(slot.getGameTypeEnum()).thenReturn(GameTypeEnum.Bingo);
        assertEquals(new Location(arena, 0, 8, 0), move(8).getTo());
        assertEquals(new Location(arena, 0, 10, 0), move(12).getTo());
        when(slot.freezeMovementDuringCountdown()).thenReturn(false);
        assertEquals(new Location(arena, 1, 8, 2), move(8).getTo());
    }

    @Test
    void rescueOnlyBelowEachThreshold() {
        var spawn = new Location(arena, 0, 20, 0);
        var intro = new Location(arena, 1, 30, 0);
        when(slot.getSpectatorSpawnLocation()).thenReturn(spawn);
        when(slot.introductionSpawn(player)).thenReturn(intro);
        when(slot.isIntroductionPhase()).thenReturn(true);
        move(-50);
        move(-51);
        verify(player).teleport(intro);
        when(plugin.getGameManager().getSpectatorManager().isGameSpectator(id)).thenReturn(true);
        move(-64);
        move(-65);
        verify(player).teleport(spawn);
        when(slot.isPostGamePending()).thenReturn(true);
        World world = mock(World.class);
        when(player.getWorld()).thenReturn(world);
        when(world.getMinHeight()).thenReturn(-32);
        var recovery =
                mock(ink.ziip.championshipscore.core.game.instance.ParticipantRecovery.class);
        when(slot.recovery()).thenReturn(recovery);
        move(-32);
        move(-33);
        verify(recovery).rescueFromVoid(player);
    }
}
