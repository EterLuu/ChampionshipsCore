package ink.ziip.championshipscore.core.game.instance;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

class CountdownBlockDisappearanceTest {
    @Test
    void overlappingSlotsProjectVirtualBlockChangesWithoutMutatingSharedWorld() {
        RuntimePlugin plugin = mock(RuntimePlugin.class);
        Server server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);

        World world = mock(World.class);
        Block block = mock(Block.class);
        BlockState original = mock(BlockState.class);
        BlockState airCopy = mock(BlockState.class);
        when(world.getBlockAt(10, 64, 20)).thenReturn(block);
        when(block.getState()).thenReturn(original);
        when(original.getType()).thenReturn(Material.GLASS);
        when(original.getWorld()).thenReturn(world);
        when(original.copy()).thenReturn(airCopy);

        UUID racerId = UUID.randomUUID();
        Player racer = mock(Player.class);
        when(racer.getUniqueId()).thenReturn(racerId);
        when(racer.isOnline()).thenReturn(true);
        when(racer.getWorld()).thenReturn(world);
        when(server.getPlayer(racerId)).thenReturn(racer);

        BaseGameConfig config = mock(BaseGameConfig.class);
        when(config.getCountdownBlockDisappearanceMode()).thenReturn("DIRECT");

        var instance = mock(ArenaSlot.class);
        when(instance.getGameConfig()).thenReturn(config);
        when(instance.getCountdownBlockDisappearanceBounds())
                .thenReturn(new Vector[] {new Vector(10, 64, 20), new Vector(10, 64, 20)});
        when(instance.getSpectatorSpawnLocation()).thenReturn(new Location(world, 10, 64, 20));
        when(((SlotLifecycle<?>) instance).sharesOverlappingTrackCoordinates()).thenReturn(true);
        when(instance.getParticipantUniqueIds()).thenReturn(List.of(racerId));
        when(instance.getSpectatorUniqueIds()).thenReturn(Set.of());

        CountdownBlockDisappearance gate = new CountdownBlockDisappearance(plugin, instance);
        gate.start(5);

        verify(block, never()).setType(any(), anyBoolean());
        verify(airCopy).setType(Material.AIR);
        verify(racer).sendBlockChanges(List.of(airCopy));

        gate.restore();

        verify(original, never()).update(anyBoolean(), anyBoolean());
        verify(racer).sendBlockChanges(List.of(original));

        gate.start(5);
        gate.releaseViewer(racer);
        verify(racer, times(2)).sendBlockChanges(List.of(original));
        // The same UUID may reconnect or enter a new slot before the old slot resets.
        gate.restore();
        verify(racer, times(2)).sendBlockChanges(List.of(original));
    }

    @Test
    void participantCleanupRevokesOldFlightBeforeLobbyTransfer() throws Exception {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var movement = new ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority();
        when(plugin.getMovementAuthority()).thenReturn(movement);
        var player = mock(Player.class, RETURNS_DEEP_STUBS);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        movement.grantTemporaryFlightExemption(player, 200);
        var area = mock(ArenaSlot.class);
        ink.ziip.championshipscore.support.TestObjects.set(area, "plugin", plugin);
        new ParticipantRecovery(area).clearForTransfer(player);
        org.junit.jupiter.api.Assertions.assertFalse(
                movement.isExempt(
                        id,
                        ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority
                                .ExemptionKind.FLIGHT));
    }
}
