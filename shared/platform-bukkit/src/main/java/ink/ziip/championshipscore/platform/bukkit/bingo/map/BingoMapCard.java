package ink.ziip.championshipscore.platform.bukkit.bingo.map;

import ink.ziip.championshipscore.platform.bukkit.map.*;

import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Consumer;

/** One projection per team, individual or aggregate. Serialize paints across Folia regions. */
public final class BingoMapCard implements AutoCloseable {
    private final VirtualMapChannel channel;
    private final Consumer<VirtualMapChannel> paint;
    private boolean closed;

    public BingoMapCard(Consumer<VirtualMapChannel> paint, PacketMapSender sender) {
        this.paint = paint;
        channel = new VirtualMapChannel(2, sender);
    }

    public int id() {
        return channel.mapId();
    }

    public synchronized void push(Player player) {
        if (closed) return;
        paint.accept(channel);
        channel.push(player, List.of());
    }

    public void forget(UUID viewer) {
        channel.forget(viewer);
    }

    @Override
    public synchronized void close() {
        closed = true;
        channel.close();
    }
}
