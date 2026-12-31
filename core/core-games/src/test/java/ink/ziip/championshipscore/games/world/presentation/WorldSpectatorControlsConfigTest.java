package ink.ziip.championshipscore.games.world.presentation;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.presentation.bingo.MessageService;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.shared.presentation.SpectatorControlsPresentation;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class WorldSpectatorControlsConfigTest {

    @Test
    void messageCatalogAndCustomGuiFreezeWithoutChangingEarlierMatches() throws Exception {
        var document = BundledYaml.load("gui.yml");
        var active = GuiConfig.class.getDeclaredField("active");
        active.setAccessible(true);
        active.set(null, document);
        var language = MessageService.global();
        {
            var original = WorldSpectatorControlsConfig.snapshot();
            assertEquals(
                    "<success><bold>" + language.tr("spectator.teleport.name") + "</bold>",
                    original.items().get("teleport").title());
            assertEquals(
                    "<highlight><bold>" + language.tr("spectator.speed.feedback") + "</bold>",
                    original.speedFeedback());
            assertTrue(original.items().get("speed").title().contains("%speed%"));
            assertEquals(
                    original,
                    SpectatorControlsPresentation.from(
                            new WorldMatchPresentation(original.attributes())));
        }
        var original = WorldSpectatorControlsConfig.snapshot();
        String root = WorldSpectatorControlsConfig.PATH;
        assertEquals(5, original.slots().get("leave"));
        assertEquals("RED_DYE", original.items().get("leave").material());
        document.set("spectator.hotbar.leave.title", "Leave match");
        document.set("spectator.hotbar.leave.slot", 6);
        document.set(root + ".teleport.slot", 6);
        document.set(root + ".card.slot", 4);
        document.set(root + ".teleport.material", "PAPER");
        document.set(root + ".teleport.title", "&d%name%");
        document.set(root + ".teleport.lore", List.of("first", "%hint%", "%speed%", "last"));
        document.set(root + ".teleport.glint", true);
        document.set(root + ".speed.feedback", "");
        var custom = WorldSpectatorControlsConfig.snapshot();
        assertEquals(4, custom.cardSlot());
        assertEquals("Leave match", custom.items().get("leave").title());
        assertEquals(5, custom.slots().get("leave"));
        assertEquals(6, custom.slots().get("teleport"));
        assertEquals("PAPER", custom.items().get("teleport").material());
        assertTrue(custom.items().get("teleport").glint());
        assertEquals(4, custom.items().get("teleport").lore().size());
        assertEquals("%speed%", custom.items().get("teleport").lore().get(2));
        assertEquals("", custom.speedFeedback());
        assertEquals(0, original.slots().get("teleport"));
        assertEquals(1, original.items().get("teleport").lore().size());
        document.set(root + ".teleport.lore", List.of());
        assertTrue(
                WorldSpectatorControlsConfig.snapshot().items().get("teleport").lore().isEmpty());
        document.set(root + ".speed.slot", 4);
        assertThrows(IllegalArgumentException.class, WorldSpectatorControlsConfig::snapshot);
    }
}
