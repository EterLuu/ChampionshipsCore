package ink.ziip.championshipscore.platform.bukkit.map;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.item.mapdecoration.MapDecorationTypes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMapData;

import org.bukkit.entity.Player;

import java.util.List;
import java.util.Objects;

@FunctionalInterface
public interface PacketMapSender {
    /** Pixel bytes are immutable after publication, including while Netty encodes them. */
    record Patch(int columns, int rows, int x, int z, byte[] pixels) {}

    Patch CURSORS = new Patch(0, 0, 0, 0, new byte[0]);

    void send(Player viewer, int mapId, byte scale, List<DecorationSpec> decorations, Patch patch);

    PacketMapSender PACKET_EVENTS =
            (viewer, id, scale, decorations, patch) -> {
                var icons =
                        decorations.stream()
                                .map(
                                        d ->
                                                new WrapperPlayServerMapData.MapDecoration(
                                                        Objects.requireNonNullElse(
                                                                MapDecorationTypes.getByName(
                                                                        "minecraft:" + d.type()),
                                                                MapDecorationTypes.BANNER_WHITE),
                                                        d.x(),
                                                        d.z(),
                                                        d.direction(),
                                                        d.name()))
                                .toList();
                var packet =
                        patch.columns() == 0
                                ? new WrapperPlayServerMapData(id, scale, true, icons)
                                : new WrapperPlayServerMapData(
                                        id,
                                        scale,
                                        false,
                                        true,
                                        icons,
                                        patch.columns(),
                                        patch.rows(),
                                        patch.x(),
                                        patch.z(),
                                        patch.pixels());
                PacketEvents.getAPI().getPlayerManager().sendPacketSilently(viewer, packet);
            };
}
