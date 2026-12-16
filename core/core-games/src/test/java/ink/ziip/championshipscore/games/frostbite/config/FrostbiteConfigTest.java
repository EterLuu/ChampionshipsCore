package ink.ziip.championshipscore.games.frostbite.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ink.ziip.championshipscore.support.BundledYaml;

import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;

class FrostbiteConfigTest {
    @Test
    void canonicalPointsPreserveEveryCoordinateAndPositiveNegativeOrFractionalRotation() {
        record Example(String world, Object raw, Location expected) {}
        var examples =
                java.util.List.of(
                        new Example(
                                "frostbite_frosty_fjord",
                                java.util.Map.of(
                                        "world",
                                        "frostbite_frosty_fjord",
                                        "x",
                                        1211.5,
                                        "y",
                                        13,
                                        "z",
                                        -2313.5,
                                        "yaw",
                                        180,
                                        "pitch",
                                        0),
                                new Location(null, 1211.5, 13, -2313.5, 180F, 0F)),
                        new Example(
                                "frostbite_glacial_keep",
                                java.util.Map.of(
                                        "world",
                                        "frostbite_glacial_keep",
                                        "x",
                                        199.5,
                                        "y",
                                        124,
                                        "z",
                                        933.5,
                                        "yaw",
                                        0,
                                        "pitch",
                                        0),
                                new Location(null, 199.5, 124, 933.5, 0F, 0F)),
                        new Example(
                                "frostbite_glacial_keep",
                                java.util.Map.of(
                                        "world",
                                        "frostbite_glacial_keep",
                                        "x",
                                        137.5,
                                        "y",
                                        124,
                                        "z",
                                        905.5,
                                        "yaw",
                                        -130,
                                        "pitch",
                                        0),
                                new Location(null, 137.5, 124, 905.5, -130F, 0F)),
                        new Example(
                                "frostbite",
                                java.util.Map.of(
                                        "world",
                                        "frostbite",
                                        "x",
                                        88.5,
                                        "y",
                                        91.0,
                                        "z",
                                        26.5,
                                        "yaw",
                                        90.135254,
                                        "pitch",
                                        2.604332),
                                new Location(null, 88.5, 91.0, 26.5, 90.135254F, 2.604332F)));
        for (Example example : examples) {
            assertEquals(
                    example.expected(),
                    FrostbiteConfig.parsePoint(example.raw(), example.world()),
                    example.raw().toString());
        }
    }

    @Test
    void rejectsMalformedPointsAndInvalidValues() {
        for (String raw :
                new String[] {
                    null,
                    "",
                    "88.5 91.0",
                    "1211.5 13 -2313.5 180",
                    "88.5 91.0 26.5 0 0",
                    "NaN 91 26.5",
                    "88.5 Infinity 26.5",
                    "88.5 91 26.5 Infinity",
                    "88.5 91 26.5 invalid",
                    "other:88.5:91:26.5:0:0",
                    "frostbite:88.5:91:26.5:0",
                    "frostbite:NaN:91:26.5:0:0",
                    "frostbite:88.5:91:26.5:Infinity:0"
                }) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> FrostbiteConfig.parsePoint(raw, "frostbite"));
        }
    }

    @Test
    void frostbiteDefaultTemplatesUseAdventureIntroductionMode() {
        for (String resource :
                List.of("frostbite-conquest/map.yml", "frostbite-showdown/map.yml")) {
            YamlConfiguration area = BundledYaml.load(resource);
            assertEquals("ADVENTURE", area.getString("spawns.introduction-game-mode"), resource);
        }
    }
}
