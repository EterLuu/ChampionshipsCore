package ink.ziip.championshipscore.platform.bukkit.map;

import ink.ziip.championshipscore.platform.bukkit.map.PacketMapSender.Patch;

import org.bukkit.entity.Player;

import java.util.*;

/** One shared framebuffer. Call push on the viewer's entity thread. */
public final class VirtualMapChannel implements AutoCloseable {
    private record Delivery(int revision, List<DecorationSpec> decorations) {}

    private final int mapId;
    private final byte scale;
    private final PacketMapSender sender;
    private final Map<UUID, Delivery> viewers = new HashMap<>();
    private int revision;
    private Patch full = new Patch(128, 128, 0, 0, new byte[16384]);
    private Patch delta;
    private boolean closed;

    public VirtualMapChannel(int scale) {
        this(scale, PacketMapSender.PACKET_EVENTS);
    }

    public VirtualMapChannel(int scale, PacketMapSender sender) {
        this.scale = (byte) scale;
        this.sender = Objects.requireNonNull(sender);
        mapId = VirtualMapIds.acquire();
    }

    public int mapId() {
        return mapId;
    }

    public synchronized void updatePixels(byte[] next) {
        if (next.length != 16384) throw new IllegalArgumentException("Expected 128x128 pixels");
        int left = 128, top = 128, right = -1, bottom = -1;
        for (int i = 0; i < next.length; i++) {
            if (next[i] == full.pixels()[i]) continue;
            int x = i & 127, z = i >>> 7;
            left = Math.min(left, x);
            right = Math.max(right, x);
            top = Math.min(top, z);
            bottom = z;
        }
        if (right < 0) return;
        full = new Patch(128, 128, 0, 0, next.clone());
        int width = right - left + 1, height = bottom - top + 1;
        if (width * height == 16384) delta = full;
        else {
            byte[] bytes = new byte[width * height];
            for (int row = 0; row < height; row++)
                System.arraycopy(next, (top + row) * 128 + left, bytes, row * width, width);
            delta = new Patch(width, height, left, top, bytes);
        }
        revision++;
    }

    public synchronized void push(Player viewer, List<DecorationSpec> decorations) {
        if (closed) return;
        UUID id = viewer.getUniqueId();
        var last = viewers.get(id);
        Patch patch = full;
        if (last != null) {
            if (last.revision() == revision) {
                if (last.decorations().equals(decorations)) return;
                patch = PacketMapSender.CURSORS;
            } else if (last.revision() == revision - 1) patch = delta;
        }
        var delivery = new Delivery(revision, List.copyOf(decorations));
        sender.send(viewer, mapId, scale, delivery.decorations(), patch);
        viewers.put(id, delivery);
    }

    public synchronized void forget(UUID id) {
        viewers.remove(id);
    }

    public synchronized void reset() {
        viewers.clear();
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        reset();
        VirtualMapIds.release(mapId);
    }
}
