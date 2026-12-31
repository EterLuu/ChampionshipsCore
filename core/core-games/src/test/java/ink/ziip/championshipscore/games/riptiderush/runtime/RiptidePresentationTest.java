package ink.ziip.championshipscore.games.riptiderush.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.RiptideRushMessages;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideColorFloorInventory;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideColorFloorRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideDodgeRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideFloorColors;
import ink.ziip.championshipscore.platform.bukkit.hud.ActionBarCompositor;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Locale;

@ExtendWith(ConfigurationStateExtension.class)
class RiptidePresentationTest {
    @Test
    void floorPaletteCoversEveryAllowedMaterialAndUsesTheTopTexture() {
        for (var theme : RiptideColorFloorRun.Theme.values())
            for (var material : RiptideColorFloorRun.materials(theme))
                assertNotNull(RiptideFloorColors.color(material));
        assertEquals(0x764656, RiptideFloorColors.color(Material.PURPLE_TERRACOTTA).value());
        assertEquals(0x977A49, RiptideFloorColors.color(Material.OAK_LOG).value());
        assertEquals(0x7E7E7E, RiptideFloorColors.color(Material.STONE).value());
    }

    @Test
    void targetRemainsVisibleAcrossPreparationDeadlineAndScoreToast() throws Exception {
        ink.ziip.championshipscore.support.MessageConfigurations.defaults();
        var run =
                new RiptideColorFloorRun(
                        7,
                        9,
                        java.util.Collections.nCopies(7, 40),
                        new java.util.Random(1),
                        RiptideColorFloorRun.Theme.TERRACOTTA);
        var hud = new ActionBarCompositor();
        var id = java.util.UUID.randomUUID();
        var first = run.target();
        var cue = RiptidePresentation.floor(run);
        assertEquals(1f, cue.progress());
        assertEquals(RiptideFloorColors.color(first), cue.title().title().color());
        assertEquals(
                RiptideFloorColors.color(first), RiptideColorFloorInventory.block(run).color());
        assertEquals(RiptideColorFloorInventory.indicator(run), cue.title().subtitle());
        String key = "block.minecraft." + first.name().toLowerCase(Locale.ROOT);
        assertTrue(cue.title().subtitle().toString().contains(key));
        assertTrue(cue.bossBar().toString().contains(key));
        assertTrue(cue.actionbar().toString().contains(key));
        hud.cue(id, cue.actionbar());
        var toast = hud.pushScoreToast(id, "score", 12, d -> Component.text("points"));
        assertTrue(toast.toString().contains(key));
        assertTrue(toast.toString().contains("points"));
        assertTrue(hud.ambient(id, Component.empty()).toString().contains(key));
        while (run.preparing()) run.tick();
        for (int i = 0; i < 20; i++) run.tick();
        cue = RiptidePresentation.floor(run);
        assertEquals(.5f, cue.progress());
        assertEquals(RiptideFloorColors.color(first), cue.title().title().color());
        assertTrue(cue.bossBar().toString().contains("1.0"));
        assertTrue(cue.title().subtitle().toString().contains(key));
        while (run.remainingTicks() > 0) run.tick();
        assertEquals(0f, run.progress());
        assertTrue(run.advance());
        assertNotEquals(first, run.target());
        assertEquals(
                RiptideFloorColors.color(run.target()),
                RiptidePresentation.floor(run).title().title().color());
        assertFalse(RiptidePresentation.floor(run).bossBar().toString().contains(key));
        assertFalse(hud.cue(id, Component.empty()).toString().contains(key));
    }

    @Test
    void customAndEmptySeparatorsKeepTargetTranslationAndFeedbackPriority() throws Exception {
        var config = ink.ziip.championshipscore.support.MessageConfigurations.defaults();
        var document = new org.bukkit.configuration.file.YamlConfiguration();
        document.set("games.RiptideRush.presentation.floor-separator", " &b/ ");
        document.set("games.RiptideRush.speed-shield-break", "expired");
        document.set("games.RiptideRush.shield-broken", "shield");
        config.loadFromConfiguration(document);
        Component target = Component.translatable("block.minecraft.red_terracotta");
        // Course-wide expiry takes precedence over an individual break notice.
        Component rendered = RiptidePresentation.floorActionbar(target, true, true);
        assertTrue(rendered.children().contains(target));
        assertTrue(LegacyText.serialize(rendered).contains("/ "));
        assertTrue(LegacyText.serialize(rendered).contains("expired"));
        assertFalse(LegacyText.serialize(rendered).contains("shield"));
        document.set("games.RiptideRush.presentation.floor-separator", "");
        config.loadFromConfiguration(document);
        rendered = RiptidePresentation.floorActionbar(target, false, true);
        assertTrue(rendered.children().contains(target));
        assertTrue(LegacyText.serialize(rendered).contains("shield"));
        assertFalse(LegacyText.serialize(rendered).contains("/"));
        assertSame(target, RiptidePresentation.floorActionbar(target, false, false));
    }

    @Test
    void dodgeUsesActualArrivalDirectionAndDecimalSecondsUnderAnyServerLocale() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.FRANCE);
            RiptideRushMessages.RIPTIDE_RUSH_DODGE_TITLE = "incoming %direction%";
            RiptideRushMessages.RIPTIDE_RUSH_DODGE_ACTIONBAR = "remaining %seconds%";
            var dodge = new RiptideDodgeRun("ZOMBIE", 5, 7, 9, 0);
            assertEquals(
                    "incoming " + dodge.direction().arrivalSide(),
                    RiptidePresentation.dodgeTitle(dodge));
            assertEquals("remaining 9.0", RiptidePresentation.dodgeActionbar(180));
            assertEquals("remaining 0.3", RiptidePresentation.dodgeActionbar(5));
        } finally {
            Locale.setDefault(original);
        }
    }
}
