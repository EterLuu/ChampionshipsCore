package ink.ziip.championshipscore.core.config;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.*;

class PluginLayoutMigratorTest {
    @TempDir Path root;

    @ParameterizedTest
    @CsvSource({
        "config.yml,2",
        "config/games.yml,2",
        "config/gui.yml,2",
        "config/rules.yml,2",
        "config/scoreboards.yml,2",
        "templates/acerace/test/draft/map.yml,2"
    })
    void gatesWritableDocumentsWithoutRewritingCustomValues(String name, int baseline)
            throws Exception {
        Path file = root.resolve(name);
        Files.createDirectories(file.getParent());
        String original = "# local\ndont-edit-this: {version: " + baseline + "}\ncustom: '001'\n";
        Files.writeString(file, original);
        PluginLayoutMigrator.migrate(root);
        assertEquals(original, Files.readString(file));
        for (String header :
                java.util.List.of(
                        "",
                        "version: 1",
                        "dont-edit-this: {version: " + (baseline - 1) + "}",
                        "dont-edit-this: {version: " + (baseline + 1) + "}")) {
            Files.writeString(file, header);
            var error = assertThrows(IOException.class, () -> PluginLayoutMigrator.migrate(root));
            assertTrue(error.getMessage().contains("Unsupported"));
            assertEquals(header, Files.readString(file));
        }
    }

    /** The template store saves every draft behind its own link; a restart must accept that. */
    @Test
    void followsOnlyTheStoresOwnPointerToAPendingDraft() throws Exception {
        Path map = Files.createDirectories(root.resolve("templates/craftingfeast/test"));
        String original = "dont-edit-this: {version: 2}\ncustom: '001'\n";
        Path generation = map.resolve(".draft-" + java.util.UUID.randomUUID());
        Files.writeString(Files.createDirectory(generation).resolve("map.yml"), original);
        Path pointer = map.resolve("draft");
        Files.createSymbolicLink(pointer, generation.getFileName());
        PluginLayoutMigrator.migrate(root);
        assertTrue(Files.isSymbolicLink(pointer));
        assertEquals(original, Files.readString(pointer.resolve("map.yml")));

        // Any other link is skipped, so an outdated file behind it is neither read nor changed.
        Files.delete(pointer);
        Path elsewhere = Files.createDirectory(root.resolve("elsewhere"));
        Files.writeString(elsewhere.resolve("map.yml"), "version: 1");
        Files.createSymbolicLink(pointer, elsewhere);
        PluginLayoutMigrator.migrate(root);
        assertEquals("version: 1", Files.readString(elsewhere.resolve("map.yml")));

        Files.delete(pointer);
        Files.delete(generation.resolve("map.yml"));
        Files.createSymbolicLink(generation.resolve("map.yml"), elsewhere.resolve("map.yml"));
        Files.createSymbolicLink(pointer, generation.getFileName());
        PluginLayoutMigrator.migrate(root);
        assertEquals("version: 1", Files.readString(elsewhere.resolve("map.yml")));
    }

