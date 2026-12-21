package ink.ziip.championshipscore.core.config;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.daily.DailyGameRegistry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;

class DailyGameSettingsTest {
    @Test
    void targetedReloadChangesOnlyFutureWorldSettings(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var games =
                new GamesConfig(
                        org.mockito.Mockito.mock(
                                ink.ziip.championshipscore.core.RuntimePlugin.class));
        games.configurationPath = dir.resolve("games.yml");
        games.loadFromConfiguration(BundledYaml.load("games.yml"));
        var old = games.snapshot();
        var incoming = BundledYaml.load("games.yml");
        var path = "games.MineHunt.rules.";
        incoming.set(path + "preference-seconds", 10);
        incoming.set(path + "hunter-freeze-seconds", 7);
        incoming.set("games.MineHunt.world.overworld.border", 8000);
        incoming.set("games.MineHunt.world.nether.border", 3000);
        incoming.set("games.MineHunt.world.end.border", 7000);
        incoming.set("games.MineHunt.world.overworld.pregen-radius", 500);
        incoming.set("games.MineHunt.world.nether.pregen-radius", 160);
        incoming.set("games.MineHunt.world.end.pregen-radius", 80);
        incoming.save(games.configurationPath.toFile());
        games.reloadMineHuntWorlds();
        var next = games.snapshot();
        assertEquals(6000, old.mineHunt().borders().overworldDiameter());
        assertEquals(
                new ink.ziip.championshipscore.protocol.model.WorldBorderSpec(
                        8000, 3000, 7000, 500, 160, 80),
                next.mineHunt().borders());
        assertEquals(old.mineHunt().settings(), next.mineHunt().settings());
        assertEquals(15, next.mineHunt().preferenceSeconds());
        incoming.set("games.MineHunt.world.nether.pregen-radius", 5000);
        incoming.save(games.configurationPath.toFile());
        assertThrows(IllegalArgumentException.class, games::reloadMineHuntWorlds);
        assertSame(next, games.snapshot());
    }

    @Test
    void allAdaptersHaveSettingsAndOnlySupportedGamesAreEnabled() {
        var games = GamesConfig.parse(BundledYaml.load("games.yml"));
        for (var game : GameTypeEnum.values()) {
            var entry = games.entry(game);
            assertNotNull(entry.daily());
            if (entry.dailyEnabled()) assertTrue(DailyGameRegistry.supportedGames().contains(game));
        }
        assertEquals(
                6,
                games.entries().values().stream()
                        .filter(GamesConfigSnapshot.GameEntry::dailyEnabled)
                        .count());
        assertEquals(2, games.entry(GameTypeEnum.AceRace).daily().concurrentInstances());
    }

    @Test
    void mineHuntFreezesThreeDimensionProfilesAndRejectsInvalidReloads() {
        var yaml = BundledYaml.load("games.yml");
        var games = GamesConfig.parse(yaml);
        var entry = games.entry(GameTypeEnum.MineHunt);
        assertTrue(entry.dailyEnabled());
        assertEquals(2, entry.daily().rules().minPlayers());
        assertEquals(1, entry.daily().concurrentInstances());
        assertEquals(3, games.mineHunt().huntersPerRunner());
        assertEquals(
                ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings.defaults(),
                games.mineHunt().settings());
        String root = "games.MineHunt.rules.";
        yaml.set(root + "preference-seconds", 10);
        yaml.set("games.MineHunt.world.nether.border", 3000);
        yaml.set("games.MineHunt.world.end.pregen-radius", 96);
        var changed = GamesConfig.parse(yaml).mineHunt();
        assertEquals(10, changed.preferenceSeconds());
        assertEquals(3000, changed.borders().netherDiameter());
        assertEquals(96, changed.borders().endRadius());
        assertEquals(
                ink.ziip.championshipscore.protocol.model.WorldBorderSpec.defaults(
                        ink.ziip.championshipscore.protocol.GameType.MINEHUNT),
                games.mineHunt().borders());
        yaml.set("games.MineHunt.world.nether.pregen-radius", 1600);
        assertThrows(IllegalArgumentException.class, () -> GamesConfig.parse(yaml));
    }

    @Test
    void mineHuntRejectsBadPerDimensionProfilesAndInvalidRuleSettings() {
        java.util.Map.<String, Object>of(
                        "world.overworld.border",
                        400,
                        "world.nether.border",
                        -1,
                        "world.end.border",
                        200,
                        "world.overworld.pregen-radius",
                        3001,
                        "world.nether.pregen-radius",
                        1001,
                        "world.end.pregen-radius",
                        -1,
                        "piglin-pearl-chance",
                        1.2,
                        "hunters-per-runner",
                        0,
                        "preference-seconds",
                        0,
                        "compass-interval-ticks",
                        0)
                .forEach(
                        (key, value) -> {
                            var yaml = BundledYaml.load("games.yml");
                            yaml.set(
                                    "games.MineHunt."
                                            + (key.startsWith("world.") ? key : "rules." + key),
                                    value);
                            assertThrows(
                                    IllegalArgumentException.class,
                                    () -> GamesConfig.parse(yaml),
                                    key);
                        });
    }

    @Test
    void mineHuntRejectsFormalMapsAndUnusableDailyLimits() {
        java.util.Map.<String, Object>of(
                        "formal-maps",
                        java.util.List.of("arena"),
                        "daily.teams",
                        3,
                        "daily.min-players",
                        1,
                        "daily.team-size",
                        8,
                        "daily.concurrent-instances",
                        2)
                .forEach(
                        (key, value) -> {
                            var yaml = BundledYaml.load("games.yml");
                            yaml.set("games.MineHunt." + key, value);
                            assertThrows(
                                    IllegalArgumentException.class,
                                    () -> GamesConfig.parse(yaml),
                                    key);
                        });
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
