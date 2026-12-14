package ink.ziip.championshipscore.api.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.ConfigurationStateExtension;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.ScheduleMessageConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class RoundMatchupsTest {
    @Test
    void everyOrdinaryScheduleUsesItsCurrentMessagesAfterReload() throws Exception {
        var config =
                new ScheduleMessageConfig(
                        allocate(ink.ziip.championshipscore.ChampionshipsCore.class));
        org.bukkit.configuration.file.YamlConfiguration yaml;
        try (var reader =
                new java.io.InputStreamReader(
                        getClass().getResourceAsStream("/schedule-message.yml"),
                        java.nio.charset.StandardCharsets.UTF_8)) {
            yaml = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(reader);
        }
        config.loadFromConfiguration(yaml);
        for (var game : FormalScheduleRegistry.supportedGames()) {
            var messages = RoundPresentation.Announcement.forGame(game);
            assertNotNull(messages.introduction(), game.name());
            assertNotNull(messages.points(), game.name());
        }
        yaml.set("sky-blockle", List.of("edited"));
        yaml.set("sky-blockle-points", List.of());
        config.loadFromConfiguration(yaml);
        assertEquals(
                new RoundPresentation.Announcement(List.of("edited"), List.of()),
                RoundPresentation.Announcement.forGame(GameTypeEnum.SkyBlockle));
        assertNotEquals(
                List.of("edited"),
                RoundPresentation.Announcement.forGame(GameTypeEnum.SkyWars).introduction());
    }

    @Test
    void releasingAnEarlierGameCannotClearTheActiveCountdown() throws ReflectiveOperationException {
        GameMessages.GAME_BATTLE_BOX = "Battle Box";
        GameMessages.GAME_DODGEBOLT = "Dodgebolt";
        GameMessages.GAME_DRAGON_EGG_CARNIVAL = "Carnival";
        GameMessages.GAME_SULFUR_SOCCER = "Soccer";
        GameMessages.GAME_PARKOUR_TAG = "Parkour Tag";
        GameMessages.GAME_ROUND_PREPARATION_ACTION_BAR = "%game% %round% %time%";
        var server = field(org.bukkit.Bukkit.class, "server");
        var previous = server.get(null);
        ScheduleMessageConfig.BATTLE_BOX = List.of("battle-box");
        var clears = new java.util.ArrayList<String>();
        var created = new java.util.ArrayList<String>();
        java.util.function.Function<String, org.bukkit.boss.BossBar> makeBar =
                title ->
                        proxy(
                                org.bukkit.boss.BossBar.class,
                                (p, m, a) ->
                                        switch (m.getName()) {
                                            case "getPlayers" -> List.of();
                                            case "setTitle", "setProgress" -> null;
                                            case "removeAll" -> {
                                                clears.add(title);
                                                yield null;
                                            }
                                            default -> throw new AssertionError(m);
                                        });
        try {
            server.set(
                    null,
                    proxy(
                            org.bukkit.Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getOnlinePlayers" -> List.of();
                                        case "createBossBar" -> {
                                            created.add((String) a[0]);
                                            yield makeBar.apply((String) a[0]);
                                        }
                                        default -> throw new AssertionError(m);
                                    }));
            var view = new RoundPresentation(game -> 0);
            view.countdown(GameTypeEnum.BattleBox, 1, 10);
            view.countdown(GameTypeEnum.ParkourTag, 1, 9);
            view.countdown(GameTypeEnum.BattleBox, 1, 8);
            assertEquals(2, created.size());
            assertTrue(created.get(0).contains("Battle Box"));
            assertTrue(created.get(1).contains("Parkour Tag"));
            view.clear(GameTypeEnum.BattleBox);
            assertEquals(List.of(created.get(0)), clears);
            view.countdown(GameTypeEnum.ParkourTag, 1, 0);
            view.clear();
            assertEquals(created, clears);
            for (var game : ink.ziip.championshipscore.api.finale.FinaleGameRegistry.gameTypes()) {
                view.showClock(game, 1, 10);
                view.showClock(game, 1, 5);
                view.clear(game);
            }
            assertEquals(created, clears);
        } finally {
            server.set(null, previous);
        }
    }

    @Test
    void eachDuelGameAnnouncesAllCurrentPairsWithTeamColoursAndRoundNumber() {
        var red = new ChampionshipTeam(1, "Red", "RED", "&#ff6b26", null) {};
        var blue = new ChampionshipTeam(2, "Blue", "BLUE", "&#8a70ff", null) {};
        var yellow = new ChampionshipTeam(3, "Yellow", "YELLOW", "&#fff566", null) {};
        var green = new ChampionshipTeam(4, "Green", "GREEN", "&a", null) {};
        for (var game :
                List.of(GameTypeEnum.ParkourTag, GameTypeEnum.BattleBox, GameTypeEnum.LaserBox)) {
            String first =
                    RoundPresentation.roundMatchups(
                            game,
                            1,
                            List.of(
                                    new TwoVTwoVector(red, blue),
                                    new TwoVTwoVector(yellow, green)));
            assertTrue(first.contains(red.getColoredName()));
            assertTrue(first.contains(blue.getColoredName()));
            assertTrue(first.contains(yellow.getColoredName()));
            assertTrue(first.contains(green.getColoredName()));
            assertEquals(5, first.lines().count());
            assertTrue(first.contains(LegacyText.translateColorCodes("&#ff6b261")));
            String next =
                    RoundPresentation.roundMatchups(
                            game, 8, List.of(new TwoVTwoVector(green, red)));
            assertTrue(next.contains(green.getColoredName()));
            assertFalse(next.contains(blue.getColoredName()));
            assertTrue(next.contains(LegacyText.translateColorCodes("&#ff6b268")));
            assertEquals(4, next.lines().count());
        }
    }
}
