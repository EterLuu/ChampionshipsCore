package ink.ziip.championshipscore.api.game.dodgebolt.runtime;

import ink.ziip.championshipscore.api.game.dodgebolt.model.DodgeboltSide;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.DodgeboltMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.location.LocationConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.*;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;

final class DodgeboltArrows {
    private final DodgeboltArea area;

    DodgeboltArrows(DodgeboltArea area) {
        this.area = area;
    }

    private static final int PROJECTILE_MAX_TICKS = 240;

    boolean isTokenArrow(@Nullable ItemStack stack) {
        if (stack == null || stack.getType() != Material.ARROW || !stack.hasItemMeta())
            return false;
        return stack.getItemMeta()
                .getPersistentDataContainer()
                .has(area.tokenKey, PersistentDataType.STRING);
    }

    @Nullable
    DodgeboltSide tokenSide(@Nullable ItemStack stack) {
        if (!isTokenArrow(stack)) return null;
        String value =
                stack.getItemMeta()
                        .getPersistentDataContainer()
                        .get(area.tokenSideKey, PersistentDataType.STRING);
        if (value == null) return null;
        try {
            return DodgeboltSide.valueOf(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    boolean canShoot(@NotNull Player player) {
        DodgeboltSide side = area.sideOf(player);
        return area.canShootFromArea(player, side) && hasTokenArrow(player, side);
    }

    boolean canShoot(@NotNull Player player, @Nullable ItemStack consumedArrow) {
        DodgeboltSide side = area.sideOf(player);
        return area.canShootFromArea(player, side) && tokenSide(consumedArrow) == side;
    }

    void spawnArrowToken(DodgeboltSide side) {
        if (area.getGameStageEnum() != GameStageEnum.PROGRESS) return;
        String configured = arrowSpawn(side);
        if (configured == null || configured.isBlank()) return;
        Location location = LocationConfig.readLocation(configured);
        if (location.getWorld() == null) return;
        ItemStack stack = new ItemStack(Material.ARROW);
        ItemMeta meta = stack.getItemMeta();
        meta.getPersistentDataContainer()
                .set(area.tokenKey, PersistentDataType.STRING, UUID.randomUUID().toString());
        meta.getPersistentDataContainer()
                .set(area.tokenSideKey, PersistentDataType.STRING, side.name());
        meta.displayName(
                LegacyText.component(MessageConfig.codeText("dodgebolt-area.spawn-arrow-token-1")));
        stack.setItemMeta(meta);
        Item item = location.getWorld().dropItem(location, stack);
        item.setPickupDelay(0);
        item.setUnlimitedLifetime(true);
        item.setVelocity(new Vector());
        item.setPersistent(false);
        item.setGlowing(true);
        area.droppedTokens.put(item.getUniqueId(), side);
        ChampionshipTeam receiving =
                side == DodgeboltSide.RIGHT
                        ? area.getRightChampionshipTeam()
                        : area.getLeftChampionshipTeam();
        if (receiving != null) {
            for (Player receiver : receiving.getOnlinePlayers()) {
                receiver.playSound(
                        receiver.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.55F, 1.35F);
            }
        }
    }

    void preserveHeldTokens(Player player, @Nullable DodgeboltSide side) {
        int count = countTokenArrows(player);
        area.stowedTokens.remove(player.getUniqueId());
        if (side == null) return;
        for (int i = 0; i < count; i++) spawnArrowToken(side);
    }

    void giveBowsToAlivePlayers() {
        for (UUID uuid : area.roster.alive()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) continue;
            ItemStack bow = new ItemStack(Material.BOW);
            ItemMeta meta = bow.getItemMeta();
            meta.setUnbreakable(true);
            meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
            meta.displayName(
                    LegacyText.component(
                            MessageConfig.codeText("dodgebolt-area.give-bows-to-alive-players-1")));
            bow.setItemMeta(meta);
            player.getInventory().setItem(0, bow);
            player.getInventory().setHeldItemSlot(0);
        }
    }

    private boolean hasTokenArrow(@NotNull Player player, @Nullable DodgeboltSide side) {
        if (side == null) return false;
        for (ItemStack stack : player.getInventory().getContents()) {
            if (tokenSide(stack) == side) return true;
        }
        return false;
    }

    void updateArrowAccess(@NotNull Player player, @NotNull Location location) {
        DodgeboltSide side = area.sideOf(player);
        if (side == null
                || area.getGameStageEnum() != GameStageEnum.PROGRESS
                || area.paused
                || !area.isGameplayParticipant(player)
                || !area.isAlive(player)) return;
        if (DodgeboltArea.contains(area.shootArea(side), location)) {
            restoreStowedTokens(player);
        } else {
            stashTokenArrows(player);
        }
    }

    private void stashTokenArrows(@NotNull Player player) {
        List<ItemStack> stored = null;
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!isTokenArrow(stack)) continue;
            if (stored == null) {
                stored =
                        area.stowedTokens.computeIfAbsent(
                                player.getUniqueId(), ignored -> new ArrayList<>());
            }
            stored.add(stack.clone());
            player.getInventory().setItem(slot, null);
        }
        if (stored != null && !stored.isEmpty()) {
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("ux-p3.dodgebolt-arrow-stashed"));
        }
    }

    private void restoreStowedTokens(@NotNull Player player) {
        List<ItemStack> stored = area.stowedTokens.remove(player.getUniqueId());
        if (stored == null || stored.isEmpty()) return;
        List<ItemStack> remaining = new ArrayList<>();
        for (ItemStack stack : stored) {
            remaining.addAll(player.getInventory().addItem(stack.clone()).values());
        }
        if (!remaining.isEmpty()) area.stowedTokens.put(player.getUniqueId(), remaining);
        CoreMessages.sendActionBar(
                player, MessageConfig.codeText("ux-p3.dodgebolt-arrow-restored"));
    }

    String cantShootReason(@NotNull Player player) {
        if (area.paused) return MessageConfig.codeText("ux-p3.dodgebolt-cant-shoot-paused");
        List<ItemStack> stowed = area.stowedTokens.get(player.getUniqueId());
        if (stowed != null && !stowed.isEmpty())
            return MessageConfig.codeText("ux-p3.dodgebolt-cant-shoot-stowed");
        DodgeboltSide side = area.sideOf(player);
        if (side != null && !DodgeboltArea.contains(area.shootArea(side), player.getLocation()))
            return MessageConfig.codeText("ux-p3.dodgebolt-cant-shoot-stowed");
        if (!hasTokenArrow(player, side))
            return MessageConfig.codeText("ux-p3.dodgebolt-cant-shoot-no-arrow");
        return DodgeboltMessages.DODGEBOLT_CANT_SHOOT;
    }

    private int countTokenArrows(@NotNull Player player) {
        int count = 0;
        for (ItemStack stack : player.getInventory().getContents()) {
            if (isTokenArrow(stack)) count += stack.getAmount();
        }
        for (ItemStack stack : area.stowedTokens.getOrDefault(player.getUniqueId(), List.of())) {
            count += stack.getAmount();
        }
        return count;
    }

    void startFlightMonitor() {
        area.monitorArrows(
                1L,
                () -> {
                    if (area.paused || area.getGameStageEnum() != GameStageEnum.PROGRESS) return;
                    for (DodgeboltArea.Flight flight : new ArrayList<>(area.flights.values())) {
                        flight.ticks++;
                        Arrow arrow = flight.arrow;
                        if (!arrow.isValid()
                                || arrow.isDead()
                                || flight.ticks > PROJECTILE_MAX_TICKS
                                || area.notInArea(arrow.getLocation())) {
                            area.resolveProjectile(arrow, null);
                        }
                    }
                });
    }

    private String arrowSpawn(DodgeboltSide side) {
        return side == DodgeboltSide.RIGHT
                ? area.getGameConfig().getRightArrowSpawnPoint()
                : area.getGameConfig().getLeftArrowSpawnPoint();
    }
}
