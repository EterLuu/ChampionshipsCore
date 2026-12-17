package ink.ziip.championshipscore.platform.bukkit.map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.item.mapdecoration.MapDecorationTypes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMapData;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

class PacketMapSenderTest {
    @Test
    void packetEventsReceivesLockedFramesAndZeroColumnDecorations() {
        var old = PacketEvents.getAPI();
        var api =
                mock(
                        PacketEventsAPI.class,
                        withSettings().useConstructor().defaultAnswer(CALLS_REAL_METHODS));
        var players = mock(PlayerManager.class);
        when(api.getPlayerManager()).thenReturn(players);
        when(api.getServerManager()).thenReturn(() -> ServerVersion.V_26_3);
        when(api.getNettyManager())
                .thenReturn(new io.github.retrooper.packetevents.impl.netty.NettyManagerImpl());
        PacketEvents.setAPI(api);
        try (var channel = new VirtualMapChannel(2)) {
            var viewer = mock(Player.class);
            channel.push(viewer, List.of());
            var icons =
                    List.of(new DecorationSpec("banner_red", (byte) 4, (byte) -10, (byte) 8, null));
            channel.push(viewer, icons);
            byte[] data = new byte[16384];
            data[257] = 5;
            channel.updatePixels(data);
            channel.push(viewer, icons);
            var packets = ArgumentCaptor.forClass(WrapperPlayServerMapData.class);
            verify(players, times(3)).sendPacketSilently(eq(viewer), packets.capture());
            var full = packets.getAllValues().getFirst();
            assertTrue(full.isLocked());
            assertEquals(channel.mapId(), full.getMapId());
            assertEquals(2, full.getScale());
            assertEquals(16384, full.getData().length);
            var cursor = packets.getAllValues().get(1);
            assertEquals(0, cursor.getColumns());
            assertNull(cursor.getData());
            assertSame(MapDecorationTypes.BANNER_RED, cursor.getDecorations().getFirst().getType());
            var patch = packets.getValue();
            assertArrayEquals(new byte[] {5}, patch.getData());
            assertEquals(1, patch.getX());
            assertEquals(2, patch.getZ());
        } finally {
            PacketEvents.setAPI(old);
        }
    }
}
