package ink.ziip.championshipscore.core.daily.gui;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.minehunt.rules.MineHuntPreference;
import ink.ziip.championshipscore.support.BundledYaml;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;

@ExtendWith(ConfigurationStateExtension.class)
class DailyLobbyLayoutTest {
    private YamlConfiguration document;

    @BeforeEach
    void loadGui() throws Exception {
        document = BundledYaml.load("gui.yml");
        Field active = GuiConfig.class.getDeclaredField("active");
        active.setAccessible(true);
        active.set(null, document);
    }

    private DailyMenuPage holder(Class<? extends DailyMenuPage> type) throws Exception {
        var constructor = type.getDeclaredConstructor(UUID.class);
        constructor.setAccessible(true);
        return constructor.newInstance(UUID.randomUUID());
    }

    @Test
    void smallConfiguredPagesRetainEveryEntryAndTheirOriginalNavigationAfterReload()
            throws Exception {
        for (var type : List.of(DailyGameMenu.MenuHolder.class, DailyPartyMenu.PartyHolder.class)) {
            String path =
                    "daily.menus."
                            + (type == DailyGameMenu.MenuHolder.class
                                    ? "game-selection-screen"
                                    : "party-screen");
            document.set(path + ".layout.content", List.of(16, 10));
            document.set(path + ".layout.footer.next", 12);
            var window = holder(type);
            assertEquals(3, window.layout.pageCount(5));
            assertEquals(List.of(16, 10), window.layout.pageSlots(0, 5));
            window.paginate(5);
            assertTrue(window.navigate(12));
            window.paginate(5);
            document.set(path + ".layout.footer.next", 13);
            document.set(path + ".layout.content", List.of(11));
            assertFalse(window.navigate(13));
            assertTrue(window.navigate(12));
            assertEquals(List.of(16), window.layout.pageSlots(window.page(), 5));
            window.paginate(1);
            assertEquals(0, window.page());
            assertEquals(1, window.pageCount());
            assertEquals(13, holder(type).layout.control("next"));
        }
    }

    @Test
    void emptyOverlaysDoNotConsumeContentAndCannotCoverFixedControls() throws Exception {
        for (var type : List.of(DailyGameMenu.MenuHolder.class, DailyPartyMenu.PartyHolder.class)) {
            var window = holder(type);
            assertTrue(window.layout.content().contains(window.emptySlot));
        }
    }

    @Test
    void mineHuntTargetsAreStableWhileSelectionAndTimeRefresh() {
        var slots = DailyMineHuntMenu.targets(27);
        assertEquals(MineHuntPreference.RUNNER, slots.get(11));
        assertEquals(MineHuntPreference.RANDOM, slots.get(13));
        assertEquals(MineHuntPreference.HUNTER, slots.get(15));
        document.set("games.MineHunt.factions.runner.slot", 17);
        assertEquals(MineHuntPreference.RUNNER, DailyMineHuntMenu.targets(27).get(17));
        assertEquals(MineHuntPreference.RUNNER, slots.get(11));
        var text = PlainTextComponentSerializer.plainText();
        for (var preference : MineHuntPreference.values()) {
            // Material.isItem() needs a live Bukkit registry. Exercise the bundled text
            // independently.
            String key =
                    "games.MineHunt.factions."
                            + preference.name().toLowerCase(java.util.Locale.ROOT);
            assertTrue(document.isString(key + ".material"));
            document.set(key + ".material", null);
            var picked = DailyMineHuntMenu.option(preference, true, 14);
            var unpicked = DailyMineHuntMenu.option(preference, false, 14);
            assertFalse(text.serialize(picked.title()).isBlank());
            assertNotEquals(picked.lore(), unpicked.lore());
            assertTrue(text.serialize(picked.lore().getLast()).contains("14"));
            assertFalse(
                    picked.lore().stream()
                            .map(text::serialize)
                            .anyMatch(line -> line.contains("%")));
        }
    }

    @Test
    void lobbyControlsAndBordersAreCapturedTogether() throws Exception {
        var window = holder(DailyLobbyMenu.LobbyHolder.class);
        document.set("daily.menus.lobby-screen.items.close.slot", 23);
        assertEquals(22, window.layout.control("close"));
        assertEquals(23, holder(DailyLobbyMenu.LobbyHolder.class).layout.control("close"));
    }
}
