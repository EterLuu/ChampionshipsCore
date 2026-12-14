package ink.ziip.championshipscore.core.daily.adapter;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class LaserShowdownDailyGameAdapterTest {
    @Test
    void configurationCannotAllowSoloMatchesOrRepeatTeamColors() throws Exception {
        var adapter = new MultiTeamDailyGameAdapter(null, GameTypeEnum.LaserShowdown);
        assertEquals(GameTypeEnum.LaserShowdown, adapter.game());
        assertNull(
                adapter.start(
                                new ink.ziip.championshipscore.core.daily.DailyGameAdapter.Attempt(
                                        List.of()))
                        .toCompletableFuture()
                        .get());
        var one =
                ink.ziip.championshipscore.support.TestObjects.allocate(
                        ink.ziip.championshipscore.api.team.ChampionshipTeam.class);
        assertNull(
                adapter.start(
                                new ink.ziip.championshipscore.core.daily.DailyGameAdapter.Attempt(
                                        List.of(one)))
                        .toCompletableFuture()
                        .get());
    }

    @Test
    void defaultsEnableGameAndProvideAllMenuStatesAndStatisticLabels() throws Exception {
        var config = BundledYaml.load("config.yml");
        assertTrue(config.getStringList("daily.enabled-games").contains("LaserShowdown"));
        assertEquals(2, config.getInt("daily.games.LaserShowdown.min-players"));
        assertEquals(16, config.getInt("daily.games.LaserShowdown.max-players"));
        assertEquals(16, config.getInt("daily.games.LaserShowdown.teams"));
        var gui = BundledYaml.load("gui.yml");
        String card = "daily.menus.game-selection-screen.items.games.laser-showdown";
        assertNotNull(Material.getMaterial(gui.getString(card + ".material")));
        assertTrue(gui.getString(card + ".title").contains("激光乱斗"));
        for (String state : List.of("available", "waiting", "selected", "selected-waiting")) {
            List<String> lore = gui.getStringList(card + ".states." + state + ".lore");
            assertTrue(lore.stream().anyMatch(line -> line.contains("同场乱斗")));
            assertTrue(lore.stream().anyMatch(line -> line.contains("每队 1 人")));
            assertTrue(lore.stream().anyMatch(line -> line.contains("%queued%")));
        }
        for (String metric :
                List.of(
                        "lasershowdown-wins",
                        "lasershowdown-average-kills",
                        "lasershowdown-headshot-rate",
                        "lasershowdown-favorite-gun"))
            assertFalse(
                    gui.getString(
                                    "daily.menus.statistics-screen.items.metric.states."
                                            + metric
                                            + ".title",
                                    "")
                            .isBlank());
    }
}
