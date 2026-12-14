package ink.ziip.championshipscore.core.config;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;

class PluginLayoutMigratorTest {
    @TempDir Path root;

    private Path file(String path) throws Exception {
        Path target = root.resolve(path);
        Files.createDirectories(target.getParent());
        return Files.writeString(target, path);
    }

    @Test
    void movesOnlyMissingTargetsAndPreservesCustomFiles() throws Exception {
        var paths = PluginPaths.of(root);
        var entries =
                List.of(
                        "gui.yml",
                        "message.yml",
                        "scoreboards.yml",
                        "rules.yml",
                        "schedule-message.yml",
                        "bingo/cards/default.yml",
                        "buildmart/blueprints/order.ccbp",
                        "iamnotarobot/slider-maps.yml",
                        "iamnotarobot/external-course.nbt",
                        "iamnotarobot/external-course.nbt",
                        "riptiderush/introduction/arena.yml",
                        "prepare_sessions/a.yml",
                        "exports/a.json",
                        "world-repair-backups/a.yml",
                        "redis-instance-id",
                        "pending-point-transactions.wal");
        for (var name : entries) file(name);
        Files.writeString(root.resolve("message.yml"), "custom: true");

        var unknown = file("iamnotarobot/notes.nbt");
        var existing = file("config/gui.yml");
        PluginLayoutMigrator.migrate(root);
        PluginLayoutMigrator.migrate(root);
        assertEquals("config/gui.yml", Files.readString(existing));
        assertEquals("gui.yml", Files.readString(root.resolve("gui.yml")));
        assertTrue(Files.exists(unknown));
        assertFalse(Files.exists(root.resolve("riptiderush/introduction")));
        var targets =
                List.of(
                        paths.guiFile(),
                        paths.messageFile(),
                        paths.scoreboardsFile(),
                        paths.rulesFile(),
                        paths.scheduleMessageFile(),
                        paths.bingoDir().resolve("cards/default.yml"),
                        paths.buildMartBlueprintsDir().resolve("order.ccbp"),
                        paths.robotSliderMapsFile(),
                        paths.robotStructuresDir().resolve("external-course.nbt"),
                        paths.robotStructuresDir().resolve("external-course.nbt"),
                        paths.riptideIntroductionFile(),
                        paths.prepareSessionsDir().resolve("a.yml"),
                        paths.exportsDir().resolve("a.json"),
                        paths.worldRepairBackupsDir().resolve("a.yml"),
                        paths.redisInstanceIdFile(),
                        paths.pointWalFile());
        for (int i = 1; i < entries.size(); i++) {
            assertEquals(
                    i == 1 ? "custom: true" : entries.get(i), Files.readString(targets.get(i)));
            assertFalse(Files.exists(root.resolve(entries.get(i))));
        }
    }

    @Test
    void emptyLegacyFoldersDoNotCreateState() throws Exception {
        for (var path :
                List.of(
                        "prepare_sessions",
                        "exports",
                        "world-repair-backups",
                        "riptiderush/introduction")) Files.createDirectories(root.resolve(path));
        PluginLayoutMigrator.migrate(root);
        try (var paths = Files.list(root)) {
            assertEquals(List.of(), paths.toList());
        }
    }

    @Test
    void upgradeKeepsExistingDatabaseAndOperatorSelections() throws Exception {
        file("championships.db");
        var config =
                Files.writeString(
                        root.resolve("config.yml"),
                        """
                        dont-edit-this: {version: 25}
                        enabled-games: [frostbite-showdown, Bingo]
                        formal-events:
                          frostbite-showdown:
                            maps: [custom]
                        operator: 123
                        """);
        PluginLayoutMigrator.migrate(root);
        var yaml = YamlConfiguration.loadConfiguration(config.toFile());
        assertEquals(26, yaml.getInt("dont-edit-this.version"));
        assertEquals(123, yaml.getInt("operator"));
        assertEquals("championships.db", yaml.getString("database.sqlite-file"));
        assertEquals(List.of("FrostbiteFrenzy", "Bingo"), yaml.getStringList("enabled-games"));
        assertEquals(List.of("custom"), yaml.getStringList("formal-events.FrostbiteFrenzy.maps"));
        assertFalse(yaml.contains("formal-events.frostbite-showdown"));
        var migrated = Files.readString(config);
        PluginLayoutMigrator.migrate(root);
        assertEquals(migrated, Files.readString(config));
    }

