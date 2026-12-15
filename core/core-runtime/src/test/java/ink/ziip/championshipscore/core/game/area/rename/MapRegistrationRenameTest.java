package ink.ziip.championshipscore.core.game.area.rename;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestObjects;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class MapRegistrationRenameTest {
    @Test
    @ExtendWith(ConfigurationStateExtension.class)
    void rollbackRestoresBothSnapshotsAndOnlyWritesTheCatalog() throws Exception {
        var plugin = TestObjects.allocate(TestPlugin.class);
        TestObjects.set(plugin, "classLoader", getClass().getClassLoader());
        var core = new CCConfig(plugin);
        core.initializeConfiguration(directory);
        var games = core.getGamesConfig();
        var root = Files.readString(directory.resolve("config.yml"));
        var path = "games.Bingo.formal-maps";
        games.getConfiguration().set(path, List.of("A", "b", "a"));
        games.loadFileOptions();
        games.saveRuntimeConfiguration();
        var state = FormalEventMapRename.rename(games, GameTypeEnum.Bingo, "a", "island");
        var expected = List.of("island", "b", "island");
        assertEquals(expected, core.formalEventMaps(GameTypeEnum.Bingo));
        assertEquals(expected, core.snapshot().gameplay().formalMaps().get(GameTypeEnum.Bingo));
        var file = directory.resolve("config/games.yml").toFile();
        assertEquals(expected, YamlConfiguration.loadConfiguration(file).getStringList(path));
        FormalEventMapRename.rollback(games, state);
        assertEquals(List.of("A", "b", "a"), core.formalEventMaps(GameTypeEnum.Bingo));
        assertEquals(
                List.of("A", "b", "a"),
                YamlConfiguration.loadConfiguration(file).getStringList(path));
        assertEquals(root, Files.readString(directory.resolve("config.yml")));
        var before = games.snapshot();
        TestObjects.set(games, "configurationPath", directory.resolve("config"));
        assertThrows(
                java.io.IOException.class,
                () -> FormalEventMapRename.rename(games, GameTypeEnum.Bingo, "a", "failed"));
        assertEquals(before, games.snapshot());
        assertEquals(List.of("A", "b", "a"), games.getConfiguration().getStringList(path));
    }

    @TempDir Path directory;

    @Test
    void renamesFilenameAndInternalNameAndCanRestoreOriginalBytes() throws Exception {
        Path oldPath = directory.resolve("acerace.yml");
        Path newPath = directory.resolve("clouds.yml");
        String original = "dont-edit-this:\n  version: 18\nname: Race\ntimer: 900\n";
        Files.writeString(oldPath, original);

        MapConfigFileRename.State state = MapConfigFileRename.rename(oldPath, newPath, "clouds");

        assertFalse(Files.exists(oldPath));
        assertTrue(Files.isRegularFile(newPath));
        assertEquals(
                "clouds", YamlConfiguration.loadConfiguration(newPath.toFile()).getString("name"));

        MapConfigFileRename.rollback(state);

        assertTrue(Files.isRegularFile(oldPath));
        assertFalse(Files.exists(newPath));
        assertEquals(original, Files.readString(oldPath));
    }

    @Test
    void rollbackNeverReplacesAnIndependentlyCreatedSource() throws Exception {
        var source = directory.resolve("old.yml");
        var target = directory.resolve("new.yml");
        Files.writeString(source, "name: old\n");
        var move = MapConfigFileRename.rename(source, target, "new");
        Files.writeString(source, "name: independent\n");
        assertThrows(
                java.nio.file.FileAlreadyExistsException.class,
                () -> MapConfigFileRename.rollback(move));
        assertEquals("name: independent\n", Files.readString(source));
        assertTrue(Files.exists(target));
    }

    @Test
    void invalidYamlIsNeverRewrittenAsAnEmptyRegistration() throws Exception {
        var source = directory.resolve("old.yml");
        var target = directory.resolve("new.yml");
        Files.writeString(source, "broken: [");
        assertThrows(
                org.bukkit.configuration.InvalidConfigurationException.class,
                () -> MapConfigFileRename.rename(source, target, "new"));
        assertEquals("broken: [", Files.readString(source));
        assertFalse(Files.exists(target));
    }

    @Test
    void preservesBuildMartWorldReferencesAndCanRestoreOriginalBytes() throws Exception {
        Path oldPath = directory.resolve("area.yml");
        Path newPath = directory.resolve("skyline.yml");
        String original =
                "name: area\n"
                        + "world-name: buildmart_area\n"
                        + "portal: buildmart_area:10:64:10:0:0\n"
                        + "serialized:\n"
                        + "  world: buildmart_area\n"
                        + "  world_key: minecraft:buildmart_area\n";
        Files.writeString(oldPath, original);

        MapConfigFileRename.State state = MapConfigFileRename.rename(oldPath, newPath, "skyline");

        YamlConfiguration renamed = YamlConfiguration.loadConfiguration(newPath.toFile());
        assertEquals("skyline", renamed.getString("name"));
        assertEquals("buildmart_area", renamed.getString("world-name"));
        assertEquals("buildmart_area:10:64:10:0:0", renamed.getString("portal"));
        assertEquals("buildmart_area", renamed.getString("serialized.world"));
        assertEquals("minecraft:buildmart_area", renamed.getString("serialized.world_key"));

        MapConfigFileRename.rollback(state);

        assertEquals(original, Files.readString(oldPath));
        assertFalse(Files.exists(newPath));
    }

    @Test
    void updatesEveryCaseInsensitiveFormalEventReferenceForTheRenamedGame() throws Exception {
        YamlConfiguration configuration = new YamlConfiguration();
        configuration.loadFromString(
                """
                games:
                  TGTTOS:
                    formal-maps: [cod, industry, COD]
                  SkyWars:
                    formal-maps: [area2]
                """);

        assertTrue(
                FormalEventMapRename.replaceRegistrations(
                        configuration, GameTypeEnum.TGTTOS, "CoD", "coastal"));
        assertEquals(
                List.of("coastal", "industry", "coastal"),
                configuration.getStringList("games.TGTTOS.formal-maps"));
        assertEquals(List.of("area2"), configuration.getStringList("games.SkyWars.formal-maps"));
        assertFalse(
                FormalEventMapRename.replaceRegistrations(
                        configuration, GameTypeEnum.TGTTOS, "missing", "unused"));
    }

    @Test
    void buildMartRenameMovesDraftAndLeavesSharedDimensionAlone() throws Exception {
        var store = new ink.ziip.championshipscore.core.world.template.MapTemplateStore(directory);
        var oldId =
                new ink.ziip.championshipscore.spi.world.MapTemplateId(
                        GameTypeEnum.BuildMart, "area");
        var next =
                new ink.ziip.championshipscore.spi.world.MapTemplateId(
                        GameTypeEnum.BuildMart, "new");
        Path shared = Files.createDirectory(directory.resolve("buildmart_area"));
        store.saveDraft(oldId, shared, null, null, 0);
        assertTrue(store.renameTemplate(oldId, next));
        assertTrue(store.hasDraft(next));
        assertTrue(Files.isDirectory(shared));
        assertTrue(store.renameTemplate(next, oldId));
        assertTrue(store.hasDraft(oldId));
    }
}
