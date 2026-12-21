package ink.ziip.championshipscore.games.frostbiteconquest.mechanics;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.GamePickup;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestSupply;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;

import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.ToIntFunction;

public final class ConquestSupplies {
    public static final int NORMAL_COOLDOWN = 18 * 20;
    public static final int FAST_COOLDOWN = 10 * 20;
    public static final int TACTICAL_NORMAL_COOLDOWN = 30 * 20;
    public static final int TACTICAL_FAST_COOLDOWN = 16 * 20;
    public static final int TACTICAL_TELEGRAPH_TICKS = 5 * 20;

    public static final int SNIPER_ARROWS = 3;
    public static final int AMMO_SLOT = 2;

    private static final List<ConquestSupply> REGULAR_POOL =
            Arrays.stream(ConquestSupply.values())
                    .filter(s -> s.collectible && !s.tactical)
                    .toList();
    private static final List<ConquestSupply> TACTICAL_POOL =
            Arrays.stream(ConquestSupply.values())
                    .filter(s -> s.collectible && s.tactical)
                    .toList();

    private final NamespacedKey supplyKey;
    private final NamespacedKey shotsKey;
    private final List<Location> regularAnchors;
    private final List<Location> tacticalAnchors;
    private final int[] regularReadyAt;
    private final int[] tacticalReadyAt;
    private final boolean[] tacticalTelegraphed;
    private final Map<Integer, GamePickup> regularVisuals = new HashMap<>();
    private final Map<Integer, GamePickup> tacticalVisuals = new HashMap<>();
    private final int fast;

    public ConquestSupplies(RuntimePlugin plugin, List<Location> regularAnchors, int fast) {
        this(plugin, regularAnchors, List.of(), fast);
    }

    public ConquestSupplies(
            RuntimePlugin plugin,
            List<Location> regularAnchors,
            List<Location> tacticalAnchors,
            int fast) {
        this.fast = fast;
        this.regularAnchors = List.copyOf(regularAnchors);
        this.tacticalAnchors = List.copyOf(tacticalAnchors);
        this.supplyKey = new NamespacedKey(plugin, "conquest_supply_kind");
        this.shotsKey = new NamespacedKey(plugin, "conquest_supply_shots");
        this.regularReadyAt = new int[this.regularAnchors.size()];
        this.tacticalReadyAt = new int[this.tacticalAnchors.size()];
        this.tacticalTelegraphed = new boolean[this.tacticalAnchors.size()];
        Arrays.fill(this.tacticalReadyAt, TACTICAL_TELEGRAPH_TICKS + 40);
    }

    public ItemStack item(ConquestSupply kind) {
        var stack = new ItemStack(kind.material);
        stack.editMeta(
                meta -> {
                    meta.displayName(
                            GamePickup.heldName(
                                            LegacyText.component(kind.title()),
                                            LegacyText.component(kind.hint()))
                                    .decoration(TextDecoration.ITALIC, false));
                    if (kind == ConquestSupply.SNIPER || kind == ConquestSupply.HOT_SHOT) {
                        int charges = kind == ConquestSupply.SNIPER ? SNIPER_ARROWS : 1;
                        ((Damageable) meta).setMaxDamage(charges);
                        meta.getPersistentDataContainer()
                                .set(shotsKey, PersistentDataType.INTEGER, charges);
                    } else {
                        meta.setUnbreakable(true);
                    }
                    meta.lore(
                            List.of(
                                    LegacyText.component(kind.hint())
                                            .decoration(TextDecoration.ITALIC, false)));
                    meta.getPersistentDataContainer()
                            .set(supplyKey, PersistentDataType.STRING, kind.name());
                });
        if (kind == ConquestSupply.HOT_SHOT) {
            chargeHotShot(stack);
        }
        return stack;
    }

    static int nextRefresh(int tick, int fast) {
        return nextRefresh(tick, fast, NORMAL_COOLDOWN, FAST_COOLDOWN);
    }

