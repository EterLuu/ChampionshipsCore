package ink.ziip.championshipscore.core.game.arena;

import io.papermc.paper.datacomponent.item.ResolvableProfile;

import net.kyori.adventure.text.Component;

import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.List;
import java.util.function.Consumer;

/**
 * Appearance and hit effects of a stationary player double. Its arena owns eligibility and
 * lifetime.
 */
public final class PlayerDecoy {
    public static final int LIFETIME_TICKS = 300;

    private PlayerDecoy() {}

    public static Mannequin spawn(Player player, Consumer<Mannequin> appearance) {
        return player.getWorld()
                .spawn(
                        player.getLocation(),
                        Mannequin.class,
                        e -> {
                            e.setPersistent(false);
                            e.setAI(false);
                            e.setImmovable(true);
                            e.setSilent(true);
                            e.setRemoveWhenFarAway(false);
                            e.setInvulnerable(true);
                            appearance.accept(e);
                        });
    }

    public static void mislead(Player attacker) {
        attacker.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0));
        attacker.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 0));
    }

    public static void copyAppearance(Player source, Mannequin model, Component name) {
        model.setProfile(ResolvableProfile.resolvableProfile(source.getPlayerProfile()));
        model.customName(name);
        model.setCustomNameVisible(true);
        model.setDescription(null);
        model.setCanPickupItems(false);
        var inventory = source.getInventory();
        var gear = model.getEquipment();
        for (var slot :
                List.of(
                        EquipmentSlot.HEAD,
                        EquipmentSlot.CHEST,
                        EquipmentSlot.LEGS,
                        EquipmentSlot.FEET,
                        EquipmentSlot.HAND,
                        EquipmentSlot.OFF_HAND)) {
            var item = inventory.getItem(slot);
            gear.setItem(slot, item == null ? null : item.clone());
        }
    }
}