    @Test
    void leavesPublishedRevisionsUntouched() throws Exception {
        Path file = root.resolve("templates/acerace/test/revisions/rev_1/map.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "custom: 42");
        PluginLayoutMigrator.migrate(root);
        assertEquals("custom: 42", Files.readString(file));
    }

    @Test
    void migratesV2RoutesModesAndCatalogOnceWithoutOverwritingOverrides() throws Exception {
        var paths = PluginPaths.of(root);
        Files.createDirectories(paths.configDir());
        Files.writeString(
                paths.configFile(),
                """
                dont-edit-this:
                  version: 2
                bingo:
                  execution-mode: REMOTE
                  worker-id: legacy-7
                  worker-server: custom
                  proxy-channel: custom:route
                  arrival-timeout-seconds: 90
                  extension:
                    key: '001'
                world-games:
                  worker-id: explicit-8
                  formal-transfer:
                    max-in-flight: 6
                redis:
                  uri: example
                """);
        var games = PluginLayoutMigrator.bundled("games.yml");
        games.set("games.MineHunt.rules.execution-mode", "REMOTE");
        games.set("games.MineHunt.rules.preference-seconds", null);
        games.set("games.MineHunt.rules.hunter-freeze-seconds", 41);
        games.save(paths.gamesFile().toFile());
        PluginLayoutMigrator.migrate(root);
        var migrated =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        paths.configFile().toFile());
        assertFalse(migrated.contains("bingo"));
        assertEquals("explicit-8", migrated.getString("world-games.worker-id"));
        assertEquals("custom", migrated.getString("world-games.worker-server"));
        assertEquals("REMOTE", migrated.getString("world-games.bingo.execution-mode"));
        assertEquals("REMOTE", migrated.getString("world-games.minehunt.execution-mode"));
        assertEquals("custom:route", migrated.getString("world-games.proxy-channel"));
        assertEquals(90, migrated.getInt("world-games.arrival-timeout-seconds"));
        assertEquals(30, migrated.getInt("world-games.ready-timeout-seconds"));
        assertEquals("001", migrated.getString("world-games.extension.key"));
        assertEquals(6, migrated.getInt("world-games.formal-transfer.max-in-flight"));
        assertEquals(35, migrated.getInt("world-games.formal-transfer.attempt-timeout-seconds"));
        assertEquals(3, migrated.getInt("world-games.formal-transfer.max-attempts"));
        assertEquals(45, migrated.getInt("world-games.formal-transfer.stall-timeout-seconds"));
        assertEquals(240, migrated.getInt("world-games.formal-transfer.hard-timeout-seconds"));
        assertEquals(0.9, migrated.getDouble("world-games.formal-transfer.min-arrival-share"));
        assertEquals("example", migrated.getString("redis.uri"));
        games.load(paths.gamesFile().toFile());
        assertFalse(games.contains("games.MineHunt.rules.execution-mode"));
        assertEquals(15, GamesConfig.parse(games).mineHunt().preferenceSeconds());
        assertEquals(41, games.getInt("games.MineHunt.rules.hunter-freeze-seconds"));
        String before = Files.readString(paths.configFile());
        String catalog = Files.readString(paths.gamesFile());
        PluginLayoutMigrator.migrate(root);
        assertEquals(before, Files.readString(paths.configFile()));
        assertEquals(catalog, Files.readString(paths.gamesFile()));
    }

    @Test
    void addsInstallerMessagesWithoutReplacingLocalText() throws Exception {
        var paths = PluginPaths.of(root);
        Files.createDirectories(paths.configDir());
        var messages = PluginLayoutMigrator.bundled("message.yml");
        messages.set("admin.command.map-install", null);
        messages.set("logs.games.RiptideRush.introduction.missing", null);
        messages.set("studio.template.rollback-error.unplayable", null);
        messages.set("studio.template.no-previous", "custom");
        messages.save(paths.messageFile().toFile());
        PluginLayoutMigrator.migrate(root);
        messages.load(paths.messageFile().toFile());
        assertTrue(messages.isString("admin.command.map-install.usage"));
        assertTrue(messages.isString("logs.games.RiptideRush.introduction.missing"));
        assertTrue(messages.isString("studio.template.rollback-error.unplayable"));
        assertEquals("custom", messages.getString("studio.template.no-previous"));
    }

