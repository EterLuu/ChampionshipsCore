package ink.ziip.championshipscore.platform.bukkit.gui;

import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.InventoryItemTemplate;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

/** Stateless rendering of an immutable Core-owned item template on either Bukkit platform. */
public final class InventoryItems {
    private InventoryItems() {}

    public static Component text(String template, Map<String, ?> values) {
        var args = new java.util.HashMap<String, Component>();
        values.forEach(
                (key, argument) -> {
                    if (argument instanceof Component component) {
                        args.put(key, component);
                        return;
                    }
                    String value = argument.toString();
                    args.put(
                            key,
                            switch (key) {
                                case "%prefix%", "%card-title%", "%win-hint%", "%click-hint%" ->
                                        LegacyText.component(value);
                                case "%player%", "%formatted-player%", "%team-label%", "%title%" ->
                                        LegacyText.legacyComponent(value);
                                default -> Component.text(value);
                            });
                });
        return ComponentTemplates.render(template, args)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /**
     * Use the receiving server's native registry during PREPARE, before a player opens the menu.
     */
    public static Material material(InventoryItemTemplate template) {
        var material = Material.getMaterial(template.material());
        if (material == null || !material.isItem() || material.isAir())
            throw new IllegalArgumentException(
                    "Invalid menu item material: " + template.material());
        return material;
    }

    public static ItemStack render(InventoryItemTemplate template, Map<String, ?> values) {
        var item = new ItemStack(material(template));
        item.editMeta(
                meta -> {
                    meta.displayName(text(template.title(), values));
                    meta.lore(template.lore().stream().map(line -> text(line, values)).toList());
                    meta.setEnchantmentGlintOverride(template.glint());
                });
        return item;
    }
}
