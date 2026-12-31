package ink.ziip.championshipscore.games.laserbox.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.games.laser.mechanics.LaserGunMechanics;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.presentation.LaserEquipmentItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunMenu;
import ink.ziip.championshipscore.games.laser.presentation.LaserZoom;
import ink.ziip.championshipscore.games.laser.runtime.LaserChoices;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponSelection;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.*;

/**
 * Match choices persist between rounds. Menu admission is scoped to a connection, round and life.
 */
final class LaserBoxLoadout {
    private final LaserBoxSession area;
    private final RuntimePlugin plugin;
    private final NamespacedKey itemKey;

    /** Passive right-click repeats every four client ticks; expire promptly after key release. */
    private static final int AIM_INPUT_GRACE_TICKS = LaserGunMechanics.AIM_INPUT_GRACE_TICKS;

    private static final int GUN_SELECTOR_SLOT = 8;
    private static final String GUN_SELECTOR_TYPE = "gun-selector";

    /** Supplies kept in the hotbar until used; they are the only items a death leaves behind. */
    private static final Set<String> CONSUMABLES = Set.of("grenade", "strike", "reveal");

    private LaserChoices choices;

    /** Players currently receiving LaserBox's movement speed effect. */
    private final Set<UUID> movementSpeed = new HashSet<>();

    private final Set<UUID> movementSlow = new HashSet<>();
    private final Map<UUID, Integer> bulletSlowUntil = new HashMap<>();
    private final Map<UUID, Integer> aimingUntil = new HashMap<>();
    private LaserZoom zoom;

    LaserBoxLoadout(LaserBoxSession area, RuntimePlugin plugin, NamespacedKey itemKey) {
        this.area = area;
        this.plugin = plugin;
        this.itemKey = itemKey;
    }

    void beginRound(LaserChoices selections) {
        choices = selections;
    }

    void endRound() {
        choices = null;
    }

    void spawn(Player player, boolean teaching) {
        if (teaching) {
            int slot = LaserGunItems.GUN_SLOT;
            for (var gun : LaserGun.values()) {
                player.getInventory()
                        .setItem(slot, LaserGunItems.gunItem(plugin, itemKey, gun, null));
                player.setCooldown(gun.material(), 0);
                slot = slot == LaserGunItems.GUN_SLOT ? LaserGunItems.MELEE_SLOT + 1 : slot + 1;
            }
            giveMelee(player);
            var first = LaserGun.values()[0];
            area.round().practiceGun(player.getUniqueId(), first);
            syncAmmoItem(player, first);
            return;
        }
        equipGun(player, choices.selected(player.getUniqueId()));
        giveMelee(player);
        player.getInventory()
                .setItem(GUN_SELECTOR_SLOT, LaserEquipmentItems.box(GUN_SELECTOR_TYPE, itemKey));
    }

    private void giveMelee(Player player) {
        player.getInventory().setItem(LaserGunItems.MELEE_SLOT, LaserGunItems.meleeItem(itemKey));
    }

    boolean selector(String type) {
        return GUN_SELECTOR_TYPE.equals(type);
    }

    boolean consumable(String type) {
        return type != null && CONSUMABLES.contains(type);
    }

    void slow(UUID id, int tick) {
        bulletSlowUntil.put(id, tick + 20);
    }

    void resetEffects() {
        movementSpeed.clear();
        movementSlow.clear();
        bulletSlowUntil.clear();
        aimingUntil.clear();
        if (zoom != null) zoom.close();
        zoom = null;
    }

    void openGunMenu(Player player) {
        long generation = area.slot().captureGameGeneration();
        if (!area.slot().isCurrentParticipantConnection(generation, player)
                || !area.isGameplayParticipant(player)
                || area.slot().isIntroductionPhase()
                || LaserGunMenu.isOpen(area, player)) return;
        LaserBoxRound selectionRound = area.round();
        LaserWeaponSelection life =
                area.round() == null ? null : area.round().selection(player.getUniqueId());
        if (!area.isGunSelectionStage()) {
            if (!area.active(player) || life == null || !life.openMenu(area.round().tick())) {
                syncGunSelection(player);
                return;
            }
        }
        LaserGunMenu.open(
                plugin,
                itemKey,
                area,
                player,
                choices.selected(player.getUniqueId()),
                () -> canSelectGun(player, generation, selectionRound, life),
                gun -> equipGun(player, gun),
                () -> closeGunMenu(player, generation, selectionRound, life));
    }

    boolean canSelectGun(
            Player player,
            long generation,
            LaserBoxRound selectionRound,
            LaserWeaponSelection life) {
        if (!area.slot().isCurrentParticipantConnection(generation, player)
                || !area.isGameplayParticipant(player)
                || area.slot().isIntroductionPhase()
                || area.round() != selectionRound
                || (area.round() != null && life != area.round().selection(player.getUniqueId())))
            return false;
        return area.isGunSelectionStage()
                || area.active(player) && life != null && life.canSelect(area.round().tick());
    }

    private void closeGunMenu(
            Player player,
            long generation,
            LaserBoxRound selectionRound,
            LaserWeaponSelection life) {
        if (!area.slot().isCurrentParticipantConnection(generation, player)
                || area.round() != selectionRound
                || life == null
                || life != area.round().selection(player.getUniqueId())) return;
        life.closeMenu(area.round().tick());
        if (area.isGameplayParticipant(player)) syncGunSelection(player);
    }

