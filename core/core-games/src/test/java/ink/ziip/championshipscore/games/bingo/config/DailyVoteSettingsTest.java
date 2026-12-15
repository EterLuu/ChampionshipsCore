package ink.ziip.championshipscore.games.bingo.config;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;

class DailyVoteSettingsTest {
    @Test
    void readsTheCentralVoteAndConvertsPercentToProbability() {
        var config = BundledYaml.load("games.yml");
        var before = DailyVoteSettings.from(GamesConfig.parse(config).bingo().rules());
        config.set("games.Bingo.rules.daily-vote.seconds", 47);
        config.set("games.Bingo.rules.daily-vote.genesis-seconds", 61);
        config.set("games.Bingo.rules.daily-vote.genesis-options", 72);
        config.set("games.Bingo.rules.remix.enabled", false);
        config.set("games.Bingo.rules.remix.chance", 2);
        assertEquals(
                new DailyVoteSettings(47, 61, 72, false, 0.02),
                DailyVoteSettings.from(GamesConfig.parse(config).bingo().rules()));
        assertEquals(new DailyVoteSettings(15, 15, 3, true, 0.15), before);
    }
}
