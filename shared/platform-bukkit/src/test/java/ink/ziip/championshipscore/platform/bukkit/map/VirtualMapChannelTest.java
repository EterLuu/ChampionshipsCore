package ink.ziip.championshipscore.platform.bukkit.map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class VirtualMapChannelTest {
    private final List<PacketMapSender.Patch> sent = new ArrayList<>();
    private final List<List<DecorationSpec>> icons = new ArrayList<>();
    private final PacketMapSender sender =
            (p, id, scale, d, patch) -> {
                assertTrue(id >= 1200000 && id < 2000000);
                assertEquals(2, scale);
                sent.add(patch);
                icons.add(d);
            };

    private static Player viewer() {
        var p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        return p;
    }

    @Test
    void fullDeltaCursorIdleAndReconnect() {
        var p = viewer();
        try (var map = new VirtualMapChannel(2, sender)) {
            byte[] pixels = new byte[16384];
            pixels[0] = 42;
            map.updatePixels(pixels);
            map.push(p, List.of());
            var initial = sent.getFirst();
            assertEquals(128, initial.columns());
            assertEquals(128, initial.rows());
            assertArrayEquals(pixels, initial.pixels());
            pixels[3 * 128 + 5] = 5;
            pixels[4 * 128 + 7] = 7;
            map.updatePixels(pixels);
            map.updatePixels(pixels);
            map.push(p, List.of());
            var patch = sent.getLast();
            assertEquals(5, patch.x());
            assertEquals(3, patch.z());
            assertEquals(3, patch.columns());
            assertEquals(2, patch.rows());
            assertArrayEquals(new byte[] {5, 0, 0, 0, 0, 7}, patch.pixels());
            assertEquals(0, initial.pixels()[3 * 128 + 5]);
            var cursors = new ArrayList<DecorationSpec>();
            cursors.add(new DecorationSpec("frame", (byte) 2, (byte) 4, (byte) 0, null));
            map.push(p, cursors);
            map.push(p, List.copyOf(cursors));
            assertEquals(3, sent.size());
            assertEquals(0, sent.getLast().columns());
            assertEquals(0, sent.getLast().pixels().length);
            cursors.clear();
            map.push(p, cursors);
            assertEquals(4, sent.size());
            assertEquals(1, icons.get(2).size());
            map.forget(p.getUniqueId());
            map.push(p, List.of());
            assertEquals(5, sent.size());
            assertArrayEquals(pixels, sent.getLast().pixels());
        }
    }

    @Test
    void skippedRevisionNeedsFullFrameAndNewViewerNeverReceivesPatch() {
        var p = viewer();
        var q = viewer();
        try (var map = new VirtualMapChannel(2, sender)) {
            byte[] bytes = new byte[16384];
            assertThrows(IllegalArgumentException.class, () -> map.updatePixels(new byte[12]));
            map.push(p, List.of());
            bytes[0] = 1;
            map.updatePixels(bytes);
            map.push(q, List.of());
            bytes[16383] = 1;
            map.updatePixels(bytes);
            map.push(p, List.of());
            map.push(q, List.of());
            map.reset();
            map.push(q, List.of());
            assertEquals(
                    List.of(16384, 16384, 16384, 1, 16384),
                    sent.stream().map(s -> s.pixels().length).toList());
        }
    }

    @Test
    void failedSendIsRetriedAndClosedMapsStaySilent() {
        var p = viewer();
        var map =
                new VirtualMapChannel(
                        2,
                        (v, id, s, d, patch) -> {
                            sent.add(patch);
                            if (sent.size() == 1) throw new IllegalStateException();
                        });
        assertThrows(IllegalStateException.class, () -> map.push(p, List.of()));
        map.push(p, List.of());
        map.close();
        map.reset();
        map.push(p, List.of());
        assertEquals(2, sent.size());
        assertSame(sent.getFirst(), sent.getLast());
    }
}
