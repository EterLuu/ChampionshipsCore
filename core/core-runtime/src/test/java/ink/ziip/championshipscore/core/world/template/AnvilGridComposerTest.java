package ink.ziip.championshipscore.core.world.template;

import static ink.ziip.championshipscore.core.world.template.AnvilGridComposer.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.world.template.AnvilNbtCodec.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

class AnvilGridComposerTest {
    @TempDir Path root;
    Path source, target;

    @BeforeEach
    void prepare() throws Exception {
        source = Files.createDirectory(root.resolve("template"));
        target = root.resolve("grid");
        Files.writeString(source.resolve("level.dat"), "level");
        Files.writeString(Files.createDirectory(source.resolve("data")).resolve("test"), "ok");
        Files.writeString(source.resolve("uid.dat"), "bad");
        Files.createDirectory(source.resolve("playerdata"));
    }

    static Compound tags(Object... pairs) {
        var c = new Compound();
        for (int i = 0; i < pairs.length; i += 2) c.put((String) pairs[i], pairs[i + 1]);
        return c;
    }

    static Sequence list(Compound value) {
        return new Sequence(10, List.of(value));
    }

    static Compound first(Compound tag, String key) {
        return (Compound) ((Sequence) tag.get(key)).elements().getFirst();
    }

    static Compound entity(int n) {
        var pos = new Sequence(6, List.of(1.5, 65.0, 3.25));
        int[] block = {1, 65, 3};
        return tags(
                "Pos",
                pos,
                "Paper.Origin",
                pos,
                "TileX",
                1,
                "TileZ",
                3,
                "block_pos",
                block,
                "home_pos",
                block,
                "leash",
                block,
                "UUID",
                new int[] {n, 2, 3, 4});
    }

    void fixtures(int scheme) throws Exception {
        var coords = list(tags("x", 1, "y", 65, "z", 3));
        var sections =
                list(
                        tags(
                                "Y",
                                (byte) -2,
                                "biomes",
                                new long[] {1, 2, Long.MAX_VALUE},
                                "light",
                                new byte[5000],
                                "s",
                                (short) 5,
                                "f",
                                1.25f));
        var chunk =
                tags(
                        "xPos",
                        1,
                        "zPos",
                        2,
                        "sections",
                        sections,
                        "block_entities",
                        coords,
                        "block_ticks",
                        coords,
                        "fluid_ticks",
                        coords,
                        "structures",
                        tags("starts", tags("a", 1), "References", tags("b", 2)),
                        "Heightmaps",
                        tags("a", new long[] {4}),
                        "Status",
                        "full\0\ud83c\udfc1",
                        "LastUpdate",
                        100L,
                        "isLightOn",
                        (byte) 1,
                        "PostProcessing",
                        new Sequence(0, List.of()));
        write("region", chunk, scheme);
        var entity = entity(1);
        entity.put("Passengers", list(entity(5)));
        write("entities", tags("Position", new int[] {1, 2}, "Entities", list(entity)), scheme);
        write(
                "poi",
                tags(
                        "Sections",
                        tags("-1", tags("Records", list(tags("pos", new int[] {1, 65, 3}))))),
                scheme);
    }

    void write(String kind, Compound nbt, int scheme) throws IOException {
        nbt.put("DataVersion", 5023);
        var bytes = new ByteArrayOutputStream();
        try (var out =
                new DataOutputStream(
                        switch (scheme) {
                            case 1 -> new GZIPOutputStream(bytes);
                            case 2 -> new DeflaterOutputStream(bytes);
                            default -> bytes;
                        })) {
            AnvilNbtCodec.write(new Root("", nbt), out);
        }
        Path p = Files.createDirectory(source.resolve(kind)).resolve("r.0.0.mca");
        try (var file = new RandomAccessFile(p.toFile(), "rw")) {
            file.setLength(12 * 4096);
            for (int slot : List.of(65, 66, 67)) {
                int sector = 4 + (slot - 65) * 2;
                file.seek(slot * 4);
                file.writeInt((sector << 8) | 2);
                file.seek(4096 + slot * 4);
                file.writeInt(12345);
                file.seek(sector * 4096);
                file.writeInt(bytes.size() + 1);
                file.writeByte(scheme);
                file.write(bytes.toByteArray());
            }
        }
    }

    Compound read(String kind, String region, int scheme) throws IOException {
        return read(kind, region, scheme, false);
    }

