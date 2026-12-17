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
        var config = BundledYaml.load("games.yml");
        assertTrue(config.getBoolean("games.LaserShowdown.daily.enabled"));
        assertEquals(2, config.getInt("games.LaserShowdown.daily.min-players"));
        assertEquals(16, config.getInt("games.LaserShowdown.daily.max-players"));
        assertEquals(16, config.getInt("games.LaserShowdown.daily.teams"));
        var gui = BundledYaml.load("gui.yml");
        String card = "buttons.daily-game-card";
        var messages = BundledYaml.load("message.yml");
        assertNotNull(
                Material.getMaterial(messages.getString("catalog.games.LaserShowdown.material")));
        assertTrue(messages.getString("catalog.games.LaserShowdown.name").contains("激光乱斗"));
        for (String state : List.of("available", "waiting", "selected", "selected-waiting")) {
            List<String> lore = gui.getStringList(card + ".states." + state + ".lore");
            assertTrue(lore.stream().anyMatch(line -> line.contains("%category%")));
            assertTrue(lore.stream().anyMatch(line -> line.contains("%team_size%")));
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
