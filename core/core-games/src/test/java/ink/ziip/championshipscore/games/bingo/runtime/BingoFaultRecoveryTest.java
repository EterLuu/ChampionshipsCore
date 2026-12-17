package ink.ziip.championshipscore.games.bingo.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

class BingoFaultRecoveryTest {
    final Player player = mock(Player.class);
    final UUID id = UUID.randomUUID();
    final ArenaSlot<?> slot = mock(ArenaSlot.class);
    final BingoSession session = mock(BingoSession.class, CALLS_REAL_METHODS);

    final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);

    BingoFaultRecoveryTest() throws Exception {
        set(session, "cardViews", mock(BingoCardViews.class));
        set(session, "slot", slot);
        set(session, "plugin", plugin);
        when(player.getUniqueId()).thenReturn(id);

        doReturn(GameStageEnum.COUNTDOWN).when(session).stage();
    }

    @Test
    void countdownDeathRegistersRecoveryUntilTheSessionEnds() throws Exception {
        var recovery =
                mock(ink.ziip.championshipscore.platform.bukkit.player.PlayerRespawnRecovery.class);
        set(session, "respawnRecovery", recovery);
        when(slot.isCurrentParticipantConnection(anyLong(), eq(player))).thenReturn(true);
        doReturn(true).when(session).isGameplayParticipant(player);
        when(recovery.death(eq(player), eq(session), any(), any(), any()))
                .thenReturn(java.util.concurrent.CompletableFuture.completedFuture(true));
        session.recoverRespawn(player, true);
        verify(session.cardViews).forget(id);
        var condition = ArgumentCaptor.forClass(java.util.function.BooleanSupplier.class);
        verify(recovery).death(eq(player), eq(session), condition.capture(), any(), any());
        assertTrue(condition.getValue().getAsBoolean());
        doReturn(GameStageEnum.END).when(session).stage();
        assertFalse(condition.getValue().getAsBoolean());
    }
}
