package ink.ziip.championshipscore.games.hotycodydusky.config;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

class HotyCodyDuskyConfigTest {
    @Test
    void pearlRequiresExplicitOptInAndHeightIsRelativeToBasinOrigin() throws Exception {
        var config = new HotyCodyDuskyConfig(allocate(TestPlugin.class), "height");
        assertFalse(config.pearlEnabled());
        config.setItemAllowlist(List.of("PEARL"));
        assertTrue(config.pearlEnabled());
        assertTrue(config.belowCeiling(60, 71.99));
        assertFalse(config.belowCeiling(60, 72));
        config.setCeilingOffset(6);
        assertFalse(config.belowCeiling(-30, -24));
        assertTrue(config.belowCeiling(-30, -25));
    }

    @Test
    void existingSquareOriginsAndTheirDistinctHeightBoundsRemainOneMap() throws Exception {

        var plugin = allocate(TestPlugin.class);
        var config = new HotyCodyDuskyConfig(plugin, "area");
        var yaml = new YamlConfiguration();
        var layout = yaml.createSection("replication");
        VectorConfig.writeList(
                layout,
                "origins",
                List.of(
                        new Vector(-32, 60, -36),
                        new Vector(-32, 60, -182),
                        new Vector(115, 60, -182),
                        new Vector(115, 60, -36)));
        config.setCopyLayout(layout);
        config.setCopies(4);
        config.setCopySize(new Vector(62, 25, 66));
        config.setCopyBounds(
                List.of(
                        bounds(-32, -36, 84),
                        bounds(-32, -182, 83),
                        bounds(115, -182, 80),
                        bounds(115, -36, 81)));
        assertEquals(new Vector(147, 0, -146), config.getCopyGrid().delta(2));
        assertEquals(
                List.of(85D, 84D, 81D, 82D),
                config.getCopyBoxes().stream().map(box -> box.getMaxY()).toList());
        assertEquals(4, config.getCopyBoxes().size());
    }

    @Test
    void explicitPrebuiltBoxesNeedNoGeneratedRowOrSchematicSize() throws Exception {
        var c = new HotyCodyDuskyConfig(allocate(TestPlugin.class), "prebuilt");
        c.setCopies(2);
        c.setCopyBounds(List.of(bounds(0, 0, 84), bounds(0, 100, 81)));
        c.setSpawnPoints(
                List.of(
                        new ConfiguredLocation(null, 5, 65, 5, 0f, 0f),
                        new ConfiguredLocation(null, 5, 65, 105, 0f, 0f)));
        assertTrue(c.isPrebuilt());
        assertDoesNotThrow(c::validateLayout);
        assertEquals(new Vector(0, 0, 100), c.getCopyGrid().delta(1));
        c.setSpawnPoints(
                List.of(
                        new ConfiguredLocation(null, 5, 65, 5, 0f, 0f),
                        new ConfiguredLocation(null, 5, 65, 5, 0f, 0f)));
        assertThrows(IllegalArgumentException.class, c::validateLayout);
    }

    @Test
    void incompleteCopyDefinitionsRemainDrafts() throws Exception {

        var plugin = allocate(TestPlugin.class);
        var config = new HotyCodyDuskyConfig(plugin, "area");
        assertFalse(config.isPrepareReady());
        assertNull(config.getPlayerSpawnPoint());
        config.setCopies(4);
        config.setCopySize(new Vector(62, 25, 66));
        config.setCopyBounds(List.of(bounds(-32, -36, 84)));
        assertThrows(IllegalArgumentException.class, config::getCopyBoxes);
    }

    @Test
    void heightCoversEveryOriginItemAndMeteorUntilExplicitlyOverridden() throws Exception {
        var c = new HotyCodyDuskyConfig(allocate(TestPlugin.class), "basin");
        c.setCopies(2);
        c.setCopyLayoutOrigin(new Vector(0, 48, 0));
        c.setCopySize(new Vector(50, 96, 50));
        c.setCopyLayoutStep(new Vector(128, 3, 0));
        c.setSpawnPoints(
                List.of(
                        new ConfiguredLocation(null, 1, 70, 1, 0, 0),
                        new ConfiguredLocation(null, 129, 83, 1, 0, 0)));
        assertEquals(48, c.maxPlayableHeightAboveOrigin());
        c.setItemSpawns(List.of(new Vector(1, 35, 1)));
        assertEquals(51, c.maxPlayableHeightAboveOrigin());
        c.setMeteorSpawns(List.of(new Vector(1, 37.2, 1)));
        assertEquals(54, c.maxPlayableHeightAboveOrigin());
        c.setSafeFloorOffset(21);
        assertDoesNotThrow(c::validateLayout);
        c.setCeilingOffset(38);
        assertDoesNotThrow(c::validateLayout);
        c.setSafeFloorOffset(22);
        assertThrows(IllegalArgumentException.class, c::validateLayout);
        c.setSafeFloorOffset(14);
        c.setCeilingOffset(35);
        assertThrows(IllegalArgumentException.class, c::validateLayout);
        c.setItemSpawns(List.of());
        assertThrows(IllegalArgumentException.class, c::validateLayout);
        c.setMeteorSpawns(List.of());
        c.setCeilingOffset(32);
        assertFalse(c.belowCeiling(51, 83));
        assertThrows(IllegalArgumentException.class, c::validateLayout);
    }

    private static Map<String, Object> bounds(int x, int z, int y) {
        return Map.of(
                "pos1",
                VectorConfig.toMap(new Vector(x, 60, z)),
                "pos2",
                VectorConfig.toMap(new Vector(x + 61, y, z + 65)));
    }
}
