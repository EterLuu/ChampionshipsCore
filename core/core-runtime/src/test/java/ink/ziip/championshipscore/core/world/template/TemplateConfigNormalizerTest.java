package ink.ziip.championshipscore.core.world.template;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;

class TemplateConfigNormalizerTest {
    @Test
    void alignsRevisionAndNormalizesNestedMappingsOnce() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.loadFromString(
                """
                dont-edit-this: {version: 2}
                prepare: {revision: 9}
                spawns:
                  spectator: {pitch: -12.345, yaw: 23.456, z: 1, y: 2, x: 1.123456}
                entries:
                  - pos1: {z: 0, y: 4.123456, x: 2}
                shrink-time: ['210:5:0:142']
                """);
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(yaml, 2));
        assertEquals(2, yaml.getInt("prepare.revision"));
        assertEquals(
                List.of("x", "y", "z", "yaw", "pitch"),
                List.copyOf(yaml.getConfigurationSection("spawns.spectator").getKeys(false)));
        assertEquals(1.1235, yaml.getDouble("spawns.spectator.x"));
        assertEquals(-12.35, yaml.getDouble("spawns.spectator.pitch"));
        assertTrue(yaml.saveToString().contains("4.1235"));
        assertEquals(List.of("210:5:0:142"), yaml.getStringList("shrink-time"));
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml, 2));
    }

    @Test
    void borderCenterKeepsRotationWhileRegionCentersStayVectors() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.loadFromString(
                """
                dont-edit-this: {version: 2}
                border:
                  center: {yaw: 90, x: 2.5, y: 64, z: -1.5, pitch: -5}
                region:
                  center: {z: 2, x: 0, y: 1}
                """);
        assertTrue(TemplateConfigNormalizer.normalizeMapYaml(yaml));
        assertEquals(
                List.of("x", "y", "z", "yaw", "pitch"),
                List.copyOf(yaml.getConfigurationSection("border.center").getKeys(false)));
        assertEquals(
                List.of("x", "y", "z"),
                List.copyOf(yaml.getConfigurationSection("region.center").getKeys(false)));
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(yaml));
        yaml.set("region.center.yaw", 0);
        yaml.set("region.center.pitch", 0);
        assertThrows(
                IllegalArgumentException.class,
                () -> TemplateConfigNormalizer.normalizeMapYaml(yaml));
    }

    @Test
    void rejectsOtherVersionsAndNonLocalTemplates() throws Exception {
        var yaml = new YamlConfiguration();
        for (Object version : java.util.Arrays.asList(null, 0, 1, 28, "1", 1.5)) {
            yaml.set("dont-edit-this.version", version);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> TemplateConfigNormalizer.normalizeMapYaml(yaml));
            assertEquals(version, yaml.get("dont-edit-this.version"));
        }
        yaml.loadFromString(
                "dont-edit-this: {version: 2}\n"
                    + "spawns: {spectator: {world: bingo, x: 0, y: 1, z: 2, yaw: 3, pitch: 4}}");
        assertThrows(
                IllegalArgumentException.class,
                () -> TemplateConfigNormalizer.normalizeMapYaml(yaml));
        TemplateConfigNormalizer.normalizeMapYaml(GameTypeEnum.Bingo, yaml, null);
        yaml.set("spawns.spectator", "1:2:3:0:0");
        assertThrows(
                IllegalArgumentException.class,
                () -> TemplateConfigNormalizer.normalizeMapYaml(yaml));
    }
}
