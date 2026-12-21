package ink.ziip.championshipscore.core.config;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;

class BingoMessageMigrationTest {
    @TempDir Path root;

    @Test
    void selectedLocaleAndLoreMigrateOnceWithExistingValuesPreserved() throws Exception {
        var paths = PluginPaths.of(root);
        var dir = Files.createDirectories(paths.bingoDir().resolve("lang"));
        Files.writeString(
                dir.resolve("en_US.yml"),
                """
                dont-edit-this: {version: 2}
                task:
                  family:
                    custom_dye: Custom
                  event:
                    stack_of_64: 'Custom {0}'
                card:
                  title: 'Before'
                mode:
                  points:
                    lore: ['First', 'Score {1}']
                """);
        Files.writeString(
                dir.resolve("zh_CN.yml"),
                """
                dont-edit-this: {version: 2}
                task:
                  collect_potion: 'Fallback'
                """);
        Files.createDirectories(paths.configDir());
        Files.writeString(
                paths.messageFile(),
                """
                dont-edit-this: {version: 2}
                games:
                  Bingo:
                    card:
                      title: 'Operator'
                """);
        var games = new YamlConfiguration();
        games.set("games.Bingo.rules.locale", "en_US");
        BingoMessageMigration.migrate(paths, games);
        var doc = YamlConfiguration.loadConfiguration(paths.messageFile().toFile());
        assertEquals("Custom %arg1%", doc.getString("games.Bingo.task.event.full-stack"));
        assertEquals("Custom", doc.getString("games.Bingo.task.family.custom-dye"));
        assertEquals("Fallback", doc.getString("games.Bingo.task.collect-potion"));
        assertEquals("Operator", doc.getString("games.Bingo.card.title"));
        assertEquals(
                List.of("First", "Score %arg2%"),
                doc.getStringList("games.Bingo.mode.points.lore"));
        assertTrue(doc.isString("server.worker.command.admin-stop-help"));
        assertTrue(doc.isString("spectator.teleport.menu-title"));
        assertFalse(Files.exists(dir));
        var text = Files.readString(paths.messageFile());
        BingoMessageMigration.migrate(paths, games);
        assertEquals(text, Files.readString(paths.messageFile()));
    }

    @Test
    void restoresBundledKeyTreeAfterLanguageDirectoryWasRetired() throws Exception {
        var paths = PluginPaths.of(root);
        Files.createDirectories(paths.configDir());
        var defaults = PluginLayoutMigrator.bundled("message.yml");
        var doc = PluginLayoutMigrator.bundled("message.yml");
        var missing =
                List.of(
                        "admin.world.managed-protected-delete",
                        "admin.world.managed-protected-rename");
        for (String path : missing) doc.set(path, null);
        for (String path :
                List.of(
                        "admin.world.bingo-environment-required",
                        "admin.world.bingo-protected-delete",
                        "admin.world.bingo-protected-rename",
                        "logs.games.Bingo.world-load.failed",
                        "logs.games.Bingo.world-load.tag",
                        "logs.server.world.bingo-load.failed",
                        "logs.server.world.bingo-load.summary",
                        "logs.server.world.bingo-load.tag",
                        "logs.studio.rename.config-restore-failed",
                        "logs.transport.bingo.activation",
                        "logs.transport.bingo.drain",
                        "logs.transport.bingo.failed",
                        "logs.transport.bingo.ready",
                        "studio.rename.source-file-missing",
                        "studio.rename.target-config-exists",
                        "studio.rename.target-file-exists")) doc.set(path, "retired");
        doc.set("logs.transport.world.ready", "Operator");
        doc.save(paths.messageFile().toFile());

        PluginLayoutMigrator.migrate(root);
        doc.load(paths.messageFile().toFile());
        assertEquals(defaults.getKeys(true), doc.getKeys(true));
        for (String path : missing)
            assertEquals(defaults.getString(path), doc.getString(path), path);
        assertEquals("Operator", doc.getString("logs.transport.world.ready"));
        assertTrue(Files.notExists(paths.bingoDir().resolve("lang")));
        var once = Files.readString(paths.messageFile());
        PluginLayoutMigrator.migrate(root);
        assertEquals(once, Files.readString(paths.messageFile()));
    }

    @Test
    void prunesOnlyEmptyAncestorsAndKeepsManagedOverrides() throws Exception {
        var paths = PluginPaths.of(root);
        Files.createDirectories(paths.configDir());
        var doc = new YamlConfiguration();
        doc.set("dont-edit-this.version", 2);
        doc.set("admin.world.managed-protected-delete", "Operator");
        doc.set("logs.studio.rename.config-restore-failed", "retired");
        doc.set("logs.custom", "preserved");
        doc.set("studio.rename.target-file-exists", "retired");
        doc.save(paths.messageFile().toFile());

        PluginLayoutMigrator.migrate(root);
        doc.load(paths.messageFile().toFile());
        assertEquals("Operator", doc.getString("admin.world.managed-protected-delete"));
        assertTrue(doc.isString("admin.world.managed-protected-rename"));
        assertFalse(doc.contains("logs.studio"));
        assertFalse(doc.contains("studio"));
        assertEquals("preserved", doc.getString("logs.custom"));
    }

    @Test
    void invalidInputKeepsLanguagesAndExistingCatalog() throws Exception {
        var paths = PluginPaths.of(root);
        var dir = Files.createDirectories(paths.bingoDir().resolve("lang"));
        var file = Files.writeString(dir.resolve("zh_CN.yml"), "dont-edit-this: {version: 7}");
        assertThrows(
                java.io.IOException.class,
                () -> BingoMessageMigration.migrate(paths, new YamlConfiguration()));
        assertTrue(Files.exists(file));
        assertFalse(Files.exists(paths.messageFile()));
        Files.delete(file);
        var outside = Files.writeString(root.resolve("other.yml"), "dont-edit-this: {version: 2}");
        Files.createSymbolicLink(file, outside);
        assertThrows(
                java.io.IOException.class,
                () -> BingoMessageMigration.migrate(paths, new YamlConfiguration()));
        assertTrue(Files.isSymbolicLink(file));
        assertTrue(Files.exists(outside));
    }
}
