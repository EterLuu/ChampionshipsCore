package ink.ziip.championshipscore.games.sulfursoccer.support;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;

import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;

import java.util.List;

public final class SulfurSoccerTestFixtures {
    private SulfurSoccerTestFixtures() {}

    public static SulfurSoccerConfig config() throws Exception {

        var plugin = allocate(ink.ziip.championshipscore.support.TestPlugin.class);
        var config = new SulfurSoccerConfig(plugin, "soccer");
        var yaml = new YamlConfiguration();
        config.bindActiveRuntimeWorld("soccer");
        ink.ziip.championshipscore.support.TestObjects.set(
                plugin,
                "server",
                ink.ziip.championshipscore.support.TestObjects.proxy(
                        org.bukkit.Server.class, (self, method, args) -> null));
        var field = BaseConfigurationFile.class.getDeclaredField("configuration");
        field.setAccessible(true);
        field.set(config, yaml);
        config.setAreaPos1(new Vector(-20, 0, -10));
        config.setAreaPos2(new Vector(20, 8, 10));
        config.setRightAreaPos1(new Vector(0, 0, -10));
        config.setRightAreaPos2(new Vector(20, 8, 10));
        config.setLeftAreaPos1(new Vector(-20, 0, -10));
        config.setLeftAreaPos2(new Vector(-1, 8, 10));
        config.setRightGoalPos1(new Vector(18, 0, -2));
        config.setRightGoalPos2(new Vector(20, 3, 2));
        config.setLeftGoalPos1(new Vector(-20, 0, -2));
        config.setLeftGoalPos2(new Vector(-18, 3, 2));
        config.setRightSpawnPoints(
                List.of(
                        new ConfiguredLocation("soccer", 4, 1, 0, 90f, 0f),
                        new ConfiguredLocation("soccer", 6, 1, 0, 90f, 0f),
                        new ConfiguredLocation("soccer", 8, 1, 0, 90f, 0f),
                        new ConfiguredLocation("soccer", 10, 1, 0, 90f, 0f)));
        config.setLeftSpawnPoints(
                List.of(
                        new ConfiguredLocation("soccer", -4, 1, 0, -90f, 0f),
                        new ConfiguredLocation("soccer", -6, 1, 0, -90f, 0f),
                        new ConfiguredLocation("soccer", -8, 1, 0, -90f, 0f),
                        new ConfiguredLocation("soccer", -10, 1, 0, -90f, 0f)));
        config.setBallSpawnPoint(new Location(null, 0, 1, 0));
        config.setSpectatorSpawnPoint(new Location(null, 0, 10, 0));
        return config;
    }
}
