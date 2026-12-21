package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.GamePickup;
import ink.ziip.championshipscore.games.hotycodydusky.mechanics.BasinLoot;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import io.papermc.paper.datacomponent.DataComponentTypes;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.UUID;

/** The playing-field inventory. Every control and claimed prize belongs to this run. */
final class BasinHotbar {
    static final int SKILL_SLOT = 4;
    private static final int TOOL_SLOTS = 2;
    private static final Color LIFE_VEST_AMBER = Color.fromRGB(0xF59E2D);
    private static final NamespacedKey OWNER =
            new NamespacedKey("championshipscore", "hoty_loadout");
    private final String session = UUID.randomUUID().toString();
    private final ItemStack filler =
            control(
                    Material.STRUCTURE_VOID,
                    MessageConfig.codeText("games.HotyCodyDusky.items.slot-filled"));
    private final ItemStack barrier =
            control(
                    Material.BARRIER,
                    MessageConfig.codeText("games.HotyCodyDusky.items.slot-locked"),
                    MessageConfig.codeText("games.HotyCodyDusky.items.slot-locked-hint"));
    private final ItemStack visualVest;
    private final ItemStack visualTotemLegs;
    private final EnumMap<PurpleArenaRun.Ability, ItemStack> icons =
            new EnumMap<>(PurpleArenaRun.Ability.class);

    BasinHotbar() {
        visualVest =
                control(
                        Material.LEATHER_CHESTPLATE,
                        MessageConfig.codeText("games.HotyCodyDusky.items.vest"));
        visualVest.unsetData(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        visualVest.editMeta(
                LeatherArmorMeta.class,
                meta -> {
                    meta.setColor(LIFE_VEST_AMBER);
                    meta.setUnbreakable(true);
                });

        visualTotemLegs =
                control(
                        Material.GOLDEN_LEGGINGS,
                        MessageConfig.codeText("games.HotyCodyDusky.items.totem"));
        visualTotemLegs.unsetData(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        visualTotemLegs.editMeta(meta -> meta.setUnbreakable(true));
    }

    boolean hasCarried(Player player, BasinLoot target) {
        var inv = player.getInventory();
        for (int slot = 0; slot < TOOL_SLOTS; slot++) {
            if (BasinLoot.of(inv.getItem(slot)) == target) return true;
        }
        return BasinLoot.of(player.getItemOnCursor()) == target;
    }

    boolean consumeCarried(Player player, BasinLoot target) {
        var inv = player.getInventory();
        for (int slot = 0; slot < TOOL_SLOTS; slot++) {
            ItemStack item = inv.getItem(slot);
            if (BasinLoot.of(item) == target) {
                if (item.getAmount() <= 1) inv.clear(slot);
                else item.setAmount(item.getAmount() - 1);
                return true;
            }
        }
        ItemStack cursor = player.getItemOnCursor();
        if (BasinLoot.of(cursor) == target) {
            if (cursor.getAmount() <= 1) player.setItemOnCursor(null);
            else cursor.setAmount(cursor.getAmount() - 1);
            return true;
        }
        return false;
    }

    /**
     * Keeps chestplate (amber life-vest) and leggings (golden totem greaves) synced with the
     * passive items currently carried in the two tool slots, while hiding both during stealth.
     */
    void syncPassiveArmor(Player player, boolean hiddenForStealth) {
        if (!installed(player)) return;
        var inv = player.getInventory();
        boolean showVest = !hiddenForStealth && hasCarried(player, BasinLoot.VEST);
        boolean showTotem = !hiddenForStealth && hasCarried(player, BasinLoot.TOTEM);

        ItemStack chest = inv.getChestplate();
        if (showVest) {
            if (!owns(chest) || chest.getType() != Material.LEATHER_CHESTPLATE) {
                inv.setChestplate(visualVest.clone());
            }
        } else if (owns(chest)) {
            inv.setChestplate(null);
        }

        ItemStack legs = inv.getLeggings();
        if (showTotem) {
            if (!owns(legs) || legs.getType() != Material.GOLDEN_LEGGINGS) {
                inv.setLeggings(visualTotemLegs.clone());
            }
        } else if (owns(legs)) {
            inv.setLeggings(null);
        }
    }

    boolean breakVest(Player player, boolean hiddenForStealth) {
        if (!consumeCarried(player, BasinLoot.VEST)) return false;
        syncPassiveArmor(player, hiddenForStealth);
        var loc = player.getLocation();
        loc.getWorld().playSound(loc, Sound.ITEM_SHIELD_BLOCK, 1f, 1.05f);
        loc.getWorld().playSound(loc, Sound.ENTITY_ITEM_BREAK, 0.85f, 1.1f);
        loc.getWorld()
                .spawnParticle(
                        Particle.DUST_COLOR_TRANSITION,
                        loc.clone().add(0, 1.1, 0),
                        14,
                        0.35,
                        0.35,
                        0.35,
                        0,
                        BasinParticles.SEA_FOAM);
        return true;
    }

    boolean spendTotem(Player player, boolean hiddenForStealth) {
        if (!consumeCarried(player, BasinLoot.TOTEM)) return false;
        syncPassiveArmor(player, hiddenForStealth);
        return true;
    }

    static boolean toolSlot(int slot) {
        return slot >= 0 && slot < TOOL_SLOTS;
    }

    void prepare(Player player) {
        var inventory = player.getInventory();
        int storageSlots = inventory.getStorageContents().length;
        for (int slot = TOOL_SLOTS; slot < storageSlots; slot++)
            inventory.setItem(slot, slot == SKILL_SLOT ? barrier : filler);
        syncPassiveArmor(player, false);
    }

    boolean installed(Player player) {
        return owns(player.getInventory().getItem(SKILL_SLOT));
    }

    void show(Player player, PurpleArenaRun.Ability ability) {
        var inv = player.getInventory();
        if (!installed(player)) return;
        inv.setItem(
                SKILL_SLOT,
                ability == null
                        ? barrier
                        : icons.computeIfAbsent(
                                ability,
                                a ->
                                        describedControl(
                                                a.icon,
                                                MessageConfig.codeText(
                                                        "games.HotyCodyDusky.items.slot-skill",
                                                        a.title()),
                                                MessageConfig.codeText(a.messageKey + "-hint"),
                                                MessageConfig.codeText(
                                                        "games.HotyCodyDusky.items.slot-controls"),
                                                MessageConfig.codeText(
                                                        "games.HotyCodyDusky.items.slot-shortcuts"))));
    }

    boolean give(Player player, BasinLoot loot, boolean hiddenForStealth) {
        var inv = player.getInventory();
        int held = inv.getHeldItemSlot();
        int first = toolSlot(held) ? held : 0;
        int free = -1;
        int carried = BasinLoot.of(player.getItemOnCursor()) == null ? 0 : 1;
        for (int offset = 0; offset < TOOL_SLOTS; offset++) {
            int slot = (first + offset) % TOOL_SLOTS;
            ItemStack current = inv.getItem(slot);
            if (current == null || current.isEmpty()) {
                if (free < 0) free = slot;
            } else carried++;
        }
        if (free < 0 || carried >= TOOL_SLOTS) return false;
        var stack = loot.stack();
        tag(stack);
        inv.setItem(free, stack);
        syncPassiveArmor(player, hiddenForStealth);
        if (loot == BasinLoot.VEST) {
            player.getWorld()
                    .playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, 0.9f, 1.05f);
        } else if (loot == BasinLoot.TOTEM) {
            player.getWorld()
                    .playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_GOLD, 0.95f, 1.1f);
        }
        return true;
    }

