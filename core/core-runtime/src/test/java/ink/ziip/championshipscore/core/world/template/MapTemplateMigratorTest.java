package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;
import java.util.*;

class MapTemplateMigratorTest {
    @TempDir Path root;
    Path data, dimensions;
    MapTemplateStore store;

    @BeforeEach
    void init() throws IOException {
        data = Files.createDirectory(root.resolve("data"));
        dimensions = Files.createDirectory(root.resolve("dimensions"));
        store = new MapTemplateStore(data);
    }

    private int run(String... flags) throws IOException {
        var args =
                new ArrayList<>(
                        List.of(
                                "--data-dir",
                                data.toString(),
                                "--dimensions-dir",
                                dimensions.toString()));
        args.addAll(List.of(flags));
        return MapTemplateMigrator.run(args.toArray(String[]::new));
    }

    private Path map(String path, String world, String extra) throws IOException {
        Path file = data.resolve(path + ".yml");
        Files.createDirectories(file.getParent());
        return Files.writeString(
                file,
                "world-name: "
                        + world
                        + "\nprepare: {published: true, dirty: false, revision: 12}\n"
                        + extra);
    }

    private void region(Path path, int... slots) throws IOException {
        Files.createDirectories(path.getParent());
        try (var file = new RandomAccessFile(path.toFile(), "rw")) {
            file.setLength(4096L * (slots.length + 2));
            int sector = 2;
            for (int slot : slots) {
                file.seek(4L * slot);
                file.writeInt((sector << 8) | 1);
                file.seek(4096L * sector++);
                file.writeInt(2);
                file.writeByte(3);
                file.writeByte(0);
            }
        }
    }

    @Test
    void migrationUsesTheNextTemplateRevisionInsteadOfTheLegacyCounter() throws Exception {
        var id = new MapTemplateId(GameTypeEnum.LaserBox, "arena");
        var source = map("laserbox/arena", "legacy", "");
        region(dimensions.resolve("legacy/region/r.0.0.mca"), 0);
        for (int revision : List.of(1, 2)) {
            assertEquals(0, run());
            assertEquals(revision, store.readManifest(id).orElseThrow().currentRevision());
            var published =
                    YamlConfiguration.loadConfiguration(
                            store.revisionConfigFile(id, revision).toFile());
            assertEquals(revision, published.get("prepare.revision"));
        }
        assertEquals(
                12, YamlConfiguration.loadConfiguration(source.toFile()).get("prepare.revision"));
    }

    @Test
    void preservesLegacyCopyGridAndMaterialAliases() throws Exception {
        map("tntrun/row", "tnt", "copies: 3\ncopy-size: {x: 17, y: 4, z: 9}\n");
        region(dimensions.resolve("tnt/region/r.0.0.mca"), 0);
        map("buildmart/areas/market", "market", "name: Bazaar\n");
        region(dimensions.resolve("market/region/r.0.0.mca"), 0);
        var base = Path.of("buildmart/schematics/market/base.schem");
        var zones = Path.of("buildmart/schematics/Bazaar/material-zones/one.schem");
        var manifest = Path.of("buildmart/material-manifests/Bazaar.yml");
        for (Path file : List.of(base, zones, manifest)) {
            Files.createDirectories(data.resolve(file).getParent());
            Files.writeString(data.resolve(file), file.toString());
        }
        Files.writeString(data.resolve(manifest), "world: market\nmap: Bazaar\n");
        assertEquals(0, run());
        var row = store.readManifest(new MapTemplateId(GameTypeEnum.TNTRun, "row")).orElseThrow();
        assertEquals(2016, row.bounds().maxX());
        assertEquals(100, row.bounds().minY());
        var id = new MapTemplateId(GameTypeEnum.BuildMart, "market");
        var restored = store.revisionAssetsDir(id, 1);
        assertEquals(
                -1, Files.mismatch(data.resolve(base), restored.resolve("schematics/base.schem")));
        assertEquals(
                -1,
                Files.mismatch(
                        data.resolve(zones),
                        restored.resolve("schematics/material-zones/one.schem")));
        assertEquals("map: Bazaar\n", Files.readString(restored.resolve("material-manifest.yml")));
        assertTrue(Files.readString(data.resolve(manifest)).contains("world: market"));
    }

    @Test
    void migratesThirtyTwoTemplatesAcrossEveryLegacyLayout() throws Exception {
        var layouts =
                List.of(
                        "acerace",
                        "battlebox",
                        "decarnival",
                        "dodgebolt",
                        "frostbite-conquest",
                        "frostbite-showdown",
                        "hotycodydusky",
                        "laserbox",
                        "lasershowdown",
                        "parkourtag",
                        "parkourwarrior",
                        "riptiderush",
                        "skyblockle",
                        "skywars",
                        "sulfursoccer",
                        "tgttos",
                        "tntrun",
                        "buildmart/areas",
                        "craftingfeast/areas",
                        "iamnotarobot/areas");
        for (String layout : layouts) {
            String world = layout.split("/")[0];
            int maps =
                    switch (world) {
                        case "tgttos" -> 9;
                        case "tntrun", "laserbox", "skywars" -> 2;
                        default -> 1;
                    };
            boolean shared = world.equals("tgttos") || world.equals("tntrun");
            for (int i = 0; i < maps; i++) {
                String name = shared ? world : world + i;
                map(layout + "/map" + i, name, "area-pos1: {x: " + i * 48 + ", y: 64, z: 0}\n");
                if (i == 0 || !shared)
                    region(
                            dimensions.resolve(name + "/region/r.0.0.mca"),
                            0,
                            3,
                            6,
                            9,
                            12,
                            15,
                            18,
                            21,
                            24);
            }
        }
        region(dimensions.resolve("riptide_introduction/region/r.0.0.mca"), 0);
        map("buildmart/blueprints/helper", "absent", "");
        map("riptiderush/introduction/helper", "absent", "");
        assertEquals(0, run("--dry-run"));
        assertFalse(Files.exists(data.resolve("templates")));
        assertEquals(0, run());
        int count = 0;
        for (var game : GameTypeEnum.values()) {
            if (game == GameTypeEnum.Bingo) continue;
            var ids = store.listTemplates(game);
            assertFalse(ids.isEmpty(), game.name());
            count += ids.size();
        }
        assertEquals(32, count);
    }

