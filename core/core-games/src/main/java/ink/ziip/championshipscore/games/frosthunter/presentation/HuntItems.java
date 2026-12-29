package ink.ziip.championshipscore.games.frosthunter.presentation;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

public final class HuntItems {
    private static final NamespacedKey PICK =
            new NamespacedKey("championshipscore", "frosthunter_pick");

    private HuntItems() {}

    public static boolean pick(ItemStack item) {
        return item != null
                && item.getType() == Material.DIAMOND_PICKAXE
                && item.getPersistentDataContainer().has(PICK, PersistentDataType.BYTE);
    }

    private static ItemStack named(Material material, String name) {
        var item = new ItemStack(material);
        item.editMeta(
                meta -> {
                    meta.displayName(LegacyText.component(name));
                    meta.setUnbreakable(true);
                });
        return item;
    }

    public static void equip(Player player, ChampionshipTeam team, ItemStack map) {
        var inv = player.getInventory();
        inv.clear();
        var bow = named(Material.BOW, MessageConfig.codeText("games.FrostHunter.bow"));
        bow.addEnchantment(Enchantment.INFINITY, 1);
        inv.setItem(0, bow);
        var pick =
                named(Material.DIAMOND_PICKAXE, MessageConfig.codeText("games.FrostHunter.pick"));
        pick.editMeta(
                meta ->
                        meta.getPersistentDataContainer()
                                .set(PICK, PersistentDataType.BYTE, (byte) 1));
        inv.setItem(2, pick);
        inv.setItem(7, map.clone());
        inv.setItem(
                8, named(Material.COMPASS, MessageConfig.codeText("games.FrostHunter.compass")));
        inv.setItem(9, new ItemStack(Material.ARROW));
        ItemStack[] armor = {
            team.getBoots(), team.getLeggings(), team.getChestPlate(), team.getHelmet()
        };
        for (var part : armor) part.editMeta(meta -> meta.setUnbreakable(true));
        inv.setArmorContents(armor);
        inv.setHeldItemSlot(0);
    }
}
