package ink.ziip.championshipscore.core.vote;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

@ExtendWith(ConfigurationStateExtension.class)
class VoteMenuTest {
    private static final String MENU = "voting.menus.ballot";

    private static YamlConfiguration document() {
        return BundledYaml.load("gui.yml");
    }

    private static void activate(YamlConfiguration config) throws Exception {
        var field = GuiConfig.class.getDeclaredField("active");
        field.setAccessible(true);
        field.set(null, config);
    }

    @Test
    void oldTwelveSlotConfigurationPagesEveryScoringGameWithoutInventingSlots() throws Exception {
        var config = document();
        var configured = List.of(10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23);
        config.set(MENU + ".layout.content", configured);
        activate(config);
        var games =
                List.of(GameTypeEnum.values()).stream()
                        .filter(
                                game ->
                                        game != GameTypeEnum.MineHunt
                                                && !FinaleGameRegistry.isRegistered(game))
                        .toList();
        var layout = VoteMenu.layout(54);
        assertEquals(19, games.size());
        assertFalse(config.contains(MENU + ".items.games"));
        assertTrue(games.contains(GameTypeEnum.FrostbiteConquest));
        assertTrue(games.contains(GameTypeEnum.FrostHunter));
        assertTrue(games.contains(GameTypeEnum.IAmNotARobot));
        assertTrue(games.contains(GameTypeEnum.CraftingFeast));
        assertEquals(configured, layout.content());
        assertEquals(2, layout.pageCount(games.size()));
        var seen = new ArrayList<GameTypeEnum>();
        for (int page = 0; page < layout.pageCount(games.size()); page++)
            for (int slot : layout.pageSlots(page, games.size()))
                seen.add(games.get(layout.index(page, slot, games.size())));
        assertEquals(games, seen);
        assertEquals(List.of(10, 11, 12, 13, 14, 15, 16), layout.pageSlots(1, games.size()));
    }

    @Test
    void controlOverlapIsRemovedFromCapacityAndOldLayoutSurvivesReload() throws Exception {
        var config = document();
        config.set(MENU + ".layout.content", List.of(49, 1, 20, 4, 10, 7, 40, 45, 48, 53));
        activate(config);
        var old = VoteMenu.layout(54);
        assertEquals(List.of(20, 10), old.content());
        assertFalse(old.border().contains(20));
        config.set(MENU + ".items.close.slot", 44);
        config.set(MENU + ".items.next.slot", 47);
        config.set(MENU + ".layout.content", List.of(11, 12, 13));
        activate(config);
        var current = VoteMenu.layout(54);
        assertEquals(49, old.control("close"));
        assertEquals(53, old.control("next"));
        assertEquals(2, old.index(1, 20));
        assertEquals(44, current.control("close"));
        assertEquals(47, current.control("next"));
        assertEquals(List.of(11, 12, 13), current.content());
    }

    @Test
    void defaultLayoutKeepsAllFourteenCardsOnOnePageAndClampsRemovedCandidates() throws Exception {
        activate(document());
        var layout = VoteMenu.layout(54);
        assertEquals(14, layout.content().size());
        assertEquals(14, new HashSet<>(layout.content()).size());
        assertEquals(1, layout.pageCount(14));
        assertEquals(0, layout.clampPage(5, 0));
        assertEquals(List.of(), layout.pageSlots(0, 0));
        assertTrue(layout.content().stream().noneMatch(layout.controls().values()::contains));
    }

    @Test
    void configuredVoteBarKeepsRoundingAndUsesCustomGlyphs() throws Exception {
        var config = document();
        config.set(MENU + ".presentation.bar-length", 5);
        config.set(MENU + ".presentation.bar-filled", "&a|");
        config.set(MENU + ".presentation.bar-empty", "&7.");
        activate(config);
        var bar = VoteMenu.VoteBar.load();
        assertEquals("&a|&a|&7.&7.&7.", bar.render(1, 3));
        assertEquals("&7.".repeat(5), bar.render(0, 0));
        assertEquals("&a|".repeat(5), bar.render(9, 3));
        assertEquals("&7.".repeat(5), bar.render(-1, 3));
    }

    @Test
    void clickBurstIsCancelledAndReopeningDoesNotRefillButQuitDoes() throws Exception {
        activate(document());
        var now = new java.util.concurrent.atomic.AtomicLong();
        var manager = mock(VoteManager.class);
        var menu = new VoteMenu(manager, now::get);
        when(manager.vote(any(), any()))
                .thenAnswer(
                        call -> {
                            Player voter = call.getArgument(0);
                            Inventory inventory = voter.getOpenInventory().getTopInventory();
                            var previous = inventory.getHolder();
                            when(inventory.getHolder()).thenReturn(null, previous);
                            return true;
                        });
        var player = mock(Player.class);
        var id = java.util.UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.isOnline()).thenReturn(true);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
            var click = ballotClick(menu, player);
            for (int i = 0; i < 20; i++) menu.onInventoryClick(click);
            verify(click, times(20)).setCancelled(true);
            verify(manager, times(4)).vote(player, GameTypeEnum.Bingo);
            click = ballotClick(menu, player);
            now.set(149_999_999);
            menu.onInventoryClick(click);
            verify(manager, times(4)).vote(player, GameTypeEnum.Bingo);
            now.incrementAndGet();
            menu.onInventoryClick(click);
            verify(manager, times(5)).vote(player, GameTypeEnum.Bingo);
            when(click.getRawSlot()).thenReturn(49);
            menu.onInventoryClick(click);
            verify(player).closeInventory();
            var quit = mock(PlayerQuitEvent.class);
            when(quit.getPlayer()).thenReturn(player);
            menu.onPlayerQuit(quit);
            menu.onInventoryClick(ballotClick(menu, player));
            verify(manager, times(6)).vote(player, GameTypeEnum.Bingo);
        }
    }

    @SuppressWarnings("unchecked")
    private InventoryClickEvent ballotClick(VoteMenu menu, Player player) throws Exception {
        var view = mock(InventoryView.class);
        var top = mock(Inventory.class);
        var type = Class.forName(VoteMenu.class.getName() + "$Holder");
        var constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        var holder =
                (org.bukkit.inventory.InventoryHolder)
                        constructor.newInstance(menu, player, false, VoteMenu.layout(54));
        ink.ziip.championshipscore.support.TestObjects.set(holder, "inventory", top);
        var games = type.getDeclaredField("gamesBySlot");
        games.setAccessible(true);
        ((java.util.Map<Integer, GameTypeEnum>) games.get(holder)).put(10, GameTypeEnum.Bingo);
        // Simulate the vote closing the menu so the handler does not render Bukkit items.
        when(top.getHolder()).thenAnswer(i -> holder);
        when(view.getTopInventory()).thenReturn(top);
        when(player.getOpenInventory()).thenReturn(view);
        var click = mock(InventoryClickEvent.class);
        when(click.getView()).thenReturn(view);
        when(click.getWhoClicked()).thenReturn(player);
        when(click.getClickedInventory()).thenReturn(top);
        when(click.getRawSlot()).thenReturn(10);
        when(click.getClick()).thenReturn(ClickType.LEFT);
        return click;
    }
}