    void clear(Player player) {
        var inv = player.getInventory();
        for (int slot = 0; slot < inv.getSize(); slot++)
            if (owns(inv.getItem(slot))) inv.clear(slot);
        if (owns(player.getItemOnCursor())) player.setItemOnCursor(null);
    }

    private boolean owns(ItemStack stack) {
        return stack != null
                && session.equals(
                        stack.getPersistentDataContainer().get(OWNER, PersistentDataType.STRING));
    }

    private void tag(ItemStack stack) {
        stack.editPersistentDataContainer(
                data -> data.set(OWNER, PersistentDataType.STRING, session));
    }

    private ItemStack control(Material material, String title, String... lore) {
        return control(material, text(title), lore);
    }

    private ItemStack describedControl(Material material, String title, String... lore) {
        return control(material, GamePickup.heldName(text(title), text(lore[0])), lore);
    }

    private ItemStack control(Material material, Component title, String... lore) {
        ItemStack stack = new ItemStack(material);
        stack.editMeta(
                meta -> {
                    meta.displayName(title);
                    if (lore.length > 0)
                        meta.lore(Arrays.stream(lore).map(BasinHotbar::text).toList());
                });
        tag(stack);
        return stack;
    }

    private static Component text(String s) {
        return LegacyText.component(s).decoration(TextDecoration.ITALIC, false);
    }
}
