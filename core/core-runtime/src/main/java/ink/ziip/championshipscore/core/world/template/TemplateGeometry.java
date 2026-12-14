package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.world.template.AnvilGridComposer.ChunkExclusionBox;
import ink.ziip.championshipscore.core.world.template.MapTemplateManifest.Bounds;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.World;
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

    public static Bounds bounds(GameTypeEnum game, YamlConfiguration yaml) {
        List<Vector> points = new ArrayList<>();
        for (String key : yaml.getKeys(true)) {
            if (key.endsWith("pos1")
                    || key.endsWith("pos2")
                    || key.endsWith("spawn-point")
                    || key.equals("copy-spawn")) {
                Object value = yaml.get(key);
                if (value != null) points.add(point(value));
            } else if (key.endsWith("spawn-points") || key.contains("spawn-points.")) {
                for (Object value : yaml.getList(key, List.of())) points.add(point(value));
            }
        }
        Object origin = yaml.get("copy-layout.origin");
        Object step = yaml.get("copy-layout.step");
        Object size = yaml.get("copy-size", yaml.get("copy-layout.size"));
        int count = yaml.getInt("copies", yaml.getInt("copy-count", 1));
        if (game == GameTypeEnum.TNTRun && count > 0 && size != null) {
            if (origin == null) origin = legacyTntOrigin();
            if (step == null) step = legacyTntStep();
        }
        if (game == GameTypeEnum.BuildMart) {
            size = yaml.get("copy-layout.base-size");
            addCopies(points, yaml.get("copy-layout.source-origin"), null, size, 1);
            origin = yaml.get("copy-layout.generated-origin");
            count = yaml.getInt("base-count", 1);
        }
        // The diagonal of a generated two-by-two layout spans one step on each axis.
        if ((game == GameTypeEnum.FrostbiteFrenzy || game == GameTypeEnum.LaserShowdown)
                && yaml.getBoolean("copy-layout.generated")) count = 2;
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

    private static Vector point(Object raw) {
        return raw instanceof Vector v ? v.clone() : ConfiguredLocation.read(raw).toVector();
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
