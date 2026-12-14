package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.template.AnvilNbtCodec.Compound;
import ink.ziip.championshipscore.core.world.template.AnvilNbtCodec.Sequence;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

public final class AnvilGridComposer {
    public static final int GRID_STRIDE_REGIONS = 8;
    public static final int GRID_COLUMNS = 3;
    static final Pattern FILE = Pattern.compile("r[.](-?[0-9]+)[.](-?[0-9]+)[.]mca");

    private AnvilGridComposer() {}

    public record RegionCoord(int x, int z) {}

    public static RegionCoord gridCellOrigin(int cellIndex) {
        if (cellIndex < 0) throw new IllegalArgumentException("Negative cell");
        return new RegionCoord(
                cellIndex % GRID_COLUMNS * GRID_STRIDE_REGIONS,
                Math.multiplyExact(cellIndex / GRID_COLUMNS, GRID_STRIDE_REGIONS));
    }

    public record CellSpec(
            int cellIndex,
            Path templateWorldDir,
            int baseRegionX,
            int baseRegionZ,
            int targetRegionX,
            int targetRegionZ) {
        public CellSpec {
            if (cellIndex < 0) throw new IllegalArgumentException("Negative cell");
            Objects.requireNonNull(templateWorldDir);
        }

        public int deltaRegionX() {
            return Math.subtractExact(targetRegionX, baseRegionX);
        }

        public int deltaRegionZ() {
            return Math.subtractExact(targetRegionZ, baseRegionZ);
        }

        public int deltaChunkX() {
            return Math.multiplyExact(deltaRegionX(), 32);
        }

        public int deltaChunkZ() {
            return Math.multiplyExact(deltaRegionZ(), 32);
        }

        public int deltaBlockX() {
            return Math.multiplyExact(deltaRegionX(), 512);
        }

        public int deltaBlockZ() {
            return Math.multiplyExact(deltaRegionZ(), 512);
        }
    }

    /** Inclusive world chunk coordinates. */
    public record ChunkExclusionBox(int minChunkX, int maxChunkX, int minChunkZ, int maxChunkZ) {
        public ChunkExclusionBox {
            if (minChunkX > maxChunkX || minChunkZ > maxChunkZ)
                throw new IllegalArgumentException("Invalid chunk bounds");
        }

        boolean contains(int x, int z) {
            return x >= minChunkX && x <= maxChunkX && z >= minChunkZ && z <= maxChunkZ;
        }
    }

    private record RegionFile(
            Path file, String prefix, String kind, RegionCoord destination, CellSpec cell) {}

    private static List<RegionFile> scan(List<CellSpec> cells) throws IOException {
        Map<RegionCoord, Integer> owners = new HashMap<>();
        Set<Integer> indices = new HashSet<>();
        List<RegionFile> files = new ArrayList<>();
        for (var cell : cells) {
            if (!indices.add(cell.cellIndex())) throw new IOException("Duplicate cell index");
            Path root = cell.templateWorldDir();
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Missing cell " + root);
            Path dim = TemplateGeometry.dimensionRoot(root);
            String prefix = dim.equals(root) ? "" : root.relativize(dim).toString();
            for (String kind : List.of("region", "entities", "poi")) {
                Path dir = dim.resolve(kind);
                if (Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Invalid Anvil directory");
                try (var paths = Files.newDirectoryStream(dir, "*.mca")) {
                    for (Path path : paths) {
                        var match = FILE.matcher(path.getFileName().toString());
                        if (!match.matches()
                                || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                            throw new IOException("Invalid region " + path);
                        var dest =
                                new RegionCoord(
                                        Math.addExact(
                                                Integer.parseInt(match.group(1)),
                                                cell.deltaRegionX()),
                                        Math.addExact(
                                                Integer.parseInt(match.group(2)),
                                                cell.deltaRegionZ()));
                        Integer previous = owners.putIfAbsent(dest, cell.cellIndex());
                        if (previous != null && previous != cell.cellIndex())
                            throw new IOException("Overlapping region " + dest);
                        files.add(new RegionFile(path, prefix, kind, dest, cell));
                    }
                }
            }
        }
        return files;
    }

    public static void compose(List<CellSpec> cells, Path targetWorldDir, boolean cloneWithLinks)
            throws IOException {
        if (cells.isEmpty()) throw new IllegalArgumentException("No grid cells");
        requireAbsent(targetWorldDir);
        var first = cells.getFirst();
        if (cells.size() == 1 && first.deltaRegionX() == 0 && first.deltaRegionZ() == 0) {
            EphemeralWorldClone.copyTemplate(
                    first.templateWorldDir(), targetWorldDir, cloneWithLinks);
            if (cloneWithLinks) {
                try {
                    EphemeralWorldClone.detachRegions(targetWorldDir);
                } catch (IOException | RuntimeException failure) {
                    EphemeralWorldClone.deleteTree(targetWorldDir);
                    throw failure;
                }
            }
            return;
        }
        build(cells, targetWorldDir, null, List.of());
    }

    /** Copy only selected chunks, preserving their compressed payloads and absolute coordinates. */
    public static void extractRegionBox(
            Path sourceWorldDir,
            Path targetWorldDir,
            int minChunkX,
            int maxChunkX,
            int minChunkZ,
            int maxChunkZ,
            List<ChunkExclusionBox> exclusions)
            throws IOException {
        requireAbsent(targetWorldDir);
        build(
                List.of(new CellSpec(0, sourceWorldDir, 0, 0, 0, 0)),
                targetWorldDir,
                new ChunkExclusionBox(minChunkX, maxChunkX, minChunkZ, maxChunkZ),
                List.copyOf(exclusions));
    }

    private static void requireAbsent(Path path) throws IOException {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS))
            throw new FileAlreadyExistsException(path.toString());
    }

