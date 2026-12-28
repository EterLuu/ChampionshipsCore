package ink.ziip.championshipscore.games.acerace.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.AceRaceMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.util.Enchants;
import ink.ziip.championshipscore.games.acerace.geometry.AceRaceSpeedStations;
import ink.ziip.championshipscore.games.acerace.mechanics.AceRaceEquipment;
import ink.ziip.championshipscore.games.acerace.mechanics.AceRaceLaunchPads;

import io.papermc.paper.registry.keys.EnchantmentKeys;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

final class RaceTrackEffects {
    private final AceRaceSession area;
    private final RuntimePlugin plugin;

    RaceTrackEffects(AceRaceSession area, RuntimePlugin plugin) {
        this.area = area;
        this.plugin = plugin;
    }

    private static final int JUMP_BOOST_DURATION_TICKS = 14;

    private static final int SPEED_BOOST_DURATION_TICKS = 80;

    private static final int RED_SPEED_DURATION_TICKS = 6;

    private static final int ENVIRONMENTAL_EFFECT_DURATION_TICKS = 40;

    private static final int BASE_SPEED_AMPLIFIER = 0;

    private static final int YELLOW_SPEED_AMPLIFIER = 2;

    /** Potion amplifier 9 is Speed X (the Bukkit amplifier is one below the displayed level). */
    private static final int RED_SPEED_AMPLIFIER = 9;

    private static final int DEPTH_STRIDER_LEVEL = 3;

    private static final int DOLPHINS_GRACE_DEPTH_STRIDER_LEVEL = 1;

    void handleTrackBlockFeature(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        Block block = findTrackFeatureBlock(player.getLocation());
        if (block == null) {
            area.clearTrackContact(uuid);
            area.launchPads.cancelPending(uuid);
            return;
        }
        Material material = block.getType();
        var track = area.tracks.get(uuid);
        boolean continuing = track.on(material);
        if (!track.enter(block)) return;
        if (!AceRaceLaunchPads.isLaunchPad(material)) area.launchPads.cancelPending(uuid);

        switch (material) {
            case YELLOW_GLAZED_TERRACOTTA -> {
                plugin.getMovementAuthority().notifySpeedBoost(player, SPEED_BOOST_DURATION_TICKS);
                player.addPotionEffect(
                        new PotionEffect(
                                PotionEffectType.SPEED,
                                SPEED_BOOST_DURATION_TICKS,
                                YELLOW_SPEED_AMPLIFIER,
                                true,
                                false,
                                false));
                if (continuing) return;
                player.playSound(player.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.4F, 1.5F);
                CoreMessages.sendActionBar(player, AceRaceMessages.ACE_RACE_SPEED_BOOST);
            }
            case LIME_GLAZED_TERRACOTTA -> {
                plugin.getMovementAuthority().notifyJumpBoost(player, JUMP_BOOST_DURATION_TICKS);
                player.addPotionEffect(
                        new PotionEffect(
                                PotionEffectType.JUMP_BOOST,
                                JUMP_BOOST_DURATION_TICKS,
                                7,
                                true,
                                false,
                                false));
                if (continuing) return;
                player.playSound(player.getLocation(), Sound.BLOCK_SLIME_BLOCK_FALL, 0.4F, 1.2F);
                CoreMessages.sendActionBar(player, AceRaceMessages.ACE_RACE_JUMP_PAD);
            }
            case RED_WOOL, ORANGE_WOOL -> area.launchPads.arm(player, material);
            default -> {}
        }
    }

    private static boolean isTrackFeature(@NotNull Material material) {
        return material == Material.YELLOW_GLAZED_TERRACOTTA
                || material == Material.LIME_GLAZED_TERRACOTTA
                || material == Material.RED_WOOL
                || material == Material.ORANGE_WOOL;
    }

    private static @Nullable Block findTrackFeatureBlock(@NotNull Location location) {
        Block playerBlock = location.getBlock();
        Block directlyBelow = playerBlock.getRelative(0, -1, 0);
        if (isTrackFeature(directlyBelow.getType())) return directlyBelow;
        Block twoBlocksBelow = playerBlock.getRelative(0, -2, 0);
        if (twoBlocksBelow.getType() == Material.YELLOW_GLAZED_TERRACOTTA) return twoBlocksBelow;
        return null;
    }

