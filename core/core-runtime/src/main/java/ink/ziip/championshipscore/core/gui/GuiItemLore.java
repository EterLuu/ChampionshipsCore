package ink.ziip.championshipscore.core.gui;

import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;

import net.kyori.adventure.text.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Expand a dynamic row marker before performing the single parameter substitution. */
public final class GuiItemLore {
    private GuiItemLore() {}

    public static List<Component> expand(
            List<String> template, Map<String, ?> values, String marker, List<Component> rows) {
        var tokens = ComponentTemplates.arguments(values);
        List<Component> lore = new ArrayList<>();
        for (String line : template) {
            if (line.equals(marker)) lore.addAll(rows);
            else lore.add(ComponentTemplates.render(line, tokens));
        }
        return List.copyOf(lore);
    }
}
