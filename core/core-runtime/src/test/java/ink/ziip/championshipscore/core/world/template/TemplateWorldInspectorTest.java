package ink.ziip.championshipscore.core.world.template;

import static ink.ziip.championshipscore.core.world.template.TemplateWorldFixture.ACCEPT;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.shared.config.ConfigUpgrade;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

class TemplateWorldInspectorTest {
    @TempDir Path root;
    private final TemplateWorldFormat.Server server = new TemplateWorldFormat.Server(5023, 31);
    private static final String REGION = "region/r.-2.1.mca";

    static void region(Path world, int... versions) throws IOException {
        Files.createDirectories(world.resolve("region"));
        try (var out = new RandomAccessFile(world.resolve(REGION).toFile(), "rw")) {
            out.setLength(0);
            out.setLength(4096L * (versions.length + 2));
            for (int i = 0; i < versions.length; i++) {
                int scheme = i % 3 + 1;
                var bytes = new ByteArrayOutputStream();
                try (var data =
                        new DataOutputStream(
                                switch (scheme) {
                                    case 1 -> new GZIPOutputStream(bytes);
                                    case 2 -> new DeflaterOutputStream(bytes);
                                    default -> bytes;
                                })) {
                    var payload =
                            AnvilGridComposerTest.tags(
                                    "nested",
                                    AnvilGridComposerTest.tags("DataVersion", 1),
                                    "array",
                                    new int[] {1, 2},
                                    "DataVersion",
                                    versions[i]);
                    AnvilNbtCodec.write(new AnvilNbtCodec.Root("", payload), data);
                }
                out.seek(i * 4L);
                out.writeInt(((2 + i) << 8) | 1);
                out.seek((2 + i) * 4096L);
                out.writeInt(bytes.size() + 1);
                out.writeByte(scheme);
                out.write(bytes.toByteArray());
            }
        }
    }

    @Test
    void nestedLegacyAndMixedCodecs() throws Exception {
        region(root.resolve("DIM1"), 5023, 3700, 4903);
        Files.writeString(root.resolve("level.dat"), "old");
        Files.writeString(root.resolve("paper-world.yml"), "_version: 30");
        List<TemplateWorldInspector.Chunk> chunks = new ArrayList<>();
        var actual = TemplateWorldInspector.inspect(root, 5023, chunks::add);
        assertEquals(new TemplateWorldFormat(1, 3700, 5023, 5023, 30), actual);
        assertEquals(3, chunks.size());
        assertEquals(new TemplateWorldInspector.Chunk(-63, 32, 3700), chunks.get(1));
        Files.createDirectories(root.resolve("data/minecraft"));
        TemplateWorldInspector.normalize(root);
        assertFalse(Files.exists(root.resolve("DIM1")));
        assertFalse(Files.exists(root.resolve("level.dat")));
        assertEquals(2, TemplateWorldInspector.inspect(root, 5023).formatVersion());
        Files.writeString(root.resolve(REGION), "truncated");
        assertThrows(IOException.class, () -> TemplateWorldInspector.inspect(root, 5023));
    }

    @Test
    void stagingLinksOnlyCompatibleInodes() throws Exception {
        Path source = root.resolve("source");
        region(source, 5023);
        for (var fp :
                List.of(
                        new TemplateWorldFormat(1, 5023, 5023, 5023, 31),
                        new TemplateWorldFormat(2, 4903, 5023, 5023, 31),
                        new TemplateWorldFormat(2, 5023, 5023, 5023, 30),
                        new TemplateWorldFormat(2, 5023, 5023, 5023, 31))) {
            var clone = root.resolve(UUID.randomUUID().toString());
            EphemeralWorldClone.copyTemplate(source, clone, fp.canLink(server));
            assertEquals(
                    fp.formatVersion() == 2
                            && fp.minDataVersion() == 5023
                            && fp.paperWorldVersion() == 31,
                    Files.isSameFile(source.resolve(REGION), clone.resolve(REGION)));
        }
    }

    @Test
    void upgradeAndRollbackPreserveSnapshotAndRecheckPointer() throws Exception {
        var store = new MapTemplateStore(root, () -> 5023);
        var id = new MapTemplateId(GameTypeEnum.SkyWars, "castle");
        Path source = root.resolve("source");
        region(source, 3700, 5023);
        Path assets = Files.createDirectory(root.resolve("assets"));
        Files.writeString(assets.resolve("a"), "original");
        var config =
                Files.writeString(
                        root.resolve("map.yml"),
                        "dont-edit-this: {version: 2}\nprepare: {revision: 1}\n");
        var one =
                store.publishRevision(
                        id,
                        source,
                        config,
                        assets,
                        TemplateConsumptionMode.CONSUMABLE,
                        World.Environment.NORMAL,
                        -2,
                        1,
                        null,
                        ACCEPT);
        assertTrue(one.world().needsUpgrade(server));
        var yaml = one.yaml();
        assertFalse(yaml.contains("schema-version"));
        assertEquals(2, yaml.get(ConfigUpgrade.VERSION));
        assertEquals(one, MapTemplateManifest.parse(yaml));
        assertTrue(
                ConfigUpgrade.upgrade(
                        yaml.get(ConfigUpgrade.VERSION),
                        2,
                        v -> yaml.set(ConfigUpgrade.VERSION, v),
                        () -> yaml.set("new", true)));
        assertEquals(3, yaml.getInt(ConfigUpgrade.VERSION));
        assertTrue(yaml.getBoolean("new"));
        assertThrows(IllegalArgumentException.class, () -> MapTemplateManifest.parse(yaml));
        region(source, 5023, 5023, 5023);
        Files.createDirectories(source.resolve("data/minecraft"));
        Files.writeString(source.resolve("paper-world.yml"), "_version: 31");
        TemplateWorldUpgrade.retainOriginalSlots(store.currentWorldDir(id), source);
        var chunks = new ArrayList<TemplateWorldInspector.Chunk>();
        TemplateWorldInspector.inspect(source, 5023, chunks::add);
        assertEquals(2, chunks.size());
        try (var candidate = store.stageUpgrade(id, one, source);
                var stale = store.stageUpgrade(id, one, source)) {
            var two = store.publishRevision(candidate, ACCEPT);
            assertEquals(2, two.currentRevision());
            assertEquals(1, two.previousRevision());
            assertTrue(two.world().canLink(server));
            assertThrows(IOException.class, () -> store.publishRevision(stale, ACCEPT));
        }
        assertEquals(
                2,
                YamlConfiguration.loadConfiguration(store.revisionConfigFile(id, 2).toFile())
                        .getInt("prepare.revision"));
        assertEquals("original", Files.readString(store.revisionAssetsDir(id, 2).resolve("a")));
        var rollback = store.rollbackRevision(id, ACCEPT).orElseThrow();
        assertEquals(1, rollback.currentRevision());
        assertEquals(one.world(), rollback.world());
        assertEquals(
                3700,
                TemplateWorldInspector.inspect(store.currentWorldDir(id), 5023).minDataVersion());
    }
}
