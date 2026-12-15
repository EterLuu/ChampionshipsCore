package ink.ziip.championshipscore.games.prepare.gui;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.prepare.StudioReplication;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Arrays;

@ExtendWith(ConfigurationStateExtension.class)
class StudioInspectorGuiTest {
    @Test
    void tabsContentAndPublishButtonsDoNotCollide() {
        var layout = StepMenuGui.layout(54);
        for (var tab : StudioInspectorGui.Tab.values())
            assertEquals(tab, StudioInspectorGui.tabAt(layout, tab.ordinal()));
        assertNull(StudioInspectorGui.tabAt(layout, 8));
        assertNull(StudioInspectorGui.actionAt(layout, 9));
        assertEquals("publish-stay", StudioInspectorGui.actionAt(layout, 50));
        assertEquals("publish", StudioInspectorGui.actionAt(layout, 51));
        assertEquals(
                10,
                Arrays.stream(GameTypeEnum.values()).filter(StudioReplication::supports).count());
        assertEquals(36, layout.content().size());
        assertEquals(36, layout.index(1, 9, 37));
        assertEquals(-1, layout.index(0, 8));
        assertEquals(50, layout.control("publish-stay"));
        assertEquals(51, layout.control("publish"));
        assertEquals(49, layout.control("discard-draft"));
        assertEquals(52, layout.control("exit"));
    }

    @Test
    void confirmationsAreIndependentExpireAndAreConsumed() {
        var c = new StudioInspectorGui.Confirmation();
        assertFalse(c.confirm("discard-draft", 0));
        assertFalse(c.confirm("discard-draft", 15000));
        assertTrue(c.confirm("discard-draft", 29999));
        assertFalse(c.confirm("discard-draft", 30000));
        assertFalse(c.confirm("rollback-1", 30001));
        assertFalse(c.confirm("rollback-2", 30002));
        assertTrue(c.confirm("rollback-2", 30003));
    }

    private static StudioSetting setting(BaseGameConfig config, String key) {
        return MapSettingsTab.settings(config).stream()
                .filter(item -> item.key().equals(key))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void overridesAndTypedDefaultsAreIndependent() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var race = new AceRaceConfig(plugin, "race");
        var timer = setting(race, "timer");
        int seconds = race.getTimer();
        assertNull(race.timerOverride());
        timer.adjust(false);
        assertEquals(seconds + 15, race.timerOverride());
        timer.exact("11");
        timer.adjust(true);
        assertEquals(10, race.getTimer());
        timer.reset().run();
        assertNull(race.timerOverride());
        assertEquals(seconds, race.getTimer());
        setting(race, "laps").exact("11");
        assertEquals(10, race.getLaps());
        setting(race, "start-line.fall-y").exact("-42");
        assertEquals(-42, race.getStartFallY());
        var tnt = new TNTRunConfig(plugin, "tnt");
        var height = setting(tnt, "elimination-y");
        height.exact("-23.5");
        assertEquals(-23.5, tnt.getEliminationY());
        height.reset().run();
        assertNull(tnt.getEliminationY());
        assertTrue(tnt.hasEliminationHeight());
        var feast = new CraftingFeastConfig(plugin, "restaurant");
        setting(feast, "tutorial-enabled").adjust(false);
        assertFalse(feast.isTutorialEnabled());
        var raceway = new TGTTOSConfig(plugin, "boat");
        raceway.setAreaType("BOAT");
        setting(raceway, "area-type").adjust(true);
        assertEquals("ELYTRA", raceway.getAreaType());
    }
}
