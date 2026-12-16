package ink.ziip.championshipscore.core.config.location;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class LocationConfigTest {
    @Test
    void localCoordinatesRoundTripWithoutAnImplicitWorld() {
        var point = ConfiguredLocation.read("-1.25:64:2e1:90:-0.5");
        assertNull(point.world());
        assertSame(point, point.withoutWorld());
        assertSame(point, point.acceptWorld("edit_map"));
        assertEquals("-1.25:64.0:20.0:90.0:-0.5", point.asLocalString());
        assertEquals(point.asLocalString(), point.asCoordinateString());
        assertEquals(point, ConfiguredLocation.read(point.asCoordinateString()));
        assertThrows(IllegalStateException.class, point::asString);
        var yaml = new YamlConfiguration();
        yaml.set("spawn.world_key", "minecraft:old");
        var location = point.resolve(name -> fail("Unexpected lookup"));
        assertEquals(point, LocationConfig.captureLocal(location));
        assertEquals(point.asLocalString(), LocationConfig.asLocalString(location));
        LocationConfig.writeLocal(yaml, "spawn", location);
        assertEquals(point, ConfiguredLocation.read(yaml.get("spawn")));
        LocationConfig.writeLocal(yaml, "spawn", null);
        assertFalse(yaml.contains("spawn"));
    }

    @Test
    void explicitWorldIsCheckedOnlyWhenBound() {
        for (String world : new String[] {"arena", "minecraft:arena"}) {
            var point = ConfiguredLocation.read(world + ":1:2:3:4:5");
            assertSame(point, point.acceptWorld(null));
            assertSame(point, point.acceptWorld(" "));
            assertSame(point, point.acceptWorld(world));
            assertEquals("arena:1.0:2.0:3.0:4.0:5.0", point.asCoordinateString());
            assertEquals(ConfiguredLocation.read("1:2:3:4:5"), point.withoutWorld());
            assertThrows(IllegalArgumentException.class, () -> point.acceptWorld("other"));
        }
    }

    @Test
    void rawCoordinatesLoadWithoutAWorldAndResolveLater() throws Exception {
        var document = new YamlConfiguration();
        document.loadFromString(
                """
                spawn:
                  world_key: minecraft:unloaded_arena
                  x: 1.5
                  y: -64
                  z: 3
                  yaw: 90
                  pitch: -12.5
                """);
        ConfiguredLocation coordinates = ConfiguredLocation.read(document.get("spawn"));
        Location unresolved = coordinates.resolve(identifier -> null);
        assertNull(unresolved.getWorld());
        assertEquals(-64D, unresolved.getY());
        assertEquals(90F, unresolved.getYaw());
        assertEquals(-12.5F, unresolved.getPitch());
        assertEquals("unloaded_arena", coordinates.world());
        assertEquals(coordinates, ConfiguredLocation.read(coordinates.asString()));
    }

    @Test
    void savingAnUnloadedLocationRetainsWorldAndAvoidsBukkitSerialization() throws Exception {
        var document = new YamlConfiguration();
        document.loadFromString("spawn: {world: unloaded, x: 1, y: 2, z: 3}\n");
        LocationConfig.write(document, "spawn", new Location(null, 4.5D, -12D, 6D, 45F, -30F));
        String saved = document.saveToString();
        assertFalse(saved.contains("==:"));
        var reloaded = new YamlConfiguration();
        reloaded.loadFromString(saved);
        assertEquals(
                new ConfiguredLocation("unloaded", 4.5D, -12D, 6D, 45F, -30F),
                ConfiguredLocation.read(reloaded.get("spawn")));
        LocationConfig.write(document, "spawn", null);
        assertFalse(document.contains("spawn"));
    }

    @Test
    void bothStoredRepresentationsPreserveCoordinatesAndRotation() throws Exception {
        var document = new YamlConfiguration();
        document.loadFromString(
                "spawn: {world: arena, x: 1.25, y: 2, z: -3, yaw: 90, pitch: 30}\n");
        assertEquals(
                ConfiguredLocation.read("arena:1.25:2:-3:90:30"),
                ConfiguredLocation.read(document.get("spawn")));
        assertEquals("arena", ConfiguredLocation.read("minecraft:arena:1:2:3:0:0").world());
    }

    @Test
    void rejectsInvalidCoordinatesInsteadOfSilentlyUsingZero() throws Exception {
        var document = new YamlConfiguration();
        document.loadFromString("spawn: {world: arena, x: typo, y: 2, z: 3}\n");
        assertThrows(
                IllegalArgumentException.class,
                () -> ConfiguredLocation.read(document.get("spawn")));
        for (String value :
                new String[] {
                    "arena:1:2",
                    "world:1:2:3:4",
                    ":1:2:3:4",
                    "1:2:3:4",
                    "1:2:3:4:NaN",
                    ":arena:1:2:3:0:0",
                    "minecraft::1:2:3:0:0",
                    "arena:NaN:2:3:0:0",
                    "arena:1:2:3:Infinity:0",
                    ":1:2:3:0:0"
                }) {
            assertThrows(IllegalArgumentException.class, () -> ConfiguredLocation.read(value));
        }
        assertThrows(
                IllegalArgumentException.class,
                () -> ConfiguredLocation.read(new Location(null, 1, 2, 3)));
    }

    @Test
    void readsSuffixesAndNormalizesOnlyMinecraftWorlds() {
        for (var entry :
                java.util.Map.of(
                                "minecraft:overworld",
                                "world",
                                "minecraft:the_nether",
                                "world_nether",
                                "minecraft:the_end",
                                "world_the_end",
                                "minecraft:bingo",
                                "bingo",
                                "custom:ns:world",
                                "custom:ns:world")
                        .entrySet()) {
            var point = ConfiguredLocation.read(entry.getKey() + ":1:2:3:4:5");
            assertEquals(entry.getValue(), point.world());
            assertSame(point, ConfiguredLocation.read(point));
            assertEquals(point, ConfiguredLocation.read(point.asString()));
            assertEquals(point, ConfiguredLocation.read(LocationConfig.toMap(point)));
            assertEquals(
                    new ConfiguredLocation(entry.getValue(), 1, 2, 3, 0, 0),
                    ConfiguredLocation.read(entry.getKey() + ":1:2:3"));
        }
        assertNull(ConfiguredLocation.read("1:2:3").world());
        assertEquals(
                "world",
                ConfiguredLocation.read(
                                java.util.Map.of(
                                        "world",
                                        "minecraft:overworld",
                                        "world_key",
                                        "other",
                                        "x",
                                        1,
                                        "y",
                                        2,
                                        "z",
                                        3))
                        .world());
    }

    @Test
    void paperEmitsPlainNumbersInSectionsAndLists() throws Exception {
        var yaml = new YamlConfiguration();
        var point =
                new ConfiguredLocation("minecraft:bingo", 0.0001, -0.0, 128, 29.5f, -2.8935075E-4f);
        LocationConfig.writeCoordinates(yaml, "spawn", point);
        LocationConfig.writeList(
                yaml,
                "points",
                java.util.List.of(
                        point.withoutWorld(),
                        new ConfiguredLocation(
                                null,
                                0.8273746128188956,
                                82.69999998807907,
                                -1.23455,
                                1.005f,
                                -1.005f)));
        VectorConfig.writeList(yaml, "vectors", java.util.List.of(point.toVector()));
        var saved = yaml.saveToString();
        assertFalse(saved.contains("!!") || saved.contains("E-") || saved.contains("-0.0"), saved);
        assertTrue(saved.contains("x: 0.0001"), saved);
        var loaded = new YamlConfiguration();
        loaded.loadFromString(saved);
        assertEquals(
                java.util.List.of("world", "x", "y", "z", "yaw", "pitch"),
                new java.util.ArrayList<>(loaded.getConfigurationSection("spawn").getKeys(false)));
        assertEquals(
                new ConfiguredLocation("bingo", 0.0001, 0, 128, 29.5f, 0),
                ConfiguredLocation.read(loaded.get("spawn")));
        var points = LocationConfig.readList(loaded.getList("points"));
        assertEquals(
                new ConfiguredLocation(null, 0.8274, 82.7, -1.2346, 1.01f, -1.01f),
                points.getLast());
        assertEquals(0.0001, VectorConfig.read(loaded.getList("vectors").getFirst()).getX());
        assertEquals(
                java.util.List.of("x", "y", "z"),
                new java.util.ArrayList<>(loaded.getMapList("vectors").getFirst().keySet()));
    }
}
