package ink.ziip.championshipscore.platform.bukkit.world.generation;

import static org.mockito.Mockito.*;

import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.List;

class NearbyParticlesTest {
    @Test
    void capturesOneLocalAudienceForAllSamplesAndSkipsEmptyEffects() {
        World world = mock(World.class);
        Player near = mock(Player.class), far = mock(Player.class);
        when(near.getX()).thenReturn(48D);
        when(far.getY()).thenReturn(49D);
        when(world.getPlayers()).thenReturn(List.of(near, far));
        var audience = new NearbyParticles(world, 0, 0, 0);
        for (int i = 0; i < 16; i++) audience.emit(Particle.FLAME, 1, 1, 0, 0, 0, 0);
        verify(world).getPlayers();
        verify(world, times(16))
                .spawnParticle(
                        Particle.FLAME,
                        List.of(near),
                        null,
                        0D,
                        1D,
                        0D,
                        1,
                        0D,
                        0D,
                        0D,
                        0D,
                        null,
                        false);
        new NearbyParticles(world, 0, 0, 100).emit(Particle.FLAME, 1, 1, 0, 0, 0, 0);
        verify(world, times(2)).getPlayers();
        verifyNoMoreInteractions(world);
        verify(near, never()).getLocation();
    }
}
