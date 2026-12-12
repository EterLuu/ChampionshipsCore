package ink.ziip.championshipscore.api.game.bingo.config;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.model.GameRunMode;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class BingoConfigTest {
    @Test
    void bothExecutorsFreezeTheSameStartSettingsForEachMode() throws Exception {
        var config = allocate(BingoConfig.class);
        var effects = new ArrayList<>(List.of("night_vision:1"));
        config.setPrepareTime(12);
        config.setScatterRadius(97);
        config.setScatterJitter(15);
        config.setScatterMaxTries(18);
        config.setPermanentEffects(effects);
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
        config.setPrepareTime(16);
        assertEquals(List.of("night_vision:1"), frozen.permanentEffects());
        assertEquals(12, frozen.preparationSeconds());
    }

    @Test
    void invalidPreparationAndSearchBoundsFailBeforePlacement() throws Exception {
        var config = allocate(BingoConfig.class);
        config.setPermanentEffects(List.of());
        config.setScatterMaxTries(16);
        config.setScatterRadius(128);
        assertThrows(IllegalArgumentException.class, () -> config.startRules(GameRunMode.DAILY));
        config.setPrepareTime(7);
        config.setScatterJitter(-1);
        assertThrows(IllegalArgumentException.class, () -> config.startRules(GameRunMode.GAME));
        config.setScatterJitter(0);
        assertEquals(0, config.startRules(GameRunMode.GAME).scatterJitter());
        config.setScatterMaxTries(0);
        assertThrows(IllegalArgumentException.class, () -> config.startRules(GameRunMode.GAME));
        assertEquals(40, config.startRules(GameRunMode.DAILY).scatterMaxTries());
    }
}
