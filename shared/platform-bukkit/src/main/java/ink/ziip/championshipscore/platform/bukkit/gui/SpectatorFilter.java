package ink.ziip.championshipscore.platform.bukkit.gui;

import ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStyle;
import ink.ziip.championshipscore.shared.presentation.InventoryMenuLayout;

import net.kyori.adventure.text.Component;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.*;

enum SpectatorFilter {
    ALL(Material.BOOK),
    PLAYING(Material.IRON_SWORD),
    SIDELINED(Material.GRAY_DYE),
    GUEST(Material.ENDER_EYE);

    private final Material icon;

    SpectatorFilter(Material icon) {
        this.icon = icon;
    }

    boolean includes(SpectatorRole role) {
        return switch (this) {
            case ALL -> role != SpectatorRole.NONE;
            case PLAYING -> role == SpectatorRole.PLAYING;
            case SIDELINED -> role.watching() && role != SpectatorRole.GUEST;
            case GUEST -> role == SpectatorRole.GUEST;
        };
    }

    List<PlayerListMenu.Target> entries(List<PlayerListMenu.Target> all) {
        return all.stream()
                .filter(t -> includes(t.role()))
                .sorted(
                        Comparator.comparingInt((PlayerListMenu.Target t) -> -t.role().order())
                                .thenComparing(t -> !t.teammate())
                                .thenComparing(
                                        PlayerListMenu.Target::teamName,
                                        String.CASE_INSENSITIVE_ORDER)
                                .thenComparing(
                                        PlayerListMenu.Target::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    ItemStack button(SpectatorStyle style, List<PlayerListMenu.Target> all, boolean selected) {
        var count = all.stream().filter(t -> includes(t.role())).count();
        var item = new ItemStack(icon);
        item.editMeta(
                meta -> {
                    var name =
                            Component.text(style.raw("filter." + name().toLowerCase(Locale.ROOT)));
                    var args =
                            Map.<String, Component>of(
                                    "%filter%", name, "%count%", Component.text(count));
                    meta.displayName(style.text(selected ? "selected" : "category", args));
                    meta.setEnchantmentGlintOverride(selected);
                });
        return item;
    }

    static InventoryMenuLayout layout(
            InventoryMenuLayout base, Map<Integer, SpectatorFilter> filters) {
        var available = new ArrayList<>(List.of(1, 3, 5, 7, 0, 2, 4, 6, 8));
        available.removeAll(base.controls().values());
        var content = base.content().stream().filter(i -> i >= 9).toList();
        if (content.isEmpty()) {
            // Preserve at least one head in a custom single-row layout.
            available.remove(base.content().getFirst());
            content = base.content();
        }
        if (available.size() < values().length) return base;
        for (var filter : values()) filters.put(available.get(filter.ordinal()), filter);
        var slots = content.stream().filter(i -> !filters.containsKey(i)).toList();
        return new InventoryMenuLayout(base.size(), slots, base.border(), base.controls());
    }
}
