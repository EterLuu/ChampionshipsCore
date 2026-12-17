package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMapData;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class SliderMapPacketsTest {
    @Test
    void onlyCountsOrdinaryTrafficAndNeverDecodesOrCancels() {
        try (var pe = mockStatic(PacketEvents.class);
                var buf = mockStatic(ByteBufHelper.class);
                var decoders = mockConstruction(WrapperPlayServerMapData.class)) {
            var api = mock(PacketEventsAPI.class, RETURNS_DEEP_STUBS);
            pe.when(PacketEvents::getAPI).thenReturn(api);
            var player = mock(Player.class);
            var user = mock(User.class);
            when(api.getPlayerManager().getUser(player)).thenReturn(user);
            var packets = new SliderMapPackets();
            var event = mock(PacketSendEvent.class);
            Object buffer = new Object();
            when(event.getByteBuf()).thenReturn(buffer);
            when(event.getPacketType()).thenReturn(PacketType.Play.Server.MAP_DATA);
            when(event.getUser()).thenReturn(user);
            buf.when(() -> ByteBufHelper.writerIndex(buffer)).thenReturn(16390);
            packets.onPacketSend(event);
            assertEquals(16393, packets.drainBytes());
            var tile = new byte[16384];
            assertTrue(packets.push(player, 1100000, tile));
            when(event.isCancelled()).thenReturn(true);
            packets.onPacketSend(event);
            assertEquals(0, packets.drainBytes());
            verify(event, never()).setCancelled(anyBoolean());
            assertEquals(1, decoders.constructed().size());
            packets.close();
        }
    }
}
