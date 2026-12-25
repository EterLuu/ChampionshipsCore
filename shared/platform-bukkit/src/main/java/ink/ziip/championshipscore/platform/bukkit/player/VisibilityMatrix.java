package ink.ziip.championshipscore.platform.bukkit.player;

import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server;
import com.github.retrooper.packetevents.wrapper.play.server.*;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

/** One row per viewing connection. Entity IDs are replaced on respawn and reconnect. */
final class VisibilityMatrix {
    private final Map<UUID, Set<Integer>> hidden = new ConcurrentHashMap<>();

    boolean change(UUID viewer, int target, boolean visible) {
        if (!visible)
            return hidden.computeIfAbsent(viewer, ignored -> ConcurrentHashMap.newKeySet())
                    .add(target);
        var row = hidden.get(viewer);
        return row != null && row.remove(target);
    }

    boolean hidden(UUID viewer, int target) {
        var row = hidden.get(viewer);
        return row != null && row.contains(target);
    }

    void disconnect(UUID id, int entityId) {
        hidden.remove(id);
        hidden.values().forEach(row -> row.remove(entityId));
    }

    void replace(int oldId, int newId) {
        for (var row : hidden.values()) if (row.remove(oldId)) row.add(newId);
    }

    Set<Integer> targets(UUID viewer) {
        return Set.copyOf(hidden.getOrDefault(viewer, Set.of()));
    }

    boolean filtering(UUID viewer) {
        var row = hidden.get(viewer);
        return row != null && !row.isEmpty();
    }

    static boolean suppress(Server type, PacketSendEvent event, IntPredicate blocked) {
        int id =
                switch (type) {
                    case SPAWN_ENTITY -> new WrapperPlayServerSpawnEntity(event).getEntityId();
                    case ENTITY_RELATIVE_MOVE ->
                            new WrapperPlayServerEntityRelativeMove(event).getEntityId();
                    case ENTITY_RELATIVE_MOVE_AND_ROTATION ->
                            new WrapperPlayServerEntityRelativeMoveAndRotation(event).getEntityId();
                    case ENTITY_ROTATION ->
                            new WrapperPlayServerEntityRotation(event).getEntityId();
                    case ENTITY_TELEPORT ->
                            new WrapperPlayServerEntityTeleport(event).getEntityId();
                    case ENTITY_POSITION_SYNC ->
                            new WrapperPlayServerEntityPositionSync(event).getId();
                    case ENTITY_HEAD_LOOK ->
                            new WrapperPlayServerEntityHeadLook(event).getEntityId();
                    case ENTITY_VELOCITY ->
                            new WrapperPlayServerEntityVelocity(event).getEntityId();
                    case ENTITY_EQUIPMENT ->
                            new WrapperPlayServerEntityEquipment(event).getEntityId();
                    case ENTITY_ANIMATION ->
                            new WrapperPlayServerEntityAnimation(event).getEntityId();
                    case SWING_ANIMATION ->
                            new WrapperPlayServerSwingAnimation(event).getEntityId();
                    case ENTITY_EFFECT -> new WrapperPlayServerEntityEffect(event).getEntityId();
                    case REMOVE_ENTITY_EFFECT ->
                            new WrapperPlayServerRemoveEntityEffect(event).getEntityId();
                    case ENTITY_STATUS -> new WrapperPlayServerEntityStatus(event).getEntityId();
                    case ENTITY_SOUND_EFFECT ->
                            new WrapperPlayServerEntitySoundEffect(event).getEntityId();
                    case UPDATE_ATTRIBUTES ->
                            new WrapperPlayServerUpdateAttributes(event).getEntityId();
                    case HURT_ANIMATION -> new WrapperPlayServerHurtAnimation(event).getEntityId();
                    case DAMAGE_EVENT -> new WrapperPlayServerDamageEvent(event).getEntityId();
                    case COLLECT_ITEM ->
                            new WrapperPlayServerCollectItem(event).getCollectorEntityId();
                    case SET_PASSENGERS -> {
                        var packet = new WrapperPlayServerSetPassengers(event);
                        int[] passengers = packet.getPassengers();
                        int[] visible =
                                Arrays.stream(passengers)
                                        .filter(passenger -> !blocked.test(passenger))
                                        .toArray();
                        if (visible.length != passengers.length) packet.setPassengers(visible);
                        yield packet.getEntityId();
                    }
                    default -> -1;
                };
        return id != -1 && blocked.test(id);
    }
}
