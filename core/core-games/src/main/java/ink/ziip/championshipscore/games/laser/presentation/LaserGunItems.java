package ink.ziip.championshipscore.games.laser.presentation;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.LaserBoxMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.laser.mechanics.LaserGunMechanics;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Shared weapon items; existing laser-box message keys preserve installed custom translations. */
public final class LaserGunItems {
    /** Shooter hotbar shared by every laser game: gun, rounds left, sword, then supplies. */
    public static final int GUN_SLOT = 0;

    public static final int AMMO_SLOT = 1;
    public static final int MELEE_SLOT = 2;
    public static final String AMMO_TYPE = "ammo";
    public static final String MELEE_TYPE = "melee";

    private static final String AMMO_TEMPLATE = "laser.equipment.ammo";
    private static final String MELEE_TEMPLATE = "laser.equipment.melee";

    private LaserGunItems() {}

    /** Reads only this game's item marker; unrelated item metadata never identifies a weapon. */
    public static String type(ItemStack item, NamespacedKey itemKey) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta()
                .getPersistentDataContainer()
                .get(itemKey, PersistentDataType.STRING);
    }

    public static LaserGun gun(ItemStack item, NamespacedKey itemKey) {
        return LaserGun.fromId(type(item, itemKey));
    }

    public static ItemStack gunItem(
            Plugin plugin, NamespacedKey itemKey, LaserGun gun, LaserGun selected) {
        ItemStack result = new ItemStack(gun.material());
        ItemMeta meta = result.getItemMeta();
        if (meta == null) return result;
        applyPresentation(
                meta,
                "laser.equipment.guns." + gun.id(),
                selected == gun ? "selected" : "idle",
                presentation(gun));
        meta.getPersistentDataContainer()
                .set(itemKey, PersistentDataType.STRING, "gun:" + gun.id());
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        meta.setUnbreakable(true);
        result.setItemMeta(meta);
        LaserGunMechanics.configureGunItem(
                result, new NamespacedKey(plugin, "laser-fire-rate-" + gun.id()));
        return result;
    }

    /** Values shared by equipped weapons and the configurable selection view. */
    static Map<String, String> presentation(LaserGun gun) {
        String controls =
                switch (gun) {
                    case SNIPER -> "games.common.laser-gun-controls.sniper";
                    case SMG, MACHINE -> "games.common.laser-gun-controls.automatic";
                    default -> "games.common.laser-gun-controls.single";
                };
        return Map.of(
                "name", gunName(gun),
                "description", gunDescription(gun),
                "controls", MessageConfig.codeText(controls),
                "magazine-summary",
                        MessageTemplate.render(
                                text(LaserBoxMessages.LASER_BOX_GUN_MAGAZINE),
                                Map.of(
                                        "%magazine%",
                                        Integer.toString(gun.magazine()),
                                        "%seconds%",
                                        formatSeconds(gun.reloadTicks()))),
                "fire-rate-summary",
                        MessageTemplate.render(
                                text(LaserBoxMessages.LASER_BOX_GUN_FIRE_RATE),
                                Map.of("%rate%", formatRate(gun.shotsPerSecond()))),
                "selected-label", text(LaserBoxMessages.LASER_BOX_GUN_SELECTED));
    }

    public static String gunName(LaserGun gun) {
        return text(
                switch (gun) {
                    case SNIPER -> LaserBoxMessages.LASER_BOX_GUN_SNIPER_NAME;
                    case RIFLE -> LaserBoxMessages.LASER_BOX_GUN_RIFLE_NAME;
                    case SMG -> LaserBoxMessages.LASER_BOX_GUN_SMG_NAME;
                    case MACHINE -> LaserBoxMessages.LASER_BOX_GUN_MACHINE_NAME;
                    case SHOTGUN -> LaserBoxMessages.LASER_BOX_GUN_SHOTGUN_NAME;
                });
    }

    private static String gunDescription(LaserGun gun) {
        return text(
                switch (gun) {
                    case SNIPER -> LaserBoxMessages.LASER_BOX_GUN_SNIPER_DESCRIPTION;
                    case RIFLE -> LaserBoxMessages.LASER_BOX_GUN_RIFLE_DESCRIPTION;
                    case SMG -> LaserBoxMessages.LASER_BOX_GUN_SMG_DESCRIPTION;
                    case MACHINE -> LaserBoxMessages.LASER_BOX_GUN_MACHINE_DESCRIPTION;
                    case SHOTGUN -> LaserBoxMessages.LASER_BOX_GUN_SHOTGUN_DESCRIPTION;
                });
    }

    private static String formatSeconds(int ticks) {
        return String.format(Locale.ROOT, "%.1f", ticks / 20.0D);
    }

    private static String formatRate(double rate) {
        return java.math.BigDecimal.valueOf(rate).stripTrailingZeros().toPlainString();
    }

    static String text(String value) {
        return value == null ? "" : value;
    }

    private static void applyPresentation(
            ItemMeta meta, String path, String state, Map<String, String> values) {
        var template = GuiConfig.itemTemplate(path, state);
        var replacements = new HashMap<String, String>();
        values.forEach((key, value) -> replacements.put("%" + key + "%", value));
        var title = LegacyText.component(MessageTemplate.render(template.title(), replacements));
        if (AMMO_TEMPLATE.equals(path) || MELEE_TEMPLATE.equals(path))
            title = title.decoration(TextDecoration.ITALIC, false);
        meta.displayName(title);
        // Installed GUI files can still contain the old sword instructions.
        if (!MELEE_TEMPLATE.equals(path))
            meta.lore(
                    template.lore().stream()
                            .map(
                                    line ->
                                            LegacyText.component(
                                                    MessageTemplate.render(line, replacements)))
                            .toList());
        if (template.glint()) meta.setEnchantmentGlintOverride(true);
    }

    public static void showCombatStatus(
            Player player, LaserGun gun, int ammo, int reloadTicks, int protectionTicks) {
        if (gun == null && protectionTicks <= 0) return;
        String text =
                gun == null
                        ? ""
                        : reloadTicks > 0
                                ? text(LaserBoxMessages.LASER_BOX_RELOAD)
                                : text(LaserBoxMessages.LASER_BOX_AMMO);
        if (gun != null)
            text =
                    MessageTemplate.render(
                            text,
                            Map.of(
                                    "%gun%", gunName(gun),
                                    "%ammo%", Integer.toString(ammo),
                                    "%magazine%", Integer.toString(gun.magazine()),
                                    "%seconds%", formatSeconds(reloadTicks)));
        if (protectionTicks > 0)
            text +=
                    MessageConfig.codeText(
                            "games.common.laser-combat.protection", formatSeconds(protectionTicks));
        CoreMessages.sendActionBar(player, LegacyText.component(text));
    }

    /** Slot two shows the rounds left as poppies; a single wither rose marks an empty magazine. */
    public static void syncAmmo(Player player, NamespacedKey itemKey, int ammo) {
        Material material = ammo > 0 ? Material.POPPY : Material.WITHER_ROSE;
        int amount = Math.max(1, ammo);
        ItemStack current = player.getInventory().getItem(AMMO_SLOT);
        if (current != null
                && current.getType() == material
                && AMMO_TYPE.equals(type(current, itemKey))) {
            if (current.getAmount() != amount) current.setAmount(amount);
            return;
        }
        ItemStack stack = new ItemStack(material, amount);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            applyPresentation(
                    meta,
                    AMMO_TEMPLATE,
                    null,
                    Map.of(
                            "name",
                            text(
                                    ammo > 0
                                            ? LaserBoxMessages.LASER_BOX_AMMO_ITEM
                                            : LaserBoxMessages.LASER_BOX_AMMO_EMPTY_ITEM)));
            meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, AMMO_TYPE);
            stack.setItemMeta(meta);
        }
        player.getInventory().setItem(AMMO_SLOT, stack);
    }

    /**
     * The slot-three sword. Games deal its damage themselves, so the item carries none: otherwise
     * the client predicts a vanilla hit and brakes the sprinting attacker. Attack speed stays
     * native so that the charge indicator matches the sword's cadence.
     */
    public static ItemStack meleeItem(NamespacedKey itemKey) {
        ItemStack stack = new ItemStack(Material.DIAMOND_SWORD);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) return stack;
        applyPresentation(
                meta, MELEE_TEMPLATE, null, Map.of("name", LaserEquipmentItems.name(MELEE_TYPE)));
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, MELEE_TYPE);
        meta.addAttributeModifier(
                Attribute.ATTACK_DAMAGE, meleeModifier(itemKey, "laser-melee-damage", -1.0D));
        meta.addAttributeModifier(
                Attribute.ATTACK_SPEED, meleeModifier(itemKey, "laser-melee-speed", -2.4D));
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_UNBREAKABLE);
        meta.setUnbreakable(true);
        stack.setItemMeta(meta);
        return stack;
    }

    private static AttributeModifier meleeModifier(
            NamespacedKey itemKey, String name, double amount) {
        return new AttributeModifier(
                new NamespacedKey(itemKey.getNamespace(), name),
                amount,
                AttributeModifier.Operation.ADD_NUMBER,
                EquipmentSlotGroup.MAINHAND);
    }

    public static boolean holdsMelee(Player player, NamespacedKey itemKey) {
        return MELEE_TYPE.equals(type(player.getInventory().getItemInMainHand(), itemKey));
    }

    /** Ammunition and the sword weigh nothing, so carrying them moves like empty hands. */
    public static boolean freeHands(Player player, NamespacedKey itemKey) {
        ItemStack held = player.getInventory().getItemInMainHand();
        ItemStack offHand = player.getInventory().getItemInOffHand();
        String type = type(held, itemKey);
        return (held == null
                        || held.getType().isAir()
                        || AMMO_TYPE.equals(type)
                        || MELEE_TYPE.equals(type))
                && (offHand == null || offHand.getType().isAir());
    }
}
