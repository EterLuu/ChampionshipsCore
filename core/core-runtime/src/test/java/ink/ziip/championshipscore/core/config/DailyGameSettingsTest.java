package ink.ziip.championshipscore.core.config;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.daily.DailyGameRegistry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;

class DailyGameSettingsTest {
    @Test
    void allAdaptersHaveSettingsAndOnlySupportedGamesAreEnabled() {
        var games = GamesConfig.parse(BundledYaml.load("games.yml"));
        for (var game : GameTypeEnum.values()) {
            var entry = games.entry(game);
            assertNotNull(entry.daily());
            if (entry.dailyEnabled()) assertTrue(DailyGameRegistry.supportedGames().contains(game));
        }
        assertEquals(
                5,
                games.entries().values().stream()
                        .filter(GamesConfigSnapshot.GameEntry::dailyEnabled)
                        .count());
        assertEquals(2, games.entry(GameTypeEnum.AceRace).daily().concurrentInstances());
    }

    @Test
    void reloadDoesNotMutatePreviousSettings() {
        var config = BundledYaml.load("games.yml");
        var first = GamesConfig.parse(config);
        config.set("games.AceRace.daily.min-players", 6);
        var second = GamesConfig.parse(config);
        assertEquals(1, first.entry(GameTypeEnum.AceRace).daily().rules().minPlayers());
        assertEquals(6, second.entry(GameTypeEnum.AceRace).daily().rules().minPlayers());
        assertThrows(UnsupportedOperationException.class, first.entries()::clear);
    }

    @Test
    void rejectsInvalidCapacitySoloTeamsAndPlayerLimits() {
        for (String key :
                java.util.List.of(
                        "min-players",
                        "max-players",
                        "team-size",
                        "teams",
                        "countdown-seconds",
                        "concurrent-instances")) {
            var yaml = BundledYaml.load("games.yml");
            yaml.set(
                    "games.LaserShowdown.daily." + key,
                    switch (key) {
                        case "max-players", "teams" -> 100;
                        case "team-size" -> 4;
                        case "concurrent-instances" -> 0;
                        default -> 1;
                    });
            assertThrows(IllegalArgumentException.class, () -> GamesConfig.parse(yaml), key);
        }
    }
}
