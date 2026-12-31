package ink.ziip.championshipscore.games.laser.presentation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class LaserHitFeedbackTest {
    @Test
    void bulletsRefreshHalfFrostAndFadeToTheRealValueInTwentyTicks() {
        var player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        when(player.getEntityId()).thenReturn(23);
        when(player.getMaxFreezeTicks()).thenReturn(140);
        var levels = new ArrayList<Integer>();
        try (var pe = mockStatic(PacketEvents.class);
                var packets =
                        mockConstruction(
                                WrapperPlayServerEntityMetadata.class,
                                (packet, context) -> {
                                    assertEquals(23, context.arguments().getFirst());
                                    var data =
                                            (EntityData<?>)
                                                    ((List<?>) context.arguments().get(1))
                                                            .getFirst();
                                    assertEquals(7, data.getIndex());
                                    levels.add((Integer) data.getValue());
                                })) {
            var api = mock(PacketEventsAPI.class, RETURNS_DEEP_STUBS);
            pe.when(PacketEvents::getAPI).thenReturn(api);
            when(api.getSettings().getResourceProvider())
                    .thenReturn(PacketEvents.class.getClassLoader()::getResourceAsStream);
            var feedback = new LaserHitFeedback();
            feedback.hit(player, true);
            for (int i = 0; i < 10; i++) feedback.tick();
            assertEquals(70, levels.getFirst());
            assertEquals(35, levels.getLast());
            feedback.hit(player, true);
            assertEquals(70, levels.getLast());
            for (int i = 0; i < 21; i++) feedback.tick();
            assertEquals(32, levels.size());
            for (int i = 12; i < levels.size(); i++) assertTrue(levels.get(i) < levels.get(i - 1));
            assertEquals(0, levels.getLast());
            feedback.hit(player, true);
            when(player.getFreezeTicks()).thenReturn(12);
            feedback.clear();
            feedback.tick();
            assertEquals(34, levels.size());
            assertEquals(12, levels.getLast());
            for (var packet : packets.constructed())
                verify(api.getPlayerManager()).sendPacket(player, packet);
            verify(player, never()).playHurtAnimation(anyFloat());
            verify(player, never()).setFreezeTicks(anyInt());
        }
    }
}