    @Test
    void retiresOnlyIdenticalPublishedProjections() throws Exception {
        var store = new MapTemplateStore(root);
        var id = new MapTemplateId(GameTypeEnum.BuildMart, "mall");
        Path map = file("buildmart/areas/mall.yml");
        Path base = file("buildmart/schematics/mall/base.schem");
        Path local = file("buildmart/schematics/mall/local.schem");
        Path manifest = file("buildmart/material-manifests/mall.yml");
        Path assets = Files.createDirectories(root.resolve("source/assets"));
        Files.createDirectories(assets.resolve("schematics"));
        Files.copy(base, assets.resolve("schematics/base.schem"));
        Files.copy(manifest, assets.resolve("material-manifest.yml"));
        store.publishRevision(
                id,
                Files.createDirectory(root.resolve("world")),
                map,
                assets,
                TemplateConsumptionMode.CONSUMABLE,
                World.Environment.NORMAL,
                0,
                0,
                null);
        Files.writeString(map, "newer");
        PluginLayoutMigrator.migrate(root);
        assertEquals("newer", Files.readString(map));
        Files.copy(store.activeConfigFile(id), map, StandardCopyOption.REPLACE_EXISTING);
        PluginLayoutMigrator.migrate(root);
        assertTrue(Files.exists(local));
        for (var old : List.of(map, base, manifest)) assertFalse(Files.exists(old), old.toString());
        assertTrue(Files.isRegularFile(store.activeConfigFile(id)));
        assertTrue(Files.isDirectory(store.currentWorldDir(id)));
    }

    @Test
    void partialDirectoryMigrationResumesWithoutFollowingLinks() throws Exception {
        var conflict = file("bingo/areas/custom.yml");
        var current = file("games/bingo/areas/custom.yml");
        file("bingo/areas/other.yml");
        file("prepare_sessions/person.yml");
        Files.createDirectories(root.resolve("state/prepare-sessions"));
        var external = Files.createDirectory(root.resolve("external"));
        Files.createSymbolicLink(root.resolve("state/exports"), external);
        var export = file("exports/event.json");
        var link = Files.createSymbolicLink(root.resolve("bingo/linked"), external);
        Files.createSymbolicLink(root.resolve("config"), external);
        var gui = file("gui.yml");
        PluginLayoutMigrator.migrate(root);
        PluginLayoutMigrator.migrate(root);
        assertTrue(Files.isSymbolicLink(link));
        assertTrue(Files.exists(gui));
        assertTrue(Files.exists(export));
        try (var entries = Files.list(external)) {
            assertEquals(0, entries.count());
        }
        assertEquals("bingo/areas/custom.yml", Files.readString(conflict));
        assertEquals("games/bingo/areas/custom.yml", Files.readString(current));
        assertEquals(
                "bingo/areas/other.yml",
                Files.readString(root.resolve("games/bingo/areas/other.yml")));
        assertEquals(
                "prepare_sessions/person.yml",
                Files.readString(root.resolve("state/prepare-sessions/person.yml")));
    }

    @Test
    void upgradesOnlyTheShadowedFeastDefaultAndKeepsCustomMessages() throws Exception {
        var path = file("config/message.yml");
        for (var custom : List.of(false, true)) {
            var text = custom ? "custom" : "&#bababa[&#fff566人机验证&#bababa]&#ededed 各队已进入起点，准备开始验证！";
            Files.writeString(
                    path,
                    "dont-edit-this: {version: 75}\n"
                            + "code-text:\n"
                            + "  crafting-feast:\n"
                            + "    start-preparation: '"
                            + text
                            + "'\n    supply-label: custom\n");
            PluginLayoutMigrator.migrate(root);
            var upgraded = YamlConfiguration.loadConfiguration(path.toFile());
            assertEquals(76, upgraded.getInt("dont-edit-this.version"));
            assertEquals("custom", upgraded.getString("code-text.crafting-feast.supply-label"));
            String key = "code-text.crafting-feast.start-preparation";
            assertEquals(
                    custom
                            ? "custom"
                            : ink.ziip.championshipscore.support.BundledYaml.load("message.yml")
                                    .getString(key),
                    upgraded.getString(key));
        }
    }
}
