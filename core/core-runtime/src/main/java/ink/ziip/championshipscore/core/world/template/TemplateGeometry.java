package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.world.template.AnvilGridComposer.ChunkExclusionBox;
import ink.ziip.championshipscore.core.world.template.MapTemplateManifest.Bounds;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class TemplateGeometry {
    private TemplateGeometry() {}

    public static World.Environment environment(GameTypeEnum game) {
        return game == GameTypeEnum.DragonEggCarnival
                ? World.Environment.THE_END
                : World.Environment.NORMAL;
    }

    public static Bounds bounds(GameTypeEnum game, YamlConfiguration source) {
        // The offline splitter still needs the original world binding after measuring this map.
        var yaml = new YamlConfiguration();
        copySection(source, yaml);
        TemplateConfigNormalizer.normalizeMapYaml(game, yaml, null);
        List<Vector> points = new ArrayList<>();
        for (String key : yaml.getKeys(true)) {
            if (key.endsWith("pos1")
                    || key.endsWith("pos2")
                    || key.endsWith("spawn-point")
                    || key.equals("bounds.min")
                    || key.equals("bounds.max")
                    || key.equals("spawns.spectator")
                    || key.equals("spawns.introduction")
                    || key.equals("replication.spawn")) {
                Object value = yaml.get(key);
                if (value != null) points.add(point(value));
            } else if (key.endsWith("spawn-points") || key.contains("spawn-points.")) {
                for (Object value : yaml.getList(key, List.of())) points.add(point(value));
            }
        }
        Object origin = yaml.get("replication.origin");
        Object step = yaml.get("replication.step");
        Object size = yaml.get("replication.size");
        int count = yaml.getInt("replication.count", 1);
        for (Object explicit : yaml.getList("replication.origins", List.of()))
            addCopies(points, explicit, null, size, 1);
        for (var box : yaml.getMapList("replication.bounds"))
            for (String corner : List.of("min", "max", "pos1", "pos2"))
                if (box.containsKey(corner)) points.add(point(box.get(corner)));
        if (game == GameTypeEnum.TNTRun && count > 0 && size != null) {
            if (origin == null) origin = legacyTntOrigin();
            if (step == null) step = legacyTntStep();
        }
        if (game == GameTypeEnum.BuildMart) {
            addCopies(points, yaml.get("replication.source-origin"), null, size, 1);
        }
        if (game == GameTypeEnum.FrostbiteFrenzy || game == GameTypeEnum.LaserShowdown) {
            if (origin != null && step != null && size != null) count = 2;
            else if (game == GameTypeEnum.FrostbiteFrenzy && yaml.isSet("bounds.max")) {
                int spacing = yaml.getInt("replication.spacing", 256);
                points.add(point(yaml.get("bounds.max")).add(new Vector(spacing, 0, spacing)));
            }
        }
        addCopies(points, origin, step, size, count);
        if (points.isEmpty()) return null;
        Vector min = points.getFirst(), max = min;
        for (Vector v : points) {
            min = Vector.getMinimum(min, v);
            max = Vector.getMaximum(max, v);
        }
        return new Bounds(
                min.getBlockX(),
                min.getBlockY(),
                min.getBlockZ(),
                max.getBlockX(),
                max.getBlockY(),
                max.getBlockZ());
    }

    // The offline splitter and the game must agree on the pre-copy-layout TNT Run grid.
    public static Vector legacyTntOrigin() {
        return new Vector(0, 100, 0);
    }

    public static Vector legacyTntStep() {
        return new Vector(1000, 0, 0);
    }

    private static void addCopies(
            List<Vector> points, Object origin, Object step, Object size, int count) {
        if (origin == null) return;
        Vector first = point(origin), last = first.clone();
        if (step != null) last.add(point(step).multiply(Math.max(0, count - 1)));
        points.add(first);
        points.add(last);
        if (size != null) {
            Vector extent = point(size).subtract(new Vector(1, 1, 1));
            points.add(first.clone().add(extent));
            points.add(last.clone().add(extent));
        }
    }

    private static void copySection(ConfigurationSection source, ConfigurationSection target) {
        for (var entry : source.getValues(false).entrySet()) {
            if (entry.getValue() instanceof ConfigurationSection child)
                copySection(child, target.createSection(entry.getKey()));
            else target.set(entry.getKey(), entry.getValue());
        }
    }

    private static Vector point(Object raw) {
        if (raw instanceof String text && text.split(":", -1).length >= 5)
            return ConfiguredLocation.read(text).toVector();
        return VectorConfig.read(raw);
    }

    static ChunkExclusionBox chunks(Bounds bounds, int margin) {
        return new ChunkExclusionBox(
                Math.floorDiv(bounds.minX(), 16) - margin,
                Math.floorDiv(bounds.maxX(), 16) + margin,
                Math.floorDiv(bounds.minZ(), 16) - margin,
                Math.floorDiv(bounds.maxZ(), 16) + margin);
    }

    static boolean intersects(ChunkExclusionBox a, ChunkExclusionBox b) {
        return a.minChunkX() <= b.maxChunkX()
                && b.minChunkX() <= a.maxChunkX()
                && a.minChunkZ() <= b.maxChunkZ()
                && b.minChunkZ() <= a.maxChunkZ();
    }

    public record Regions(int baseX, int baseZ, int count) {}

    public static Regions regions(Path world) throws IOException {
        return regions(world, null, List.of());
    }

    /** Resolves Bukkit/Paper overworld (root), End (DIM1), or Nether (DIM-1) region container. */
    public static Path dimensionRoot(Path world) throws IOException {
        if (Files.isSymbolicLink(world)) throw new IOException("Linked world directory");
        if (Files.isDirectory(world.resolve("region"), LinkOption.NOFOLLOW_LINKS)) return world;
        Path end = world.resolve("DIM1");
        if (Files.isSymbolicLink(end)) throw new IOException("Linked dimension directory");
        if (Files.isDirectory(end.resolve("region"), LinkOption.NOFOLLOW_LINKS)) return end;
        Path nether = world.resolve("DIM-1");
        if (Files.isSymbolicLink(nether)) throw new IOException("Linked dimension directory");
        if (Files.isDirectory(nether.resolve("region"), LinkOption.NOFOLLOW_LINKS)) return nether;
        return world;
    }

    // Dry runs project the same retained chunk slots as extraction, without a staging directory.
    static Regions regions(Path world, ChunkExclusionBox box, List<ChunkExclusionBox> exclusions)
            throws IOException {
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, count = 0;
        boolean nonempty = false;
        Path dir = dimensionRoot(world).resolve("region");
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Missing region directory: " + dir);
        try (var files = Files.newDirectoryStream(dir, "*.mca")) {
            for (var file : files) {
                var match = AnvilGridComposer.FILE.matcher(file.getFileName().toString());
                if (!match.matches() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Invalid region " + file);
                int x = Integer.parseInt(match.group(1)), z = Integer.parseInt(match.group(2));
                if (box != null) {
                    int sx = Math.multiplyExact(x, 32), sz = Math.multiplyExact(z, 32);
                    if (!intersects(box, new ChunkExclusionBox(sx, sx + 31, sz, sz + 31))) continue;
                    if (!AnvilRegion.contains(
                            file,
                            slot -> {
                                int cx = sx + slot % 32, cz = sz + slot / 32;
                                return box.contains(cx, cz)
                                        && exclusions.stream().noneMatch(b -> b.contains(cx, cz));
                            })) continue;
                }
                nonempty |= Files.size(file) > 0;
                minX = Math.min(x, minX);
                minZ = Math.min(z, minZ);
                count++;
            }
        }
        if (!nonempty) throw new IOException("No non-empty .mca regions in " + dir);
        return new Regions(minX, minZ, count);
    }
}