    Compound read(String kind, String region, int scheme, boolean copied) throws IOException {
        try (var file =
                new RandomAccessFile(
                        target.resolve(kind + "/r." + region + ".mca").toFile(), "r")) {
            file.seek(65 * 4);
            int entry = file.readInt();
            assertEquals(copied ? 4 : 2, entry >>> 8);
            file.seek(4096 + 65 * 4);
            assertEquals(12345, file.readInt());
            file.seek((long) (entry >>> 8) * 4096);
            int length = file.readInt();
            assertEquals(copied ? 2 : (length + 4 + 4095) / 4096, entry & 255);
            assertEquals(scheme, file.readUnsignedByte());
            byte[] raw = new byte[length - 1];
            file.readFully(raw);
            var bytes = new ByteArrayInputStream(raw);
            try (InputStream in =
                    switch (scheme) {
                        case 1 -> new GZIPInputStream(bytes);
                        case 2 -> new InflaterInputStream(bytes);
                        default -> bytes;
                    }) {
                var root = AnvilNbtCodec.read(in.readAllBytes());
                assertEquals("", root.name());
                assertEquals(5023, root.data().get("DataVersion"));
                return root.data();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void relocatesPaperChunksAndPassengers(int scheme) throws Exception {
        fixtures(scheme);
        assertEquals(new RegionCoord(8, 8), gridCellOrigin(4));
        compose(
                List.of(new CellSpec(0, source, 0, 0, 0, 0), new CellSpec(1, source, 0, 0, 8, -2)),
                target,
                true);
        assertEquals("ok", Files.readString(target.resolve("data/test")));
        assertFalse(Files.exists(target.resolve("uid.dat")));
        assertFalse(Files.exists(target.resolve("playerdata")));
        var chunk = read("region", "8.-2", scheme);
        assertEquals(257, chunk.get("xPos"));
        assertEquals(-62, chunk.get("zPos"));
        for (String key : List.of("block_entities", "block_ticks", "fluid_ticks")) {
            var block = first(chunk, key);
            assertEquals(4097, block.get("x"));
            assertEquals(-1021, block.get("z"));
            assertEquals(65, block.get("y"));
        }
        var structures = (Compound) chunk.get("structures");
        for (String key : List.of("starts", "References"))
            assertEquals(new Compound(), structures.get(key));
        assertEquals("full\0\ud83c\udfc1", chunk.get("Status"));
        assertEquals(100L, chunk.get("LastUpdate"));
        assertEquals((byte) 1, chunk.get("isLightOn"));
        var section = first(chunk, "sections");
        assertArrayEquals(new byte[5000], (byte[]) section.get("light"));
        assertArrayEquals(new long[] {1, 2, Long.MAX_VALUE}, (long[]) section.get("biomes"));
        assertEquals((short) 5, section.get("s"));
        assertEquals(1.25f, section.get("f"));
        var entities = read("entities", "8.-2", scheme);
        assertArrayEquals(new int[] {257, -62}, (int[]) entities.get("Position"));
        var parent = first(entities, "Entities");
        var original = first(read("entities", "0.0", scheme, true), "Entities");
        assertArrayEquals(new int[] {1, 2, 3, 4}, (int[]) original.get("UUID"));
        for (var e : List.of(parent, first(parent, "Passengers"))) {
            for (String key : List.of("Pos", "Paper.Origin"))
                assertEquals(List.of(4097.5, 65.0, -1020.75), ((Sequence) e.get(key)).elements());
            for (String key : List.of("block_pos", "home_pos", "leash"))
                assertArrayEquals(new int[] {4097, 65, -1021}, (int[]) e.get(key));
            assertEquals(4097, e.get("TileX"));
            assertEquals(-1021, e.get("TileZ"));
            int salt = 0x9E3779B9;
            assertArrayEquals(
                    new int[] {
                        (e == parent ? 1 : 5) ^ salt,
                        2 ^ Integer.rotateLeft(salt, 7),
                        3 ^ Integer.rotateLeft(salt, 13),
                        4 ^ Integer.rotateLeft(salt, 21)
                    },
                    (int[]) e.get("UUID"));
        }
        var poi = (Compound) read("poi", "8.-2", scheme).get("Sections");
        assertArrayEquals(
                new int[] {4097, 65, -1021},
                (int[]) first((Compound) poi.get("-1"), "Records").get("pos"));
    }

    @Test
    void sixCellGridPreservesSourceAndMatchesIndependentRelocations() throws Exception {
        fixtures(2);
        List<CellSpec> cells = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            var dest = gridCellOrigin(i);
            cells.add(new CellSpec(i, source, 0, 0, dest.x(), dest.z()));
        }
        compose(cells, target, false);
        for (var cell : cells) {
            Path reference = source;
            if (cell.cellIndex() != 0) {
                reference = root.resolve("reference" + cell.cellIndex());
                compose(List.of(cell), reference, false);
            }
            for (String kind : List.of("region", "entities", "poi")) {
                String file =
                        kind + "/r." + cell.targetRegionX() + "." + cell.targetRegionZ() + ".mca";
                assertEquals(-1L, Files.mismatch(reference.resolve(file), target.resolve(file)));
                assertFalse(Files.isSameFile(reference.resolve(file), target.resolve(file)));
            }
        }
        var structures = (Compound) read("region", "0.0", 2, true).get("structures");
        assertEquals(tags("a", 1), structures.get("starts"));
        assertEquals(tags("b", 2), structures.get("References"));
    }

    @Test
    void extractionKeepsSlotsWithoutRecompressingOrShifting() throws Exception {
        fixtures(2);
        extractRegionBox(source, target, 1, 2, 2, 2, List.of(new ChunkExclusionBox(2, 2, 2, 2)));
        for (String kind : List.of("region", "entities", "poi")) {
            read(kind, "0.0", 2);
            try (var f = new RandomAccessFile(target.resolve(kind + "/r.0.0.mca").toFile(), "r")) {
                f.seek(66 * 4);
                assertEquals(0, f.readLong());
                assertEquals(3 * 4096, f.length());
            }
        }
        assertEquals(1, read("region", "0.0", 2).get("xPos"));
    }

    @Test
    void preflightAndCorruptInputNeverDamageExistingFiles() throws Exception {
        fixtures(2);
        var a = new CellSpec(0, source, 0, 0, 0, 0);
        var b = new CellSpec(1, source, 1, 1, 1, 1);
        assertThrows(IOException.class, () -> compose(List.of(a, b), target, false));
        assertFalse(Files.exists(target));
        var region = source.resolve("region/r.0.0.mca");
        Files.writeString(region, "invalid");
        assertThrows(
                IOException.class,
                () -> compose(List.of(new CellSpec(0, source, 0, 0, 1, 0)), target, false));
        assertFalse(Files.exists(target));
        compose(List.of(a), target, true);
        var copy = target.resolve("region/r.0.0.mca");
        assertFalse(Files.isSameFile(region, copy));
        assertThrows(FileAlreadyExistsException.class, () -> compose(List.of(a), target, false));
        assertEquals("invalid", Files.readString(copy));
    }
}
