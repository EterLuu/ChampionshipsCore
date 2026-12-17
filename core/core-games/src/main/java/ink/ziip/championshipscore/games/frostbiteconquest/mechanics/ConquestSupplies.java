package ink.ziip.championshipscore.games.frostbiteconquest.mechanics;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.GamePickup;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestSupply;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;
import java.util.function.ToIntFunction;

public final class ConquestSupplies {
    private static final int NORMAL_COOLDOWN = 15 * 20;
    private static final int FAST_COOLDOWN = 9 * 20;

    private static final int ICE_ARROWS = 3;
    private final NamespacedKey supplyKey;
    private final List<Location> anchors;
    private final int[] readyAt;
    private final Map<Integer, GamePickup> visuals = new HashMap<>();

    private final int fast;

    public ConquestSupplies(RuntimePlugin plugin, List<Location> anchors, int fast) {
        this.fast = fast;
        this.anchors = anchors;
        supplyKey = new NamespacedKey(plugin, "conquest_supply_charges");
        readyAt = new int[anchors.size()];
    }

    private ItemStack item(ConquestSupply kind) {
        var stack = new ItemStack(kind.material);
        stack.editMeta(
                meta -> {
                    meta.displayName(
                            GamePickup.heldName(
                                            LegacyText.component(kind.title()),
                                            LegacyText.component(kind.hint()))
                                    .decoration(TextDecoration.ITALIC, false));
                    if (kind == ConquestSupply.ICE_BOW || kind == ConquestSupply.HOT_SHOT) {
                        ((Damageable) meta)
                                .setMaxDamage(kind == ConquestSupply.ICE_BOW ? ICE_ARROWS : 1);
                    } else meta.setUnbreakable(true);
                    meta.lore(
                            List.of(
                                    LegacyText.component(kind.hint())
                                            .decoration(TextDecoration.ITALIC, false)));
                    meta.getPersistentDataContainer().set(supplyKey, PersistentDataType.INTEGER, 1);
                });
        return stack;
    }

    static int nextRefresh(int tick, int fast) {
        if (tick >= fast) return tick + FAST_COOLDOWN;
        int remaining = tick + NORMAL_COOLDOWN - fast;
        if (remaining <= 0) return tick + NORMAL_COOLDOWN;
        return fast + Math.ceilDiv(remaining * FAST_COOLDOWN, NORMAL_COOLDOWN);
    }

    public void refresh(int tick) {
        for (int site = 0; site < anchors.size(); site++) {
            if (tick < readyAt[site] || visuals.containsKey(site)) continue;
            visuals.put(
                    site,
                    new GamePickup(
                            anchors.get(site).clone().add(0, 1, 0),
                            new ItemStack(Material.GOLD_BLOCK),
                            GamePickup.Motion.FLOAT_AND_SPIN,
                            true));
        }
    }

    public void collect(int tick, List<Player> players, ToIntFunction<Player> team) {
        var entries = visuals.entrySet().iterator();
        while (entries.hasNext()) {
            var e = entries.next();
            int site = e.getKey();
            e.getValue().tick(tick);
            Location pad = anchors.get(site);
            Player closest = null;
            double best = Double.POSITIVE_INFINITY;
            for (var p : players) {
                double distance = p.getLocation().distanceSquared(pad);
                if (distance > 1.25 * 1.25) continue;
                if (p.getInventory().getItem(0) != null) {
                    if (tick % 40 == 0)
                        CoreMessages.sendActionBar(
                                p,
                                LegacyText.component(
                                        MessageConfig.codeText(
                                                "games.FrostbiteConquest.supply-full")));
                    continue;
                }
                if (distance < best) {
                    closest = p;
                    best = distance;
                } else if (distance == best
                        && closest != null
                        && team.applyAsInt(closest) != team.applyAsInt(p)) closest = null;
            }
            if (closest == null) continue;
            readyAt[site] = nextRefresh(tick, fast);
            giveRandom(closest, null);
            e.getValue().remove();
            entries.remove();
        }
    }

    public void giveRandom(Player player, ConquestSupply exclude) {
        var pool = Arrays.stream(ConquestSupply.values()).filter(kind -> kind != exclude).toList();
        var kind = pool.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(pool.size()));
        player.getInventory().setHeldItemSlot(0);
        player.getInventory().setItem(0, item(kind));
        if (kind == ConquestSupply.ICE_BOW || kind == ConquestSupply.HOT_SHOT)
            player.getInventory()
                    .setItem(
                            2,
                            new ItemStack(
                                    Material.ARROW,
                                    kind == ConquestSupply.ICE_BOW ? ICE_ARROWS : 1));
        CoreMessages.pushToast(
                player,
                "pickup",
                LegacyText.component(
                        MessageConfig.codeText(
                                "games.FrostbiteConquest.supply-picked",
                                kind.title(),
                                kind.hint())));
        if (player.getLocation() != null) {
            SoundCueProfile.step().play(player);
        }
    }

    public ConquestSupply held(Player p) {
        if (p.getInventory().getHeldItemSlot() != 0) return null;
        return kind(p.getInventory().getItemInMainHand());
    }

    public ConquestSupply kind(ItemStack stack) {
        if (stack == null
                || !stack.getPersistentDataContainer().has(supplyKey, PersistentDataType.INTEGER))
            return null;
        for (var kind : ConquestSupply.values()) if (stack.getType() == kind.material) return kind;
        return null;
    }

    public void consume(Player p) {
        p.getInventory().setItem(0, null);
    }

    /** Vanilla draws an arrow from inventory so the offhand can keep the floor plan. */
    public void prepareHotShot(ItemStack crossbow) {
        if (!(crossbow.getItemMeta() instanceof CrossbowMeta meta) || !meta.hasChargedProjectiles())
            return;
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
        visuals.values().forEach(GamePickup::remove);
        visuals.clear();
    }
}
