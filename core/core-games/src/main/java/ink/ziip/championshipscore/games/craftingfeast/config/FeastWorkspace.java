package ink.ziip.championshipscore.games.craftingfeast.config;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastSupply;

import org.bukkit.Material;
import org.bukkit.util.Vector;

import java.util.*;

/** Check every location against copy zero and reserve each workspace block once. */
final class FeastWorkspace {
    private static final Set<Material> WORKSTATIONS =
            Set.of(
                    Material.CRAFTING_TABLE,
                    Material.FURNACE,
                    Material.SMOKER,
                    Material.BLAST_FURNACE,
                    Material.STONECUTTER,
                    Material.CHEST,
                    Material.BARREL);
    private final String world;
    private final MapSettings settings;
    private final BlockBox bounds;
    private final Set<Vector> occupied = new HashSet<>();
    private final Set<Vector> chairs = new HashSet<>();

    FeastWorkspace(MapSettings settings, Vector origin, Vector size, String world) {
        this.world = world;
        this.settings = settings;
        bounds =
                origin == null
                                || size == null
                                || size.getX() < 1
                                || size.getY() < 1
                                || size.getZ() < 1
                        ? null
                        : new BlockBox(
                                origin, origin.clone().add(size).subtract(new Vector(1, 1, 1)));
        if (origin == null) settings.reject("replication.origin");
        if (size == null || origin != null && bounds == null) settings.reject("replication.size");
    }

    void point(String key, ConfiguredLocation point) {
        if (point == null
                || !world.isBlank() && point.world() != null && !world.equals(point.world())
                || bounds != null && !bounds.contains(point.toVector())) settings.reject(key);
    }

    private static Vector blockPosition(Vector point) {
        return new Vector(point.getBlockX(), point.getBlockY(), point.getBlockZ());
    }

    void seats(String path, List<ConfiguredLocation> seats) {
        for (int i = 0; i < seats.size(); i++) {
            String key = path + "[" + i + "]";
            var seat = seats.get(i);
            point(key, seat);
            if (!chairs.add(blockPosition(seat.toVector()))) settings.reject(key);
        }
    }

    void queue(List<ConfiguredLocation> queue, ConfiguredLocation counter) {
        for (int i = 0; i < queue.size(); i++) {
            String key = "queue[" + i + "]";
            var waiting = queue.get(i);
            point(key, waiting);
            var pos = waiting.toVector();
            if (counter != null && pos.distanceSquared(counter.toVector()) < 2.25)
                settings.reject(key);
            for (int j = 0; j < i; j++)
                if (pos.distanceSquared(queue.get(j).toVector()) < 2.25) settings.reject(key);
        }
    }

    void block(MapSettings row, String path, Vector position) {
        if (!occupied.add(blockPosition(position)) || bounds != null && !bounds.contains(position))
            row.reject(path);
    }

    Map<Material, List<Vector>> blocks(String path) {
        if (!settings.has(path)) return Map.of();
        var section = settings.section(path);
        var result = new LinkedHashMap<Material, List<Vector>>();
        for (String key : section.keys()) {
            var material = Material.matchMaterial(key);
            var points = new ArrayList<Vector>();
            for (var row : section.rows(key)) {
                var point = row.vector("");
                if (point == null) continue;
                block(row, "", point);
                points.add(point);
            }
            if (points.isEmpty()
                    || material == null
                    || !material.isBlock()
                    || material.isAir()
                    || path.equals("workstations") && !WORKSTATIONS.contains(material))
                section.reject(key);
            else result.put(material, List.copyOf(points));
        }
        return Collections.unmodifiableMap(result);
    }

    List<FeastSupply> supplies() {
        if (!settings.has("supplies")) return List.of();
        var supplies = settings.section("supplies");
        var result = new ArrayList<FeastSupply>();
        for (String key : supplies.keys()) {
            var supply = supplies.section(key);
            var items = supply.section("items");
            var materials = new LinkedHashMap<Material, Integer>();
            for (String item : items.keys()) {
                var material = Material.matchMaterial(item);
                var amount = items.integer(item);
                if (material == null
                        || amount == null
                        || !material.isItem()
                        || material.isAir()
                        || amount < 1
                        || amount > material.getMaxStackSize()) items.reject(item);
                else materials.put(material, amount);
            }
            if (materials.isEmpty() || materials.size() > 27) supply.reject("items");
            var point = supply.point("location");
            var name = supply.has("name") ? supply.text("name") : key;
            if (name == null || name.isBlank()) supply.reject("name");
            if (point == null || materials.isEmpty()) continue;
            if (point.world() != null && !world.isBlank() && !world.equals(point.world()))
                supply.reject("location");
            block(supply, "location", point.toVector());
            var barrel = supply.read("", raw -> new FeastSupply(name, point, materials));
            if (barrel != null) result.add(barrel);
        }
        return List.copyOf(result);
    }
}