    void refreshEnvironmentalEffects() {
        for (UUID uuid : area.participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && area.isGameplayParticipant(player))
                handleEnvironmentalEffects(player);
        }
    }

    void handleEnvironmentalEffects(@NotNull Player player) {
        if (player.isInWater()) {
            player.addPotionEffect(
                    new PotionEffect(
                            PotionEffectType.CONDUIT_POWER,
                            ENVIRONMENTAL_EFFECT_DURATION_TICKS,
                            0,
                            true,
                            false,
                            false));
            applyWaterEnvironmentSpeed(player);
            return;
        }
        applyBaseSpeed(player, false);
    }

    private void applyWaterEnvironmentSpeed(@NotNull Player player) {
        PotionEffect current = player.getPotionEffect(PotionEffectType.SPEED);
        if (current != null && current.getAmplifier() == YELLOW_SPEED_AMPLIFIER) {
            player.removePotionEffect(PotionEffectType.SPEED);
        }
        applyBaseSpeed(player, false);
    }

    void handleRedSpeedStation(
            @NotNull Player player, @NotNull Location previous, @NotNull Location current) {
        // A pad launch can enter a pool before isInWater reflects the new feet block.
        boolean inWater = player.isInWater() || isWaterAt(previous) || isWaterAt(current);
        boolean inside = AceRaceSpeedStations.crossed(previous, current, inWater);
        boolean entered = area.tracks.get(player.getUniqueId()).enterSpeedStation(inside);
        if (inside) {
            plugin.getMovementAuthority().notifySpeedBoost(player, RED_SPEED_DURATION_TICKS);
            player.addPotionEffect(
                    new PotionEffect(
                            PotionEffectType.SPEED,
                            RED_SPEED_DURATION_TICKS,
                            RED_SPEED_AMPLIFIER,
                            true,
                            false,
                            false));
            player.addPotionEffect(
                    new PotionEffect(
                            PotionEffectType.DOLPHINS_GRACE,
                            RED_SPEED_DURATION_TICKS,
                            0,
                            true,
                            false,
                            false));
            // Red terracotta is an intentional speed source. Do not let the launch-flight budget
            // immediately rescale away the first accelerated movement after a pad sends the racer
            // here.
            area.launchPads.releaseFlight(player.getUniqueId());
            if (!entered) return;
            CoreMessages.sendActionBar(player, MessageConfig.codeText("games.AceRace.red-boost"));
            player.playSound(player.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 0.4F, 1.45F);
        }
    }

    private static boolean isWaterAt(@NotNull Location location) {
        World world = location.getWorld();
        if (world == null) return false;
        Block block = location.getBlock();
        return block.getType() == Material.WATER
                || block.getRelative(0, -1, 0).getType() == Material.WATER;
    }

    void applyBaseSpeed(@NotNull Player player, boolean replaceCurrent) {
        PotionEffect current = player.getPotionEffect(PotionEffectType.SPEED);
        if (!replaceCurrent && current != null) return;
        if (replaceCurrent) player.removePotionEffect(PotionEffectType.SPEED);
        player.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.SPEED,
                        PotionEffect.INFINITE_DURATION,
                        BASE_SPEED_AMPLIFIER,
                        true,
                        false,
                        false));
    }

    void giveTeamArmor() {
        for (UUID uuid : area.participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && area.isGameplayParticipant(player)) giveTeamArmor(player);
        }
    }

    void giveTeamArmor(@NotNull Player player) {
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player.getUniqueId());
        if (team == null) return;
        player.getInventory().setHelmet(unbreakable(team.getHelmet()));
        player.getInventory().setLeggings(unbreakableSwiftSneakLeggings(team.getLeggings()));
        player.getInventory().setBoots(unbreakableDepthStriderBoots(team.getBoots()));
    }

    private static @NotNull ItemStack unbreakable(@NotNull ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private static @NotNull ItemStack unbreakableSwiftSneakLeggings(@NotNull ItemStack leggings) {
        ItemMeta meta = leggings.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.SWIFT_SNEAK), 3, true);
            leggings.setItemMeta(meta);
        }
        return leggings;
    }

    private static @NotNull ItemStack unbreakableDepthStriderBoots(@NotNull ItemStack boots) {
        ItemMeta meta = boots.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addEnchant(Enchants.get(EnchantmentKeys.DEPTH_STRIDER), DEPTH_STRIDER_LEVEL, true);
            boots.setItemMeta(meta);
        }
        return boots;
    }

    private static void setDepthStriderLevel(@NotNull PlayerInventory inventory, int level) {
        ItemStack boots = inventory.getBoots();
        if (boots == null) return;
        ItemMeta meta = boots.getItemMeta();
        if (meta == null) return;
        meta.removeEnchant(Enchants.get(EnchantmentKeys.DEPTH_STRIDER));
        meta.addEnchant(Enchants.get(EnchantmentKeys.DEPTH_STRIDER), level, true);
        boots.setItemMeta(meta);
        inventory.setBoots(boots);
    }

    /** Returns whether at least one trident was removed from any player inventory slot. */
    private boolean removeAllTridents(@NotNull Player player) {
        boolean removed = false;
        PlayerInventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item != null && item.getType() == Material.TRIDENT) {
                inventory.setItem(slot, null);
                removed = true;
            }
        }
        return removed;
    }

    /** Removes race-issued elytras that a player may have moved out of the chestplate slot. */
    private static void removeAllElytrasOutsideChestplate(@NotNull PlayerInventory inventory) {
        ItemStack[] storage = inventory.getStorageContents();
        for (int slot = 0; slot < storage.length; slot++) {
            ItemStack item = storage[slot];
            if (item != null && item.getType() == Material.ELYTRA) {
                inventory.setItem(slot, null);
            }
        }
        ItemStack offHand = inventory.getItemInOffHand();
        if (offHand.getType() == Material.ELYTRA) {
            inventory.setItemInOffHand(null);
        }
    }

    private static @NotNull ItemStack createRiptideTrident() {
        ItemStack trident = new ItemStack(Material.TRIDENT);
        trident.addEnchantment(Enchants.get(EnchantmentKeys.RIPTIDE), 1);
        ItemMeta meta = trident.getItemMeta();
        meta.setUnbreakable(true);
        trident.setItemMeta(meta);
        return trident;
    }

    private static @NotNull ItemStack createCourseElytra() {
        ItemStack elytra = new ItemStack(Material.ELYTRA);
        ItemMeta meta = elytra.getItemMeta();
        meta.setUnbreakable(true);
        elytra.setItemMeta(meta);
        return elytra;
    }

    void applyProgressPointEquipment(@NotNull Player player, @NotNull AceRaceEquipment equipment) {
        PlayerInventory inventory = player.getInventory();
        setDepthStriderLevel(
                inventory,
                equipment == AceRaceEquipment.DOLPHINS_GRACE
                        ? DOLPHINS_GRACE_DEPTH_STRIDER_LEVEL
                        : DEPTH_STRIDER_LEVEL);
        // Elytra can be manually unequipped into storage/off-hand. Clear those copies whenever
        // the stage changes so an old elytra cannot be carried into a different equipment stage.
        removeAllElytrasOutsideChestplate(inventory);
        ItemStack chestplate = inventory.getChestplate();
        if (equipment != AceRaceEquipment.ELYTRA
                && chestplate != null
                && chestplate.getType() == Material.ELYTRA) {
            inventory.setChestplate(null);
        }
        if (equipment != AceRaceEquipment.TRIDENT) removeAllTridents(player);
        if (equipment != AceRaceEquipment.DOLPHINS_GRACE) {
            player.removePotionEffect(PotionEffectType.DOLPHINS_GRACE);
        }

        if (equipment == AceRaceEquipment.ELYTRA) {
            if (chestplate == null || chestplate.getType() != Material.ELYTRA) {
                plugin.getMovementAuthority().grantTemporaryFlightExemption(player, 20);
                inventory.setChestplate(createCourseElytra());
                player.playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_ELYTRA, 0.4F, 1F);
            }
        } else if (equipment == AceRaceEquipment.TRIDENT && !hasTrident(player)) {
            inventory.addItem(createRiptideTrident());
            player.playSound(player.getLocation(), Sound.ITEM_TRIDENT_RETURN, 0.4F, 1.25F);
        } else if (equipment == AceRaceEquipment.DOLPHINS_GRACE) {
            player.addPotionEffect(
                    new PotionEffect(
                            PotionEffectType.DOLPHINS_GRACE,
                            PotionEffect.INFINITE_DURATION,
                            0,
                            true,
                            false,
                            false));
            if (player.isInWater()) applyWaterEnvironmentSpeed(player);
        }
    }

    /** Rebuilds the deterministic race loadout for players who were offline when the race began. */
    void restoreRacerEquipment(@NotNull Player player) {
        player.getInventory().clear();
        giveTeamArmor(player);
        int reached = area.raceProgress.nextPoint(player.getUniqueId()) - 1;
        applyProgressPointEquipment(
                player,
                reached >= 0 && reached < area.course.progressPoints().size()
                        ? area.course.progressPoints().get(reached).equipment()
                        : AceRaceEquipment.NONE);
        // A full respawn or reconnect can clear the client's armor slots even
        // when the rebuilt items match the previous inventory exactly.
        player.updateInventory();
    }

    void announceProgressPointEquipment(
            @NotNull Player player, @NotNull AceRaceEquipment equipment) {
        if (equipment == AceRaceEquipment.ELYTRA) {
            CoreMessages.sendActionBar(player, AceRaceMessages.ACE_RACE_RECEIVED_ELYTRA);
        } else if (equipment == AceRaceEquipment.TRIDENT) {
            CoreMessages.sendActionBar(player, AceRaceMessages.ACE_RACE_RECEIVED_TRIDENT);
        } else if (equipment == AceRaceEquipment.DOLPHINS_GRACE) {
            CoreMessages.sendActionBar(player, AceRaceMessages.ACE_RACE_RECEIVED_DOLPHINS_GRACE);
        }
    }

    private static boolean hasTrident(@NotNull Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.getType() == Material.TRIDENT) return true;
        }
        return false;
    }
}
