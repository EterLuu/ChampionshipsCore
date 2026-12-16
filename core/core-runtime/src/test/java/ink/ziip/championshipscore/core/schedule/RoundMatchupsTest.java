package ink.ziip.championshipscore.core.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.manager.GameIntroductions;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class RoundMatchupsTest {
    @Test
    void everyOrdinaryScheduleUsesItsCurrentMessagesAfterReload() throws Exception {
        var yaml = BundledYaml.load("rules.yml");
        var config = GameIntroductions.parse(yaml);
        for (var game : FormalScheduleRegistry.supportedGames()) {
            assertFalse(config.scheduleIntroduction(game).isEmpty());
            assertFalse(config.schedulePoints(game).isEmpty());
        }
        yaml.set("games.SkyBlockle.announcement.introduction", List.of("&#ff6b26edited"));
        var next = GameIntroductions.parse(yaml);
        assertEquals("&#ff6b26edited", next.scheduleIntroduction(GameTypeEnum.SkyBlockle).get(1));
        assertEquals(
                config.scheduleIntroduction(GameTypeEnum.SkyWars),
                next.scheduleIntroduction(GameTypeEnum.SkyWars));
        assertNotEquals(
                config.scheduleIntroduction(GameTypeEnum.SkyBlockle),
                next.scheduleIntroduction(GameTypeEnum.SkyBlockle));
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
        var clears = new java.util.ArrayList<String>();
        var created = new java.util.ArrayList<String>();
        var progress = new java.util.ArrayList<Double>();
        java.util.function.Function<String, org.bukkit.boss.BossBar> makeBar =
                title ->
                        proxy(
                                org.bukkit.boss.BossBar.class,
                                (p, m, a) ->
                                        switch (m.getName()) {
                                            case "getPlayers" -> List.of();
                                            case "setTitle" -> null;
                                            case "setProgress" -> {
                                                progress.add((Double) a[0]);
                                                yield null;
                                            }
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
            var view =
                    new RoundPresentation(
                            game -> 0,
                            () -> GameIntroductions.parse(BundledYaml.load("rules.yml")));
            view.countdown(GameTypeEnum.BattleBox, 1, 10, 10);
            view.countdown(GameTypeEnum.ParkourTag, 1, 9, 10);
            view.countdown(GameTypeEnum.BattleBox, 1, 8, 10);
            view.countdown(GameTypeEnum.BattleBox, 2, 5, 5);
            view.countdown(GameTypeEnum.BattleBox, 2, 4, 5);
            assertEquals(List.of(1.0, 0.9, 0.8, 1.0, 0.8), progress);
            assertEquals(2, created.size());
            assertTrue(created.get(0).contains("Battle Box"));
            assertTrue(created.get(1).contains("Parkour Tag"));
            view.clear(GameTypeEnum.BattleBox);
            assertEquals(List.of(created.get(0)), clears);
            view.countdown(GameTypeEnum.ParkourTag, 1, 0, 10);
            view.clear();
            assertEquals(created, clears);
            for (var game : ink.ziip.championshipscore.core.finale.FinaleGameRegistry.gameTypes()) {
                view.showClock(game, 1, 10, 10);
                view.showClock(game, 1, 5, 10);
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
