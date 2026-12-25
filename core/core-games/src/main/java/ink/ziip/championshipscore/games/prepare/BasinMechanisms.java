package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.*;

/** Only map-authored display rigs and spawn markers belong to a generated basin. */
final class BasinMechanisms {
    private BasinMechanisms() {}

    static boolean allowed(EntityType type, boolean persistent, Set<String> tags) {
        if (!persistent) return false;
        return switch (type) {
            case MARKER, BLOCK_DISPLAY, ITEM_DISPLAY, TEXT_DISPLAY, INTERACTION ->
                    tags.stream()
                            .anyMatch(
                                    tag ->
                                            tag.equals("elevator")
                                                    || tag.startsWith("elevator.")
                                                    || tag.startsWith("trap.quicksand.")
                                                    || tag.equals("item_spawner")
                                                    || tag.equals("meteor_spawner")
                                                    || tag.equals("furniture.lost_artifact"));
            default -> false;
        };
    }

    static Location translate(Location position, Vector source, Vector target) {
        return position.clone().subtract(source).add(target);
    }

    // Chunk#getEntities forces entity data to load even for zero-volume markers.
    private static List<Entity> entities(World world, BoundingBox box) {
        Map<UUID, Entity> entities = new LinkedHashMap<>();
        for (int x = (int) Math.floor(box.getMinX()) >> 4;
                x <= ((int) Math.ceil(box.getMaxX()) - 1) >> 4;
                x++)
            for (int z = (int) Math.floor(box.getMinZ()) >> 4;
                    z <= ((int) Math.ceil(box.getMaxZ()) - 1) >> 4;
                    z++)
                for (Entity e : world.getChunkAt(x, z).getEntities())
                    if (box.contains(e.getLocation().toVector())
                            && allowed(e.getType(), e.isPersistent(), e.getScoreboardTags()))
                        if (entities.putIfAbsent(e.getUniqueId(), e) != null)
                            throw new IllegalArgumentException("Duplicate mechanism UUID");
        return List.copyOf(entities.values());
    }

    static void clear(World world, BoundingBox box) {
        entities(world, box).forEach(Entity::remove);
    }

    static void replicate(World world, HotyCodyDuskyConfig config) {
        var boxes = config.getCopyBoxes();
        var origin = boxes.getFirst().getMin();
        var source = entities(world, boxes.getFirst());
        for (int i = 1; i < boxes.size(); i++) {
            var box = boxes.get(i);
            clear(world, box);
            Map<UUID, Entity> copies = new HashMap<>();
            for (Entity original : source) {
                var at = translate(original.getLocation(), origin, box.getMin());
                // Paper's native unspawned copy preserves display, interaction and marker NBT.
                // Rebuild links separately so passengers are never recursively spawned twice.
                Entity copy = original.copy();
                if (!copy.getPassengers().isEmpty()) copy.eject();
                if (copy.getUniqueId().equals(original.getUniqueId()) || !copy.spawnAt(at))
                    throw new IllegalStateException("Cannot copy " + original.getUniqueId());
                copy.setRotation(at.getYaw(), at.getPitch());
                copies.put(original.getUniqueId(), copy);
            }
            for (Entity original : source) {
                Entity vehicle = copies.get(original.getUniqueId());
                for (Entity passenger : original.getPassengers()) {
                    Entity child = copies.get(passenger.getUniqueId());
                    if (child != null && !vehicle.addPassenger(child))
                        throw new IllegalStateException(
                                "Cannot restore passenger " + child.getUniqueId());
                }
            }
        }
    }

    private record Signature(
            EntityType type,
            Set<String> tags,
            long x,
            long y,
            long z,
            List<Signature> passengers) {}

    private static Signature signature(Entity e, BoundingBox box) {
        var pos = e.getLocation().toVector().subtract(box.getMin());
        return new Signature(
                e.getType(),
                new TreeSet<>(e.getScoreboardTags()),
                Math.round(pos.getX() * 10000),
                Math.round(pos.getY() * 10000),
                Math.round(pos.getZ() * 10000),
                e.getPassengers().stream()
                        .filter(p -> allowed(p.getType(), p.isPersistent(), p.getScoreboardTags()))
                        .map(p -> signature(p, box))
                        .toList());
    }

    private static Map<Signature, Integer> inventory(World world, BoundingBox box, Set<UUID> seen) {
        Map<Signature, Integer> result = new HashMap<>();
        for (var e : entities(world, box)) {
            if (!seen.add(e.getUniqueId()))
                throw new IllegalArgumentException("Repeated mechanism UUID");
            result.merge(signature(e, box), 1, Integer::sum);
        }
        return result;
    }

    static String digest(World world, HotyCodyDuskyConfig config) {
        var hash = com.google.common.hash.Hashing.sha256().newHasher();
        inventory(world, config.getCopyBoxes().getFirst(), new HashSet<>()).entrySet().stream()
                .map(Object::toString)
                .sorted()
                .forEach(row -> hash.putInt(row.length()).putUnencodedChars(row));
        return hash.hash().toString();
    }

    static int verify(World world, HotyCodyDuskyConfig config) {
        var boxes = config.getCopyBoxes();
        var seen = new java.util.HashSet<UUID>();
        var source = inventory(world, boxes.getFirst(), seen);
        for (int i = 1; i < boxes.size(); i++)
            if (!source.equals(inventory(world, boxes.get(i), seen)))
                throw new IllegalArgumentException("HCD mechanism mismatch in arena " + (i + 1));
        return source.values().stream().mapToInt(Integer::intValue).sum();
    }
}
