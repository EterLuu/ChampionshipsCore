package ink.ziip.championshipscore.platform.bukkit.player;

import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;

import org.bukkit.entity.Player;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SpectatorSnapshotTest {
    public interface CurrentApi {
        boolean isMarkedInvulnerable();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void dimensionTransferImmunityIsNotPermanentProtection(boolean marked) {
        var player = mock(Player.class, withSettings().extraInterfaces(CurrentApi.class));
        when(player.isInvulnerable()).thenReturn(true);
        when(((CurrentApi) player).isMarkedInvulnerable()).thenReturn(marked);
        var snapshot = SpectatorSnapshot.capture(player, new ServerTickClock(() -> 42L));
        snapshot.restoreFlags(player);
        verify(player).setInvulnerable(marked);
    }
}