    static int nextRefresh(int tick, int fast, int normalCooldown, int fastCooldown) {
        if (tick >= fast) return tick + fastCooldown;
        int remaining = tick + normalCooldown - fast;
        if (remaining <= 0) return tick + normalCooldown;
        return fast + Math.ceilDiv(remaining * fastCooldown, normalCooldown);
    }

    public void refresh(int tick, List<Player> activePlayers) {
        for (int site = 0; site < regularAnchors.size(); site++) {
            if (tick < regularReadyAt[site] || regularVisuals.containsKey(site)) continue;
            regularVisuals.put(
                    site,
                    new GamePickup(
                            regularAnchors.get(site).clone().add(0, 1.0, 0),
                            new ItemStack(Material.GOLD_BLOCK),
                            GamePickup.Motion.FLOAT_AND_SPIN,
                            true));
        }

        for (int site = 0; site < tacticalAnchors.size(); site++) {
            if (tacticalVisuals.containsKey(site)) continue;
            Location anchor = tacticalAnchors.get(site);
            int ready = tacticalReadyAt[site];
            if (tick < ready) {
                if (ready - tick <= TACTICAL_TELEGRAPH_TICKS && tick % 10 == 0) {
                    new NearbyParticles(anchor)
                            .emit(Particle.END_ROD, 1.1, 6, 0.35, 0.8, 0.35, 0.02);
                    if (!tacticalTelegraphed[site]) {
                        tacticalTelegraphed[site] = true;
                        notifyNearbyTelegraph(anchor, activePlayers);
                    }
                }
                continue;
            }
            tacticalTelegraphed[site] = false;
            tacticalVisuals.put(
                    site,
                    new GamePickup(
                            anchor.clone().add(0, 1.1, 0),
                            new ItemStack(Material.BEACON),
                            GamePickup.Motion.FLOAT_AND_SPIN,
                            true));
            if (anchor.getWorld() != null) {
                anchor.getWorld().playSound(anchor, Sound.BLOCK_BEACON_POWER_SELECT, 0.75f, 1.35f);
            }
        }
    }

