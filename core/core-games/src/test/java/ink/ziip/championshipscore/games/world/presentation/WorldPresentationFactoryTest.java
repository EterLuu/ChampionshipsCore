package ink.ziip.championshipscore.games.world.presentation;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.sidebar.CoreSidebarManager;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarConfiguration;
import ink.ziip.championshipscore.protocol.model.PresentationBundle;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class WorldPresentationFactoryTest {
    @Test
    void eachSlotFreezesItsOwnBoardAndOnlyTheSharedWorkerText() throws Exception {
        var plugin = TestObjects.allocate(TestPlugin.class);
        var messages = new MessageConfig(plugin);
        var config = BundledYaml.load("message.yml");
        config.set("server.worker.play.leave.started", "Leaving");
        messages.loadFromConfiguration(config);
        TestObjects.field(GuiConfig.class, "active").set(null, BundledYaml.load("gui.yml"));
        var sidebar = TestObjects.allocate(CoreSidebarManager.class);
        TestObjects.set(plugin, "sidebarManager", sidebar);
        var yaml = BundledYaml.load("scoreboards.yml");
        yaml.set("boards.games.MineHunt.title", "Hunt");
        yaml.set("boards.games.MineHunt.lines", List.of("{hunt.runners}", "{hunt.elapsed}"));
        yaml.set("boards.games.MineHunt.spectator-lines", List.of("Watch {hunt.phase}"));
        TestObjects.set(sidebar, "configuration", SidebarConfiguration.parse(yaml));
        var hunt =
                WorldPresentationFactory.fields(plugin, GameTypeEnum.MineHunt, GameRunMode.DAILY);
        assertEquals("Leaving", hunt.get("worker.play.leave.started"));
        assertEquals("Hunt", hunt.get("sidebar.title"));
        assertEquals("{hunt.elapsed}", hunt.get("sidebar.line.1"));
        assertEquals("Watch {hunt.phase}", hunt.get("sidebar.spectator-line.0"));
        assertFalse(hunt.containsKey("bingo.game-start"));
        assertFalse(hunt.containsKey("card.title"));
        var frozen = PresentationBundle.of(hunt);
        yaml.set("boards.games.MineHunt.title", "Reloaded");
        TestObjects.set(sidebar, "configuration", SidebarConfiguration.parse(yaml));
        assertEquals("Hunt", frozen.messages().get("sidebar.title"));
        assertEquals(
                "Reloaded",
                WorldPresentationFactory.fields(plugin, GameTypeEnum.MineHunt, GameRunMode.DAILY)
                        .get("sidebar.title"));
        assertNotEquals(
                "Reloaded",
                WorldPresentationFactory.fields(plugin, GameTypeEnum.Bingo, GameRunMode.DAILY)
                        .get("sidebar.title"));
    }
}
