package ink.ziip.championshipscore.platform.bukkit.gui;

import static org.mockito.Mockito.*;

import com.destroystokyo.paper.profile.PlayerProfile;

import ink.ziip.championshipscore.shared.presentation.InventoryItemTemplate;
import ink.ziip.championshipscore.shared.presentation.InventoryMenuLayout;
import ink.ziip.championshipscore.shared.presentation.PlayerListPresentation;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.*;
import java.util.function.Consumer;

class PlayerListMenuTest {
    enum Region {
        LOCAL,
        REMOTE,
        CLOSED
    }

    @ParameterizedTest
    @EnumSource(Region.class)
    void playerHeadCopiesTheLiveProfileOnlyIntoTheCurrentWindow(Region region) {
        var plugin = mock(Plugin.class);
        var viewer = mock(Player.class);
        var target = mock(Player.class);
        var id = UUID.randomUUID();
        var window = mock(InventoryView.class);
        var inventory = mock(Inventory.class);
        var head = mock(ItemStack.class);
        var skull = mock(SkullMeta.class);
        var skin = mock(PlayerProfile.class);
        var copy = mock(PlayerProfile.class);
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(viewer.isOnline()).thenReturn(true);
        when(viewer.getOpenInventory()).thenReturn(window);
        when(window.getTopInventory()).thenReturn(inventory);
        when(inventory.getItem(0)).thenReturn(head);
        when(target.getPlayerProfile()).thenReturn(skin);
        when(skin.clone()).thenReturn(copy);
        when(head.getType()).thenReturn(Material.PLAYER_HEAD);
        when(head.editMeta(eq(SkullMeta.class), any()))
                .thenAnswer(
                        call -> {
                            Consumer<SkullMeta> edit = call.getArgument(1);
                            edit.accept(skull);
                            return true;
                        });
        var tasks = new ArrayDeque<Runnable>();
        for (var player : List.of(viewer, target)) {
            var scheduler = mock(EntityScheduler.class);
            when(player.getScheduler()).thenReturn(scheduler);
            when(scheduler.execute(eq(plugin), any(), isNull(), eq(1L)))
                    .thenAnswer(call -> tasks.add(call.getArgument(1)));
        }
        var layout =
                new InventoryMenuLayout(
                        9,
                        List.of(0),
                        List.of(),
                        Map.of("previous", 1, "next", 2, "page", 3, "close", 4));
        var items = new HashMap<String, InventoryItemTemplate>();
        for (var key : PlayerListPresentation.ITEMS)
            items.put(
                    key,
                    new InventoryItemTemplate(
                            key.equals("player") ? "PLAYER_HEAD" : "PAPER", key, List.of(), false));
        var menu = new PlayerListPresentation("Players", layout, items);
        var entry = new PlayerListMenu.Target(id, Map.of());
        try (var server = mockStatic(Bukkit.class);
                var renderer = mockStatic(InventoryItems.class)) {
            server.when(() -> Bukkit.getPlayer(viewer.getUniqueId())).thenReturn(viewer);
            server.when(() -> Bukkit.getPlayer(id)).thenReturn(target);
            server.when(() -> Bukkit.isOwnedByCurrentRegion(target))
                    .thenReturn(region == Region.LOCAL);
            server.when(() -> Bukkit.createInventory(any(), eq(9), any(Component.class)))
                    .thenReturn(inventory);
            renderer.when(() -> InventoryItems.text(anyString(), anyMap()))
                    .thenReturn(Component.empty());
            renderer.when(() -> InventoryItems.render(eq(items.get("player")), anyMap()))
                    .thenReturn(head);
            PlayerListMenu.open(
                    plugin, viewer, this, menu, () -> true, () -> List.of(entry), ignored -> {});
            if (region == Region.LOCAL) {
                verify(skull).setPlayerProfile(skin);
                return;
            }
            verify(target, never()).getPlayerProfile();
            tasks.remove().run();
            verifyNoInteractions(skull);
            if (region == Region.CLOSED) when(window.getTopInventory()).thenReturn(null);
            tasks.remove().run();
            if (region == Region.CLOSED) verifyNoInteractions(skull);
            else verify(skull).setPlayerProfile(copy);
        }
    }
}
