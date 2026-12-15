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
        record Example(String world, String raw, Location expected) {}
        var examples =
                java.util.List.of(
                        new Example(
                                "frostbite_sample_a",
                                "frostbite_sample_a:1024.5:13:-2048.5:180:0",
                                new Location(null, 1024.5, 13, -2048.5, 180F, 0F)),
                        new Example(
                                "frostbite_sample_b",
                                "frostbite_sample_b:150.5:124:850.5:0:0",
                                new Location(null, 150.5, 124, 850.5, 0F, 0F)),
                        new Example(
                                "frostbite_sample_b",
                                "frostbite_sample_b:100.5:124:900.5:-130:0",
                                new Location(null, 100.5, 124, 900.5, -130F, 0F)),
                        new Example(
                                "frostbite",
                                "frostbite:78.5:91.0:36.5:90.135254:2.604332",
                                new Location(null, 78.5, 91.0, 36.5, 90.135254F, 2.604332F)));
        for (Example example : examples) {
            assertEquals(
                    example.expected(),
                    FrostbiteConfig.parsePoint(example.raw(), example.world()),
                    example.raw());
        }
    }

    @Test
    void rejectsMalformedPointsAndInvalidValues() {
        for (String raw :
                new String[] {
                    null,
                    "",
                    "78.5 91.0",
                    "1024.5 13 -2048.5 180",
                    "78.5 91.0 36.5 0 0",
                    "NaN 91 36.5",
                    "78.5 Infinity 36.5",
                    "78.5 91 36.5 Infinity",
                    "78.5 91 36.5 invalid",
                    "other:78.5:91:36.5:0:0",
                    "frostbite:78.5:91:36.5:0",
                    "frostbite:NaN:91:36.5:0:0",
                    "frostbite:78.5:91:36.5:Infinity:0"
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
