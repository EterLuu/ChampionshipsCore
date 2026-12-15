package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

class TemplateConfigNormalizerTest {
    @Test
    void alignsLegacyRevisionOnlyWhenExpectedAndPrepareExists() {
        var yaml = new YamlConfiguration();
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml, 1));
        assertFalse(yaml.contains("prepare"));

        yaml.set("prepare.revision", 12);
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml, null));
        assertEquals(12, yaml.get("prepare.revision"));
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(yaml, 1));
        assertEquals(1, yaml.get("prepare.revision"));
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml, 1));

        yaml.set("prepare.revision", null);
        yaml.set("world-name", "old");
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(yaml, 0));
        assertFalse(yaml.contains("world-name"));
        assertEquals(0, yaml.get("prepare.revision"));
    }

    @Test
    void normalizesRawSectionsNestedCollectionsAndStringsExactlyOnce() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.loadFromString(
                """
                world-name: old
                spawn: {world: old, world_key: 'minecraft:old', x: 2, y: 64, z: 3.5, yaw: 45}
                nested:
                  target: minecraft:old:-0.00:1.50:3E2:45.0:-2
                  points: ['old:1:2:3:4:5', 'minecraft:old:6:7:8:9:0']
                """);
        yaml.set(
                "rows",
                List.of(
                        Map.of(
                                "points",
                                List.of(
                                        Map.of(
                                                "x",
                                                1,
                                                "y",
                                                2,
                                                "z",
                                                3,
                                                "world",
                                                "old",
                                                "world_key",
                                                "minecraft:old"),
                                        "test/map-1.2:10:20:30:40:50"))));
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(yaml));
        assertFalse(yaml.contains("world-name"));
        assertEquals(
                Map.of("x", 2, "y", 64, "z", 3.5, "yaw", 45),
                yaml.getConfigurationSection("spawn").getValues(false));
        assertEquals("-0.00:1.50:3E2:45.0:-2", yaml.getString("nested.target"));
        assertEquals(List.of("1:2:3:4:5", "6:7:8:9:0"), yaml.getStringList("nested.points"));
        assertEquals(
                List.of(
                        Map.of(
                                "points",
                                List.of(Map.of("x", 1, "y", 2, "z", 3), "10:20:30:40:50"))),
                yaml.getList("rows"));
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml));
    }

    @Test
    void ignoresVectorsMetadataOtherGrammarsAndNonFiniteValues() {
        var yaml = new YamlConfiguration();
        var vector = Map.of("==", "Vector", "x", 1, "y", 2, "z", 3, "world", "legacy");
        yaml.createSection("vector", vector);
        yaml.set("vectors", List.of(vector));
        yaml.set("metadata.world", "old:1:2:3:4:5");
        yaml.set("metadata.world_key", "old:1:2:3:4:5");
        yaml.set("metadata.world-name", "old:1:2:3:4:5");
        yaml.set("shrink-time", List.of("660:630:150:126"));
        yaml.set("colors", List.of("-36:93:-39"));
        yaml.set(
                "misc",
                List.of(
                        "2026-12-14T12:34:56Z",
                        "4d75be3e-4058-4329-a685-43b197fe717a",
                        "{\"point\":\"old:1:2:3:0:0\"}",
                        "minecraft:stone",
                        "1:2:3:4:5",
                        "12:1:2:3:4:5",
                        "-2.0e3:1:2:3:4:5",
                        "ns:123:1:2:3:4:5",
                        "bad world:1:2:3:4:5",
                        ":1:2:3:4:5",
                        "ns::1:2:3:4:5",
                        "old:NaN:2:3:4:5",
                        "old:1:2:Infinity:4:5",
                        "old:1:2:3:1e100:5",
                        "old:1:2:3:4:bad"));
        var before = yaml.saveToString();
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml));
        assertEquals(before, yaml.saveToString());
    }

    @Test
    void removesOnlyTheMaterialManifestWorld() {
        var yaml = new YamlConfiguration();
        yaml.set("map", "shopping");
        yaml.set("world", "old");
        yaml.set("totals.materials.minecraft:stone", 42);
        assertTrue(TemplateConfigNormalizer.normalizeBuildMartMaterialManifest(yaml));
        assertFalse(yaml.contains("world"));
        assertEquals("shopping", yaml.getString("map"));
        assertEquals(42, yaml.getInt("totals.materials.minecraft:stone"));
        assertFalse(TemplateConfigNormalizer.normalizeBuildMartMaterialManifest(yaml));
    }
}
