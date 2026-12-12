package ink.ziip.championshipscore.api.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.ConfigurationStateExtension;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class RoundMatchupsTest {
    @Test
    void releasingAnEarlierGameCannotClearTheActiveCountdown() throws ReflectiveOperationException {
        GameMessages.GAME_BATTLE_BOX = "Battle Box";
        GameMessages.GAME_PARKOUR_TAG = "Parkour Tag";
        GameMessages.GAME_ROUND_PREPARATION_ACTION_BAR = "%game% %round% %time%";
        var server = field(org.bukkit.Bukkit.class, "server");
        var previous = server.get(null);
        var clears = new java.util.concurrent.atomic.AtomicInteger();
        var bar =
                proxy(
                        org.bukkit.boss.BossBar.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getPlayers" -> List.of();
                                    case "setTitle", "setProgress" -> null;
                                    case "removeAll" -> {
                                        clears.incrementAndGet();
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
                                        case "createBossBar" -> bar;
                                        default -> throw new AssertionError(m);
                                    }));
            var view = new RoundPresentation();
            view.countdown(GameTypeEnum.BattleBox, 1, 10);
            view.countdown(GameTypeEnum.ParkourTag, 1, 9);
            view.clear(GameTypeEnum.BattleBox);
            assertEquals(0, clears.get());
            view.countdown(GameTypeEnum.ParkourTag, 1, 0);
            view.clear();
            assertEquals(1, clears.get());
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