    @Test
    void addsFrostHunterToExistingV2CatalogAndPreservesOverrides() throws Exception {
        var paths = PluginPaths.of(root);
        Files.createDirectories(paths.configDir());
        for (var entry :
                java.util.Map.of(
                                paths.gamesFile(),
                                "games.FrostHunter",
                                paths.messageFile(),
                                "catalog.games.FrostHunter",
                                paths.rulesFile(),
                                "games.FrostHunter",
                                paths.scoreboardsFile(),
                                "boards.games.FrostHunter",
                                paths.guiFile(),
                                "map-editor.menus.step-list.games.FrostHunter")
                        .entrySet()) {
            var file = entry.getKey();
            var yaml = PluginLayoutMigrator.bundled(file.getFileName().toString());
            yaml.set(entry.getValue(), null);
            if (file.equals(paths.gamesFile())) yaml.set("games.SkyWars.rules.default-timer", 123);
            yaml.save(file.toFile());
        }
        PluginLayoutMigrator.migrate(root);
        var catalog =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        paths.gamesFile().toFile());
        var snapshot = GamesConfig.parse(catalog);
        assertEquals(GamesConfig.defaults().frostHunter(), snapshot.frostHunter());
        assertEquals(123, snapshot.skyWars().rules().defaultTimer());
        catalog.set("games.FrostHunter.scoring.finisher", 21);
        catalog.save(paths.gamesFile().toFile());
        var before = Files.readString(paths.gamesFile());
        PluginLayoutMigrator.migrate(root);
        assertEquals(before, Files.readString(paths.gamesFile()));
        for (var file :
                java.util.List.of(
                        paths.messageFile(),
                        paths.rulesFile(),
                        paths.scoreboardsFile(),
                        paths.guiFile()))
            assertTrue(Files.readString(file).contains("FrostHunter:"));
    }

    @Test
    void addsMineHuntToAnExistingBingoInstallation() throws Exception {
        var paths = PluginPaths.of(root);
        Files.createDirectories(paths.configDir());
        Files.writeString(
                paths.configFile(),
                "dont-edit-this: {version: 2}\nbingo: {worker-id: old, execution-mode: REMOTE}\n");
        var catalog = PluginLayoutMigrator.bundled("games.yml");
        catalog.set("games.MineHunt", null);
        catalog.save(paths.gamesFile().toFile());
        var gui = PluginLayoutMigrator.bundled("gui.yml");
        gui.set("games.MineHunt", null);
        String time = "daily.menus.statistics-screen.items.metric.states.minehunt-fastest-dragon";
        gui.set(time, null);
        gui.save(paths.guiFile().toFile());
        PluginLayoutMigrator.migrate(root);
        catalog.load(paths.gamesFile().toFile());
        assertEquals(GamesConfig.defaults(), GamesConfig.parse(catalog));
        gui.load(paths.guiFile().toFile());
        assertTrue(gui.contains("games.MineHunt.factions.runner"));
        assertTrue(gui.contains(time));
        var migrated =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        paths.configFile().toFile());
        assertEquals("LOCAL", migrated.getString("world-games.minehunt.execution-mode"));
        assertEquals("world", migrated.getString("world-games.worker-server"));
        assertEquals("old", migrated.getString("world-games.worker-id"));
    }

    @Test
    void upgradesLegacyWorldSettingsAndRetiresOnlyPublishedAreas() throws Exception {
        var paths = PluginPaths.of(root);
        Files.createDirectories(paths.configDir());
        var games = PluginLayoutMigrator.bundled("games.yml");
        games.set("games.Bingo.presets", null);
        games.set("games.Bingo.world", null);
        games.set("games.MineHunt.world", null);
        games.set("games.MineHunt.rules.border.nether", 2500);
        games.set("games.MineHunt.rules.pregen.end", 123);
        games.set("games.Bingo.rules.locale", "zh_CN");
        games.set("games.Bingo.rules.prefix", "prefix");
        games.set("games.Bingo.rules.default-timer", 1050);
        games.save(paths.gamesFile().toFile());
        var areas = Files.createDirectories(paths.bingoDir().resolve("areas"));
        Files.writeString(
                areas.resolve("custom.yml"),
                """
                dont-edit-this:
                  version: 2
                timer: null
                scatter-radius: 17
                permanent-effects: ["speed:2"]
                worlds:
                  nether: {diameter: 3400, pregen-radius: 180}
                """);
        PluginLayoutMigrator.migrate(root);
        assertFalse(Files.exists(areas));
        games.load(paths.gamesFile().toFile());
        for (String path :
                java.util.List.of(
                        "games.Bingo.rules.locale",
                        "games.Bingo.rules.prefix",
                        "games.MineHunt.rules.border",
                        "games.MineHunt.rules.pregen")) assertFalse(games.contains(path), path);
        var snapshot = GamesConfig.parse(games);
        assertEquals(1050, games.getInt("games.Bingo.presets.custom.timer"));
        assertEquals(17, games.getInt("games.Bingo.presets.custom.scatter-radius"));
        assertEquals(
                java.util.List.of("speed:2"),
                games.getStringList("games.Bingo.presets.custom.permanent-effects"));
        assertEquals(3400, snapshot.bingo().borders().netherDiameter());
        assertEquals(180, snapshot.bingo().borders().netherRadius());
        assertEquals(2500, snapshot.mineHunt().borders().netherDiameter());
        assertEquals(123, snapshot.mineHunt().borders().endRadius());
        String once = Files.readString(paths.gamesFile());
        PluginLayoutMigrator.migrate(root);
        assertEquals(once, Files.readString(paths.gamesFile()));
    }

    @Test
    void importsCustomAreasOverShippedDefaultsButKeepsExplicitWorldOverrides() throws Exception {
        var paths = PluginPaths.of(root);
        Files.createDirectories(paths.configDir());
        var games = PluginLayoutMigrator.bundled("games.yml");
        games.set("games.Bingo.world.end.border", 6400);
        games.set("games.MineHunt.rules.border.overworld", 8000);
        games.save(paths.gamesFile().toFile());
        var areas = Files.createDirectories(paths.bingoDir().resolve("areas"));
        Files.writeString(
                areas.resolve("bingo.yml"),
                """
                timer: 1200
                worlds:
                  overworld: {diameter: 8000}
                  end: {diameter: 4200}
                """);
        PluginLayoutMigrator.migrate(root);
        games.load(paths.gamesFile().toFile());
        assertEquals(1200, games.getInt("games.Bingo.presets.bingo.timer"));
        assertEquals(8000, games.getInt("games.Bingo.world.overworld.border"));
        assertEquals(6400, games.getInt("games.Bingo.world.end.border"));
        assertEquals(8000, games.getInt("games.MineHunt.world.overworld.border"));
        assertFalse(Files.exists(areas));
    }

    @Test
    void renamesTheFormerFrostbiteKeyInPlaceAndOnlyOnce() throws Exception {
        var paths = PluginPaths.of(root);
        Files.createDirectories(paths.configDir());
        String original =
                """
                dont-edit-this: {version: 2}
                # local
                games:
                  FrostbiteFrenzy:
                    title: "FrostbiteFrenzy stays in values"
                  FrostbiteConquest: {enabled: true}
                """;
        Files.writeString(paths.rulesFile(), original);
        PluginLayoutMigrator.migrate(root);
        String migrated = Files.readString(paths.rulesFile());
        var rules =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                        paths.rulesFile().toFile());
        assertEquals(
                java.util.List.of("FrostbiteShowdown", "FrostbiteConquest"),
                rules.getConfigurationSection("games").getKeys(false).stream().limit(2).toList());
        assertEquals(
                "FrostbiteFrenzy stays in values",
                rules.getString("games.FrostbiteShowdown.title"));
        PluginLayoutMigrator.migrate(root);
        assertEquals(migrated, Files.readString(paths.rulesFile()));
    }

    @Test
    void conflictingLegacyWorldSizesRemainRecoverable() throws Exception {
        var paths = PluginPaths.of(root);
        var areas = Files.createDirectories(paths.bingoDir().resolve("areas"));
        for (String size : java.util.List.of("7000", "9000"))
            Files.writeString(
                    areas.resolve(size + ".yml"), "worlds: {overworld: {diameter: " + size + "}}");
        assertThrows(IOException.class, () -> PluginLayoutMigrator.migrate(root));
        assertTrue(Files.exists(areas.resolve("7000.yml")));
        assertTrue(Files.exists(areas.resolve("9000.yml")));
        assertFalse(Files.exists(paths.gamesFile()));
    }
}