    private static void build(
            List<CellSpec> cells,
            Path target,
            ChunkExclusionBox bounds,
            List<ChunkExclusionBox> exclusions)
            throws IOException {
        var files = scan(cells);
        var first =
                cells.stream().filter(c -> c.cellIndex() == 0).findFirst().orElse(cells.getFirst());
        EphemeralWorldClone.copyMetadata(first.templateWorldDir(), target);
        try {
            for (var file : files) {
                int x = file.destination().x(), z = file.destination().z();
                Path dimDest = file.prefix().isEmpty() ? target : target.resolve(file.prefix());
                Path dest = dimDest.resolve(file.kind()).resolve("r." + x + "." + z + ".mca");
                if (bounds == null) {
                    AnvilRegion.rewrite(
                            file.file(),
                            dest,
                            slot -> true,
                            root -> relocate(root, file.kind(), file.cell()));
                } else {
                    int startX = Math.multiplyExact(x, 32), startZ = Math.multiplyExact(z, 32);
                    if (startX > bounds.maxChunkX
                            || startX + 31 < bounds.minChunkX
                            || startZ > bounds.maxChunkZ
                            || startZ + 31 < bounds.minChunkZ) continue;
                    AnvilRegion.rewrite(
                            file.file(),
                            dest,
                            slot -> {
                                int cx = startX + slot % 32, cz = startZ + slot / 32;
                                return bounds.contains(cx, cz)
                                        && exclusions.stream()
                                                .noneMatch(box -> box.contains(cx, cz));
                            },
                            null);
                }
            }
        } catch (IOException | RuntimeException failure) {
            EphemeralWorldClone.deleteTree(target);
            throw failure;
        }
    }

    private static void relocate(Compound root, String kind, CellSpec cell) {
        switch (kind) {
            case "region" -> {
                root.shift("xPos", cell.deltaChunkX());
                root.shift("zPos", cell.deltaChunkZ());
                for (String key : List.of("block_entities", "block_ticks", "fluid_ticks"))
                    root.each(
                            key,
                            block -> {
                                block.shift("x", cell.deltaBlockX());
                                block.shift("z", cell.deltaBlockZ());
                            });
                if (root.get("structures") instanceof Compound structures) {
                    structures.put("starts", new Compound());
                    structures.put("References", new Compound());
                }
            }
            case "entities" -> {
                if (root.get("Position") instanceof int[] chunk && chunk.length == 2) {
                    chunk[0] = Math.addExact(chunk[0], cell.deltaChunkX());
                    chunk[1] = Math.addExact(chunk[1], cell.deltaChunkZ());
                }
                root.each("Entities", entity -> entity(entity, cell));
            }
            case "poi" -> {
                if (root.get("Sections") instanceof Compound sections)
                    for (Object value : sections.values())
                        if (value instanceof Compound section)
                            section.each("Records", record -> shiftBlock(record.get("pos"), cell));
            }
            default -> throw new IllegalArgumentException(kind);
        }
    }

    private static void shiftBlock(Object value, CellSpec cell) {
        if (value instanceof int[] pos && pos.length == 3) {
            pos[0] = Math.addExact(pos[0], cell.deltaBlockX());
            pos[2] = Math.addExact(pos[2], cell.deltaBlockZ());
        }
    }

    private static void entity(Compound entity, CellSpec cell) {
        for (String key : List.of("Pos", "Paper.Origin"))
            if (entity.get(key) instanceof Sequence(int type, var pos)
                    && type == 6
                    && pos.size() == 3) {
                pos.set(0, (Double) pos.get(0) + cell.deltaBlockX());
                pos.set(2, (Double) pos.get(2) + cell.deltaBlockZ());
            }
        entity.shift("TileX", cell.deltaBlockX());
        entity.shift("TileZ", cell.deltaBlockZ());
        for (String key : List.of("block_pos", "home_pos", "leash"))
            shiftBlock(entity.get(key), cell);
        if (cell.cellIndex() > 0 && entity.get("UUID") instanceof int[] uuid && uuid.length == 4) {
            int salt = 0x9E3779B9 * cell.cellIndex();
            uuid[0] ^= salt;
            uuid[1] ^= Integer.rotateLeft(salt, 7);
            uuid[2] ^= Integer.rotateLeft(salt, 13);
            uuid[3] ^= Integer.rotateLeft(salt, 21);
        }
        entity.each("Passengers", passenger -> entity(passenger, cell));
    }
}
