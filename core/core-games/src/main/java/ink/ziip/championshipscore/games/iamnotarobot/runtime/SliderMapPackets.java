package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.*;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;

import ink.ziip.championshipscore.platform.bukkit.map.PacketMapSender;

import org.bukkit.entity.Player;

import java.util.List;

/** Silent tile sends are budgeted separately by SliderDelivery. */
final class SliderMapPackets extends PacketListenerAbstract {
    private final java.util.concurrent.atomic.LongAdder ordinaryBytes =
            new java.util.concurrent.atomic.LongAdder();

    long drainBytes() {
        return ordinaryBytes.sumThenReset();
    }

    SliderMapPackets() {
        super(PacketListenerPriority.HIGHEST);
        PacketEvents.getAPI().getEventManager().registerListener(this);
    }

    boolean push(Player viewer, int id, byte[] pixels) {
        var manager = PacketEvents.getAPI().getPlayerManager();
        if (manager.getUser(viewer) == null) return false;
        PacketMapSender.PACKET_EVENTS.send(
                viewer, id, (byte) 0, List.of(), new PacketMapSender.Patch(128, 128, 0, 0, pixels));
        return true;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (!event.isCancelled())
            ordinaryBytes.add(ByteBufHelper.writerIndex(event.getByteBuf()) + 3);
    }

    void close() {
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
    }
}