    @Test
    void dedicatedSourcesAndLesson() throws Exception {
        var test_kitchen = new MapTemplateId(GameTypeEnum.CraftingFeast, "test_kitchen");
        var yaml = map("craftingfeast/areas/test_kitchen", "craftingfeast_test_kitchen", "");
        region(dimensions.resolve("craftingfeast_test_kitchen/region/r.-3.1.mca"), 0);
        region(dimensions.resolve("craftingfeast_test_kitchen/region/r.0.-2.mca"), 0);
        Files.writeString(
                Files.createDirectories(data.resolve("craftingfeast/schematics/test_kitchen"))
                        .resolve("test"),
                "asset");
        map("decarnival/test", "eggs", "");
        region(data.resolve("maps/eggs/region/r.2.3.mca"), 1);
        region(dimensions.resolve("eggs/region/r.1.3.mca"), 1);
        region(dimensions.resolve("riptide_introduction/region/r.0.0.mca"), 1);
        map("iamnotarobot/slider-maps", "missing", "");
        assertEquals(0, run());
        var m = store.readManifest(test_kitchen).orElseThrow();
        assertEquals(-3, m.baseRegionX());
        assertEquals(-2, m.baseRegionZ());
        assertTrue(Files.readString(yaml).contains("world-name: craftingfeast_test_kitchen"));
        assertFalse(Files.readString(store.revisionConfigFile(test_kitchen, 1)).contains("world-name"));
        assertEquals(
                "asset",
                Files.readString(store.revisionAssetsDir(test_kitchen, 1).resolve("schematics/test")));
        var eggs =
                store.readManifest(new MapTemplateId(GameTypeEnum.DragonEggCarnival, "test"))
                        .orElseThrow();
        assertEquals(2, eggs.baseRegionX());
        assertEquals(World.Environment.THE_END, eggs.environment());
        assertEquals(
                TemplateConsumptionMode.NON_CONSUMABLE,
                store.readManifest(MapTemplateId.system(GameTypeEnum.RiptideRush, "_introduction"))
                        .orElseThrow()
                        .consumptionMode());
        assertEquals(0, run("--skip-existing"));
        assertEquals(m, store.readManifest(test_kitchen).orElseThrow());
    }

    @Test
    void splitAndDryRunUseTheSameChunkSelection() throws Exception {
        map(
                "tntrun/a",
                "shared",
                "copy-layout: {origin: {x: 0, y: 64, z: 0}, step: {x: 16, y: 0, z: 0}}\n"
                        + "copies: 2\n"
                        + "copy-size: {x: 16, y: 4, z: 16}\n");
        map("tntrun/b", "shared", "spawn-points: ['shared:96:64:0:0:0']\n");
        region(data.resolve("maps/shared/region/r.10.0.mca"), 0);
        region(dimensions.resolve("shared/region/r.0.0.mca"), 0, 1, 6, 17, 18);
        region(dimensions.resolve("shared/region/r.-1.-1.mca"), 16 + 16 * 32, 15 + 16 * 32);
        try (var paths = Files.walk(root)) {
            var before = paths.sorted().toList();
            assertEquals(0, run("--dry-run"));
            try (var after = Files.walk(root)) {
                assertEquals(before, after.sorted().toList());
            }
        }
        assertEquals(0, run());
        var a = new MapTemplateId(GameTypeEnum.TNTRun, "a");
        var b = new MapTemplateId(GameTypeEnum.TNTRun, "b");
        var m = store.readManifest(a).orElseThrow();
        assertEquals(31, m.bounds().maxX());
        assertEquals(-1, m.baseRegionX());
        assertEquals(-1, m.baseRegionZ());
        var aFile = store.currentWorldDir(a).resolve("region/r.0.0.mca");
        assertTrue(AnvilRegion.contains(aFile, i -> i == 17));
        assertFalse(AnvilRegion.contains(aFile, i -> i == 6 || i == 18));
        var bFile = store.currentWorldDir(b).resolve("region/r.0.0.mca");
        assertTrue(AnvilRegion.contains(bFile, i -> i == 6));
        assertFalse(AnvilRegion.contains(bFile, i -> i < 2));
        assertEquals(0, store.readManifest(b).orElseThrow().baseRegionX());
    }

    @Test
    void auditReportsEveryBrokenPublication() throws Exception {
        map("tgttos/empty", "empty", "");
        Files.createDirectories(dimensions.resolve("empty/region"));
        map("battlebox/missing", "missing", "");
        assertEquals(2, run("--dry-run"));
        assertFalse(Files.exists(data.resolve("templates")));
    }
}
