package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class PluginConfigLocationMigratorTest {
    @TempDir Path root;

    private Path write(String path, String yaml) throws IOException {
        var file = root.resolve(path);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, yaml);
    }

    @Test
    void preservesLobbySurroundingsAndChecksAllRevisionsBeforeWriting() throws Exception {
        String original =
                """
                # 🗺
                database:
                  password: 'opaque: # example'

                lobby:
                  location:  # example
                    world_key: minecraft:overworld
                    x: 0.0001   # small
                    y: 128

                    z: -0.0
                    pitch: -2.8935075E-4
                    yaw: 29.505
                other: "unchanged"
                """
                        .replace("\n", "\r\n");
        var config = write("config.yml", original);
        var bingo =
                write(
                        "games/bingo/areas/bingo.yml",
                        """
                        spawns:
                          spectator: {world_key: 'minecraft:bingo', x: 1, y: 2, z: 3, pitch: 5, yaw: 4}
                        permanent-effects: ['night_vision:1']
                        """);
        var intro =
                write("games/riptiderush/introduction.yml", "spawn: 'custom:ns:level:1:2:3:4:5'\n");
        var draft =
                write(
                        "templates/sulfursoccer/a/draft/map.yml",
                        "left-team-color-blocks: ['1:2:3']\n");
        String legacy =
                """
                resources:
                  STONE: ['1:2:3:4:5']
                supplies:
                  food:
                    location: 'minecraft:arena:1:2:3:4:5'
                queue: ['1:2:3:4:5']
                """;
        var revision = write("templates/craftingfeast/b/revisions/rev_1/map.yml", legacy);
        write("templates/craftingfeast/b/revisions/rev_2/map.yml", legacy);
        var result = PluginConfigLocationMigrator.migrate(root, true);
        assertEquals(new PluginConfigLocationMigrator.Result(6, 6, 10), result);
        assertEquals(original, Files.readString(config));
        assertEquals(legacy, Files.readString(revision));
        assertEquals(result, PluginConfigLocationMigrator.migrate(root, false));
        assertEquals(
                original.replace("world_key: minecraft:overworld", "world: world")
                        .replace("-0.0", "0")
                        .replace("pitch: -2.8935075E-4", "yaw: 29.51")
                        .replace("yaw: 29.505", "pitch: 0"),
                Files.readString(config));
        assertEquals("bingo", load(bingo).getString("spawns.spectator.world"));
        assertEquals(List.of("night_vision:1"), load(bingo).getList("permanent-effects"));
        assertEquals(4, load(intro).getInt("spawn.yaw"));
        assertFalse(load(intro).contains("spawn.world"));
        assertEquals(3, load(draft).getMapList("left-team-color-blocks").getFirst().size());
        var map = load(revision);
        assertEquals(3, map.getMapList("resources.STONE").getFirst().size());
        assertEquals(5, map.getMapList("queue").getFirst().size());
        assertEquals(4, map.getInt("supplies.food.location.yaw"));
        assertEquals(0, PluginConfigLocationMigrator.migrate(root, true).changed());
    }

    @Test
    void badDocumentCannotPartiallyMigrateEarlierFiles() throws Exception {
        var text = "lobby: {location: 'minecraft:overworld:1:2:3:4:5'}\n";
        var config = write("config.yml", text);
        write("templates/acerace/a/draft/map.yml", "bad: [\n");
        assertThrows(IOException.class, () -> PluginConfigLocationMigrator.migrate(root, false));
        assertEquals(text, Files.readString(config));
    }

    @Test
    void validatesCoordinatesWithoutTreatingProgressBindingsAsSpawns() throws Exception {
        Path file =
                write(
                        "templates/acerace/a/draft/map.yml",
                        "respawn-progress-points: [-1, 0]\nrespawn-points: ['bad']\n");
        assertThrows(IOException.class, () -> PluginConfigLocationMigrator.migrate(root, true));
        Files.writeString(
                file, "respawn-progress-points: [-1, 0]\nrespawn-points: ['world:1:2:3:4:5']\n");
        assertEquals(1, PluginConfigLocationMigrator.migrate(root, false).coordinates());
        assertEquals(List.of(-1, 0), load(file).getIntegerList("respawn-progress-points"));
    }

    private static YamlConfiguration load(Path file) throws Exception {
        var yaml = new YamlConfiguration();
        yaml.load(file.toFile());
        return yaml;
    }
}
