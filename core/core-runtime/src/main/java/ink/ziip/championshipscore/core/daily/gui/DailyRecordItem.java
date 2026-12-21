package ink.ziip.championshipscore.core.daily.gui;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.gui.GuiItemLore;
import ink.ziip.championshipscore.core.gui.GuiMenu;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A full lore template inserts computed metric rows at its explicit records marker. */
final class DailyRecordItem {
    private DailyRecordItem() {}

    static ItemStack render(
            String path,
            GameTypeEnum game,
            String name,
            Map<String, ?> parameters,
            List<Component> records,
            boolean glint) {
        var item = spec(path, game, name, parameters, records, glint);
        return GuiMenu.item(item.material(), item.title(), item.lore(), item.glint());
    }

    static GuiConfig.ItemSpec spec(
            String path,
            GameTypeEnum game,
            String name,
            Map<String, ?> parameters,
            List<Component> records,
            boolean glint) {
        var values = new HashMap<String, Object>(parameters);
        String state = game == null ? null : game.configurationName();
        Material icon = Material.PAPER;
        Component title = Component.text(name);
        if (game != null) {
            var display = MessageConfig.gameDisplay(game);
            icon = Material.matchMaterial(display.material());
            var color = TextColor.fromHexString(display.color());
            title = Component.text(parameters.containsKey("map") ? name : display.name(), color);
            values.put("game", Component.text(display.name(), color));
        }
        values.put("name", title);
        var spec =
                GuiConfig.item(
                        path,
                        state,
                        values,
                        new GuiConfig.ItemSpec(-1, icon, title, List.of(), glint));
        return new GuiConfig.ItemSpec(
                spec.slot(),
                spec.material(),
                spec.title(),
                lore(path, state, values, records),
                spec.glint());
    }

    static List<Component> lore(
            String path, String state, Map<String, ?> values, List<Component> records) {
        return expandRecords(GuiConfig.itemLoreTemplate(path, state), values, records);
    }

    static List<Component> expandRecords(
            List<String> template, Map<String, ?> values, List<Component> records) {
        return GuiItemLore.expand(template, values, "%records%", records);
    }
}
