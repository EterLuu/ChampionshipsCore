package ink.ziip.championshipscore.core.game.framework;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.Set;

public final class KitAndEquipmentTrait implements MechanicTrait<GameStageEnum> {
    public enum Armor {
        HELMET,
        HELMET_AND_LEGGINGS,
        PRESERVE_LEGGINGS,
        BOOTS,
        NONE
    }

    public record Kit(
            Armor armor,
            Map<Integer, ItemStack> items,
            Set<Integer> lockedSlots,
            boolean allowDrops,
            boolean lockInventory) {
        public Kit(
                Armor armor,
                Map<Integer, ItemStack> items,
                Set<Integer> lockedSlots,
                boolean allowDrops) {
            this(armor, items, lockedSlots, allowDrops, false);
        }

        public Kit {
            items = Map.copyOf(items);
            lockedSlots = Set.copyOf(lockedSlots);
        }

        public boolean canMove(int slot) {
            return !lockInventory && !lockedSlots.contains(slot);
        }

        public boolean canDrop(int slot) {
            return allowDrops && canMove(slot);
        }
    }

    public void clear(Player player) {
        player.getInventory().clear();
    }

    public void equip(Player player, ChampionshipTeam team, Kit kit) {
        clear(player);
        armor(player, team, kit.armor());
        kit.items().forEach((slot, item) -> player.getInventory().setItem(slot, item.clone()));
    }

    public void armor(Player player, ChampionshipTeam team, Armor armor) {
        var inventory = player.getInventory();
        inventory.setHelmet(
                armor == Armor.NONE || armor == Armor.BOOTS ? null : team.getHelmet().clone());
        inventory.setChestplate(null);
        if (armor != Armor.PRESERVE_LEGGINGS)
            inventory.setLeggings(
                    armor == Armor.HELMET_AND_LEGGINGS ? team.getLeggings().clone() : null);
        inventory.setBoots(armor == Armor.BOOTS ? team.getBoots().clone() : null);
    }
}