    void syncGunSelection(Player player) {
        LaserWeaponSelection life =
                area.round() == null ? null : area.round().selection(player.getUniqueId());
        if (life == null) return;
        life.expire(area.round().tick());
        if (!life.locked()) return;
        if (GUN_SELECTOR_TYPE.equals(type(player.getInventory().getItem(GUN_SELECTOR_SLOT))))
            player.getInventory().setItem(GUN_SELECTOR_SLOT, null);
        LaserGunMenu.closeOpen(area, player);
    }

    LaserGun gun(ItemStack stack) {
        return LaserGunItems.gun(stack, itemKey);
    }

    boolean holdsGun(Player player) {
        return gun(player.getInventory().getItemInMainHand()) != null;
    }

    boolean holdsMelee(Player player) {
        return LaserGunItems.holdsMelee(player, itemKey);
    }

    boolean holdsGunSelector(Player player) {
        return GUN_SELECTOR_TYPE.equals(type(player.getInventory().getItemInMainHand()));
    }

    boolean holdsSniper(Player player) {
        return gun(player.getInventory().getItemInMainHand()) == LaserGun.SNIPER;
    }

    boolean aiming(Player player) {
        return aimingUntil.getOrDefault(player.getUniqueId(), 0) > Bukkit.getCurrentTick();
    }

    void syncAiming(Player player) {
        if (!area.active(player)
                || !holdsSniper(player)
                || area.round().reloading(player.getUniqueId())
                || !aiming(player)) endAiming(player);
    }

    void beginAiming(Player player) {
        if (!area.active(player)
                || !holdsSniper(player)
                || area.round().reloading(player.getUniqueId())) {
            endAiming(player);
            return;
        }
        aimingUntil.put(player.getUniqueId(), Bukkit.getCurrentTick() + AIM_INPUT_GRACE_TICKS);
        if (zoom == null) zoom = new LaserZoom(plugin);
        zoom.setAiming(player, true);
    }

    void endAiming(Player player) {
        if (aimingUntil.remove(player.getUniqueId()) != null && zoom != null)
            zoom.setAiming(player, false);
    }

    private void equipGun(Player player, LaserGun gun) {
        if (gun == null) gun = LaserGun.RIFLE;
        player.clearActiveItem();
        endAiming(player);
        choices.select(player.getUniqueId(), gun);
        player.getInventory()
                .setItem(LaserGunItems.GUN_SLOT, LaserGunItems.gunItem(plugin, itemKey, gun, null));
        player.getInventory().setItemInOffHand(null);
        player.setCooldown(gun.material(), 0);
        syncAmmoItem(player, gun);
    }

    /** Mirrors this round's authoritative magazine in the shared ammo presentation. */
    void syncAmmoItem(Player player, LaserGun gun) {
        if (gun == null) return;
        int ammo =
                area.round() == null
                        ? gun.magazine()
                        : area.round().ammo(player.getUniqueId(), gun);
        LaserGunItems.syncAmmo(player, itemKey, ammo);
    }

    /** Gun-specific movement trade-offs keep the Transport sight lines meaningful. */
    void syncMovementSpeed(Player player) {
        UUID id = player.getUniqueId();
        if (!area.active(player)) {
            clearMovementSpeed(player);
            return;
        }
        LaserGun gun = gun(player.getInventory().getItemInMainHand());
        int amplifier =
                LaserGunMechanics.speedAmplifier(gun, LaserGunItems.freeHands(player, itemKey));
        boolean bulletSlow = bulletSlowUntil.getOrDefault(id, 0) > area.round().tick();
        if (!bulletSlow) bulletSlowUntil.remove(id);
        if (bulletSlow) amplifier = LaserGunMechanics.hitSpeedAmplifier(amplifier);
        PotionEffect current = player.getPotionEffect(PotionEffectType.SPEED);
        if (amplifier < 0) {
            if (current != null) player.removePotionEffect(PotionEffectType.SPEED);
        } else if (!movementSpeed.contains(id)
                || current == null
                || current.getAmplifier() != amplifier
                || current.getDuration() < 20) {
            // Remove the previous level so a weaker effect takes over immediately too.
            if (current != null && current.getAmplifier() != amplifier)
                player.removePotionEffect(PotionEffectType.SPEED);
            player.addPotionEffect(
                    new PotionEffect(PotionEffectType.SPEED, 40, amplifier, true, false, false));
        }
        int slowAmplifier = LaserGunMechanics.slownessAmplifier(gun, aiming(player));
        if (bulletSlow) slowAmplifier = LaserGunMechanics.hitSlownessAmplifier(slowAmplifier);
        if (slowAmplifier >= 0) {
            PotionEffect currentSlow = player.getPotionEffect(PotionEffectType.SLOWNESS);
            if (currentSlow == null
                    || currentSlow.getAmplifier() != slowAmplifier
                    || currentSlow.getDuration() < 20) {
                if (currentSlow != null && currentSlow.getAmplifier() != slowAmplifier)
                    player.removePotionEffect(PotionEffectType.SLOWNESS);
                player.addPotionEffect(
                        new PotionEffect(
                                PotionEffectType.SLOWNESS, 40, slowAmplifier, true, false, false));
            }
            movementSlow.add(id);
        } else if (movementSlow.remove(id)) player.removePotionEffect(PotionEffectType.SLOWNESS);
        movementSpeed.add(id);
    }

    void clearMovementSpeed(Player player) {
        UUID id = player.getUniqueId();
        if (movementSpeed.remove(id)) player.removePotionEffect(PotionEffectType.SPEED);
        if (movementSlow.remove(id)) player.removePotionEffect(PotionEffectType.SLOWNESS);
        bulletSlowUntil.remove(id);
    }

    String type(ItemStack item) {
        return LaserGunItems.type(item, itemKey);
    }
}
