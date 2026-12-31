package ink.ziip.championshipscore.platform.bukkit.player;

import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.*;

import net.kyori.adventure.text.Component;

import java.util.*;
import java.util.function.Consumer;

/**
 * Client-only nameplates. The friendly-invisibility team has a single shared prefix, so individual
 * labels use the 26.3 TextDisplay metadata layout, never a world entity.
 */
final class SpectatorNames {
    record Label(Vector3d at, Component text) {}

    private final Map<Integer, Label> shown = new HashMap<>();

    void update(Map<Integer, Label> labels, Consumer<PacketWrapper<?>> send) {
        var stale = new HashSet<>(shown.keySet());
        stale.removeAll(labels.keySet());
        if (!stale.isEmpty()) {
            shown.keySet().removeAll(stale);
            send.accept(
                    new WrapperPlayServerDestroyEntities(
                            stale.stream().mapToInt(Integer::intValue).toArray()));
        }
        labels.forEach(
                (id, label) -> {
                    var previous = shown.put(id, label);
                    if (previous == null) {
                        send.accept(
                                new WrapperPlayServerSpawnEntity(
                                        id,
                                        Optional.of(UUID.randomUUID()),
                                        EntityTypes.TEXT_DISPLAY,
                                        label.at(),
                                        0,
                                        0,
                                        0,
                                        0,
                                        Optional.empty()));
                    } else if (!previous.at().equals(label.at())) {
                        send.accept(
                                new WrapperPlayServerEntityTeleport(id, label.at(), 0, 0, true));
                    }
                    if (previous == null || !previous.text().equals(label.text())) {
                        send.accept(
                                new WrapperPlayServerEntityMetadata(
                                        id,
                                        List.of(
                                                new EntityData<>(10, EntityDataTypes.INT, 4),
                                                new EntityData<>(
                                                        15, EntityDataTypes.BYTE, (byte) 3),
                                                new EntityData<>(
                                                        23,
                                                        EntityDataTypes.ADV_COMPONENT,
                                                        label.text()),
                                                new EntityData<>(
                                                        25, EntityDataTypes.INT, 0x30000000))));
                    }
                });
    }
}
