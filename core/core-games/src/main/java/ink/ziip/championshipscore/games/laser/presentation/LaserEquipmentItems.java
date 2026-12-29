package ink.ziip.championshipscore.games.laser.presentation;

import ink.ziip.championshipscore.core.config.message.ConfiguredGui;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.GamePickup;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Configured utility items retain their game-owned markers and mechanical metadata. */
public final class LaserEquipmentItems {
    private static final Set<String> BOX_TYPES =
            Set.of("gun-selector", "grenade", "strike", "reveal", "shield");

    private LaserEquipmentItems() {}

    public static ItemStack box(String type, NamespacedKey marker) {
        if (!BOX_TYPES.contains(type))
            throw new IllegalArgumentException("Unknown LaserBox equipment: " + type);
        ItemStack item = create(GameTypeEnum.LaserBox, type, marker, false);
        item.editMeta(
                meta -> {
                    var lore = meta.lore();
                    if (meta.hasDisplayName() && lore != null && !lore.isEmpty())
                        meta.displayName(
                                GamePickup.heldName(
                                        meta.displayName(),
                                        Component.join(
                                                JoinConfiguration.separator(Component.space()),
                                                lore)));
                });
        return item;
    }

    public static ItemStack showdownSelector(NamespacedKey marker) {
        return create(GameTypeEnum.LaserShowdown, "gun-selector", marker, true);
    }

    public static String name(String type) {
        return MessageConfig.codeText(
                switch (type) {
                    case "gun-selector" -> "games.common.laser-equipment.gun-selector";
                    case "grenade" -> "games.common.laser-equipment.grenade";
                    case "strike" -> "games.common.laser-equipment.strike";
                    case "reveal" -> "games.common.laser-equipment.reveal";
                    case "shield" -> "games.common.laser-equipment.shield";
                    case LaserGunItems.MELEE_TYPE -> "games.common.laser-equipment.melee";
                    default ->
                            throw new IllegalArgumentException("Unknown laser equipment: " + type);
                });
    }

    private static ItemStack create(
            GameTypeEnum game, String type, NamespacedKey marker, boolean unbreakable) {
        ItemStack item =
                ConfiguredGui.item(
                        "laser.equipment." + game.configurationName() + "." + type,
                        Map.of("name", name(type)),
                        Material.PAPER,
                        Component.empty(),
                        List.of(),
                        false);
        var meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(marker, PersistentDataType.STRING, type);
        if (unbreakable) {
            meta.setUnbreakable(true);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        }
        item.setItemMeta(meta);
        return item;
    }
}
