package ink.ziip.championshipscore.games.bingo.config;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class BingoConfigTest {
    @Test
    void bothExecutorsFreezeTheSameStartSettingsForEachMode() throws Exception {
        var config =
                new BingoConfig(
                        allocate(ink.ziip.championshipscore.support.TestPlugin.class), "bingo");
        var effects = new ArrayList<>(List.of("night_vision:1"));
        BundledYaml.settings(
                config,
                Map.of(
                        "Bingo.rules.prepare-time",
                        12,
                        "Bingo.presets.bingo.scatter-radius",
                        97,
                        "Bingo.presets.bingo.scatter-jitter",
                        15,
                        "Bingo.presets.bingo.scatter-max-tries",
                        18,
                        "Bingo.presets.bingo.permanent-effects",
                        effects));
        for (var mode : GameRunMode.values()) {
            var rules = config.startRules(mode);
            boolean daily = mode == GameRunMode.DAILY;
            assertEquals(12, rules.preparationSeconds());
            assertEquals(5, rules.finalCountdownSeconds());
            assertEquals(180, rules.pvpGraceSeconds());
            assertEquals(daily ? 180 : 97, rules.scatterRadius());
            assertEquals(daily ? 32 : 15, rules.scatterJitter());
            assertEquals(daily ? 40 : 18, rules.scatterMaxTries());
            assertEquals(daily ? List.of() : effects, rules.permanentEffects());
        }
        var frozen = config.startRules(GameRunMode.EVENT);
        effects.clear();
        BundledYaml.settings(config, Map.of("Bingo.rules.prepare-time", 16));
        assertEquals(List.of("night_vision:1"), frozen.permanentEffects());
        assertEquals(12, frozen.preparationSeconds());
    }

    @Test
    void invalidPreparationAndSearchBoundsFailBeforePlacement() throws Exception {
        var config =
                new BingoConfig(
                        allocate(ink.ziip.championshipscore.support.TestPlugin.class), "bingo");
        assertEquals(900, config.getTimer());
        for (var key : List.of("timer", "scatter-jitter", "scatter-radius", "scatter-max-tries")) {
            var yaml = BundledYaml.load("games.yml");
            yaml.set("games.Bingo.presets.bingo." + key, -1);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> ink.ziip.championshipscore.core.config.GamesConfig.parse(yaml),
                    key);
        }
        assertEquals(40, config.startRules(GameRunMode.DAILY).scatterMaxTries());
    }
}