    private void notifyNearbyTelegraph(Location anchor, List<Player> players) {
        var msg =
                LegacyText.component(
                        MessageConfig.codeText("games.FrostbiteConquest.tactical-telegraph"));
        for (Player p : players) {
            if (p.getWorld().equals(anchor.getWorld())
                    && p.getLocation().distanceSquared(anchor) <= 14.0 * 14.0) {
                CoreMessages.sendActionBar(p, msg);
                p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.65f, 1.3f);
            }
        }
    }

    public void collect(int tick, List<Player> players, ToIntFunction<Player> team) {
        collectFromMap(
                tick,
                players,
                team,
                regularAnchors,
                regularVisuals,
                regularReadyAt,
                REGULAR_POOL,
                NORMAL_COOLDOWN,
                FAST_COOLDOWN);
        collectFromMap(
                tick,
                players,
                team,
                tacticalAnchors,
                tacticalVisuals,
                tacticalReadyAt,
                TACTICAL_POOL,
                TACTICAL_NORMAL_COOLDOWN,
                TACTICAL_FAST_COOLDOWN);
    }

    private void collectFromMap(
            int tick,
            List<Player> players,
            ToIntFunction<Player> team,
            List<Location> anchors,
            Map<Integer, GamePickup> visuals,
            int[] readyAt,
            List<ConquestSupply> pool,
            int normalCd,
            int fastCd) {
        var entries = visuals.entrySet().iterator();
        while (entries.hasNext()) {
            var e = entries.next();
            int site = e.getKey();
            e.getValue().tick(tick);
            Location pad = anchors.get(site);
            Player closest = null;
            double best = Double.POSITIVE_INFINITY;
            for (var p : players) {
                if (!p.getWorld().equals(pad.getWorld())) continue;
                double distance = p.getLocation().distanceSquared(pad);
                if (distance > 1.45 * 1.45) continue;
                if (!canAcceptFromPool(p, pool)) {
                    if (tick % 40 == 0) {
                        int heldSlot = p.getInventory().getHeldItemSlot();
                        String key =
                                heldSlot == 1
                                        ? "games.FrostbiteConquest.supply-support-full"
                                        : "games.FrostbiteConquest.supply-offense-full";
                        CoreMessages.sendActionBar(
                                p, LegacyText.component(MessageConfig.codeText(key)));
                    }
                    continue;
                }
                if (distance < best) {
                    closest = p;
                    best = distance;
                } else if (distance == best
                        && closest != null
                        && team.applyAsInt(closest) != team.applyAsInt(p)) {
                    closest = null;
                }
            }
            if (closest == null) continue;
            if (!grantFromPool(closest, pool)) continue;
            readyAt[site] = nextRefresh(tick, fast, normalCd, fastCd);
            e.getValue().remove();
            entries.remove();
        }
    }

    static List<ConquestSupply> eligiblePoolForSlots(
            List<ConquestSupply> pool,
            ConquestSupply slot0Item,
            ConquestSupply slot1Item,
            int heldSlot,
            boolean sneaking) {
        boolean slot0Empty = slot0Item == null;
        boolean slot1Empty = slot1Item == null;
        if (slot0Empty && slot1Empty) return pool;
        if (slot0Empty) {
            var s0 = pool.stream().filter(s -> s.slot == 0).toList();
            if (!s0.isEmpty()) return s0;
        }
        if (slot1Empty) {
            var s1 = pool.stream().filter(s -> s.slot == 1).toList();
            if (!s1.isEmpty()) return s1;
        }
        if (!sneaking) return List.of();
        int targetSlot = heldSlot == 1 ? 1 : 0;
        ConquestSupply current = targetSlot == 1 ? slot1Item : slot0Item;
        return pool.stream().filter(s -> s.slot == targetSlot && s != current).toList();
    }

    private boolean canAcceptFromPool(Player p, List<ConquestSupply> pool) {
        return !eligiblePoolForSlots(
                        pool,
                        kind(p.getInventory().getItem(0)),
                        kind(p.getInventory().getItem(1)),
                        p.getInventory().getHeldItemSlot(),
                        p.isSneaking())
                .isEmpty();
    }

    private boolean grantFromPool(Player player, List<ConquestSupply> pool) {
        ConquestSupply s0 = kind(player.getInventory().getItem(0));
        ConquestSupply s1 = kind(player.getInventory().getItem(1));
        List<ConquestSupply> candidates =
                eligiblePoolForSlots(
                        pool, s0, s1, player.getInventory().getHeldItemSlot(), player.isSneaking());
        if (candidates.isEmpty()) return false;
        ConquestSupply chosen =
                candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        boolean replacing = (chosen.slot == 0 ? s0 : s1) != null;
        give(player, chosen, replacing);
        return true;
    }

    public void give(Player player, ConquestSupply kind, boolean replaced) {
        player.getInventory().setItem(kind.slot, item(kind));
        player.getInventory().setHeldItemSlot(kind.slot);
        syncAmmo(player);
        if (replaced) {
            CoreMessages.sendActionBar(
                    player,
                    LegacyText.component(
                            MessageConfig.codeText(
                                    "games.FrostbiteConquest.supply-replaced", kind.title())));
        } else {
            CoreMessages.pushToast(
                    player,
                    "pickup",
                    LegacyText.component(
                            MessageConfig.codeText(
                                    "games.FrostbiteConquest.supply-picked",
                                    kind.title(),
                                    kind.hint())));
        }
        if (player.getLocation() != null) {
            SoundCueProfile.step().play(player);
        }
    }

    /** Decrements explicit PDC shot counter for SNIPER and clears Slot 0 once exhausted. */
    public void consumeSniperShot(Player player) {
        ItemStack bow = player.getInventory().getItem(0);
        if (kind(bow) != ConquestSupply.SNIPER || !bow.hasItemMeta()) return;
        int remaining =
                bow.getItemMeta()
                        .getPersistentDataContainer()
                        .getOrDefault(shotsKey, PersistentDataType.INTEGER, SNIPER_ARROWS);
        int next = remaining - 1;
        if (next <= 0) {
            consumeSlot(player, 0);
            return;
        }
        bow.editMeta(
                meta -> {
                    meta.getPersistentDataContainer()
                            .set(shotsKey, PersistentDataType.INTEGER, next);
                    if (meta instanceof Damageable dmg) {
                        dmg.setDamage(Math.max(0, SNIPER_ARROWS - next));
                    }
                });
        syncAmmo(player);
    }

    public void syncAmmo(Player player) {
        ItemStack bow = player.getInventory().getItem(0);
        boolean hasSniper = kind(bow) == ConquestSupply.SNIPER;
        if (hasSniper) {
            int shots =
                    bow.hasItemMeta()
                            ? bow.getItemMeta()
                                    .getPersistentDataContainer()
                                    .getOrDefault(
                                            shotsKey, PersistentDataType.INTEGER, SNIPER_ARROWS)
                            : SNIPER_ARROWS;
            ItemStack current = player.getInventory().getItem(AMMO_SLOT);
            if (current == null
                    || current.getType() != Material.ARROW
                    || current.getAmount() != shots) {
                player.getInventory()
                        .setItem(AMMO_SLOT, new ItemStack(Material.ARROW, Math.max(1, shots)));
            }
        } else {
            ItemStack current = player.getInventory().getItem(AMMO_SLOT);
            if (current != null && current.getType() == Material.ARROW) {
                player.getInventory().setItem(AMMO_SLOT, null);
            }
        }
    }

    public ConquestSupply held(Player p) {
        int slot = p.getInventory().getHeldItemSlot();
        if (slot != 0 && slot != 1) return null;
        return kind(p.getInventory().getItemInMainHand());
    }

    public ConquestSupply inSlot(Player p, int slot) {
        return kind(p.getInventory().getItem(slot));
    }

    public ConquestSupply kind(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) return null;
        String stored =
                stack.getItemMeta()
                        .getPersistentDataContainer()
                        .get(supplyKey, PersistentDataType.STRING);
        if (stored == null) return null;
        try {
            return ConquestSupply.valueOf(stored);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public void consumeSlot(Player p, int slot) {
        p.getInventory().setItem(slot, null);
        syncAmmo(p);
    }

    public void consumeHeld(Player p) {
        int slot = p.getInventory().getHeldItemSlot();
        if (slot == 0 || slot == 1) {
            consumeSlot(p, slot);
        }
    }

    public void prepareHotShot(ItemStack crossbow) {
        if (crossbow == null || !(crossbow.getItemMeta() instanceof CrossbowMeta meta)) return;
        if (!meta.hasChargedProjectiles()) {
            chargeHotShot(crossbow);
        }
    }

    private static void chargeHotShot(ItemStack crossbow) {
        if (!(crossbow.getItemMeta() instanceof CrossbowMeta meta)) return;
        ItemStack rocket = new ItemStack(Material.FIREWORK_ROCKET);
        rocket.editMeta(
                FireworkMeta.class,
                firework ->
                        firework.addEffect(
                                FireworkEffect.builder()
                                        .withColor(Color.ORANGE, Color.YELLOW)
                                        .trail(true)
                                        .build()));
        meta.setChargedProjectiles(List.of(rocket));
        crossbow.setItemMeta(meta);
    }

    public void clear() {
        regularVisuals.values().forEach(GamePickup::remove);
        regularVisuals.clear();
        tacticalVisuals.values().forEach(GamePickup::remove);
        tacticalVisuals.clear();
    }
}
