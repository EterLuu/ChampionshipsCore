package ink.ziip.championshipscore.games.buildmart.config;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

class BuildMartJumpPadConfigTest {
    @Test
    void jumpPadCoordinatesLoadSaveAndAnExplicitlyEmptyListClearsOldSelections() throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "logger", Logger.getAnonymousLogger());
        var config = new BuildMartConfig(plugin, "pads");
        var yaml = BundledYaml.load(config.getResourceName());

        yaml.set(
                "jump-pads",
                List.of(
                        Map.of(
                                "pos1",
                                Map.of("x", 12, "y", 101, "z", 22),
                                "pos2",
                                Map.of("x", 15, "y", 101, "z", 25))));
        yaml.set("custom", "preserved");
        yaml.set("jump-pad-target-y", 172.5);
        config.bindActiveRuntimeWorld("buildmart_area");
        config.restoreRuntimeConfiguration(yaml.saveToString());
        assertEquals(1, config.getJumpPads().size());
        assertEquals(new Vector(12, 101, 22), config.getJumpPads().getFirst().min());
        assertEquals(new Vector(15, 101, 25), config.getJumpPads().getFirst().max());
        config.saveCustomOptions();
        yaml = config.getConfiguration();
        assertEquals(1, yaml.getMapList("jump-pads").size());
        assertEquals("preserved", yaml.getString("custom"));
        config.restoreRuntimeConfiguration(yaml.saveToString());
        World world =
                (World)
                        Proxy.newProxyInstance(
                                World.class.getClassLoader(),
                                new Class<?>[] {World.class},
                                (proxy, method, args) ->
                                        method.getName().equals("getName")
                                                ? "buildmart_area"
                                                : null);
        assertTrue(config.isInJumpPadFlightPath(new Location(world, 19, 170, 23)));
        assertTrue(config.isInJumpPadFlightPath(new Location(world, 13, 173.5, 23)));
        assertFalse(config.isInJumpPadFlightPath(new Location(world, 13, 173.6, 23)));
        // An explicitly emptied list must not keep the previously loaded selections.
        yaml.set("jump-pads", List.of());
        config.restoreRuntimeConfiguration(yaml.saveToString());
        assertTrue(config.getJumpPads().isEmpty());
    }

    @Test
    void targetIsRequiredAboveEveryPadAndClearsOnReload() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var logger = mock(Logger.class);
        set(plugin, "logger", logger);
        var config = new BuildMartConfig(plugin, "pads");
        var yaml = BundledYaml.load(config.getResourceName());
        for (var keys : List.of(BuildMartConfig.BASE_POINTS, BuildMartConfig.BASE_BUTTONS))
            for (var key : keys)
                yaml.set("base." + key, Map.of("x", 1, "y", 2, "z", 3, "yaw", 0, "pitch", 0));
        yaml.set("prepare.published", true);
        yaml.set("prepare.dirty", false);
        config.restoreRuntimeConfiguration(yaml.saveToString());
        assertTrue(config.isPrepareReady());
        var corner = Map.of("x", 1, "y", 10, "z", 1);
        yaml.set("jump-pads", List.of(Map.of("pos1", corner, "pos2", corner)));
        yaml.set("jump-pad-target-y", 13.5);
        config.restoreRuntimeConfiguration(yaml.saveToString());
        assertTrue(config.isPrepareReady());
        assertEquals(13.5, config.getJumpPadTargetY());
        for (Object bad : new Object[] {null, 11, "bad", Double.NaN}) {
            yaml.set("jump-pad-target-y", bad);
            config.restoreRuntimeConfiguration(yaml.saveToString());
            assertFalse(config.isPrepareReady());
        }
        verify(logger, times(4))
                .severe(
                        argThat(
                                (String text) ->
                                        text.contains("pads")
                                                && text.contains("jump-pad-target-y")));
    }

    @Test
    void malformedBaseIslandsAndSnapshotsReportEachPath() throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "logger", Logger.getAnonymousLogger());
        var config = new BuildMartConfig(plugin, "editing");
        var yaml = BundledYaml.load(config.getResourceName());
        var corner = Map.of("x", 1, "y", 10, "z", 1);
        yaml.set("material-islands", List.of(Map.of("id", "unknown", "center", corner)));
        yaml.set("material-zones", List.of(Map.of("snapshot-id", "bad", "pos1", corner)));
        config.loadFromConfiguration(yaml);
        assertTrue(
                config.getRejectedSettings()
                        .containsAll(
                                List.of(
                                        "base.portal",
                                        "base.golden-submit",
                                        "material-islands[0].id",
                                        "material-zones[0].snapshot-id",
                                        "material-zones[0].pos2")));
    }
}
