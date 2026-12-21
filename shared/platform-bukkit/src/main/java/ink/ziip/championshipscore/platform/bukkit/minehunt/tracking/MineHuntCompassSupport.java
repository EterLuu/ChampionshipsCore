package ink.ziip.championshipscore.platform.bukkit.minehunt.tracking;

import ink.ziip.championshipscore.minehunt.rules.tracking.CompassVectorQuantizer;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Bound to a player and match. All inventory and lodestone writes run on the hunter's thread. */
public final class MineHuntCompassSupport {
    private final NamespacedKey marker;
    private final String session = UUID.randomUUID().toString();
    private final Map<UUID, UUID> selected = new ConcurrentHashMap<>();
    private final RunnerPositionTracker tracker;
    private final MineHuntManifestPayload rules;

    public MineHuntCompassSupport(
            Plugin plugin, RunnerPositionTracker tracker, MineHuntManifestPayload rules) {
        marker = new NamespacedKey(plugin, "minehunt_compass");
        this.tracker = tracker;
        this.rules = rules;
    }

    public boolean bound(ItemStack item) {
        return item != null
                && item.getType() == Material.COMPASS
                && item.hasItemMeta()
                && item.getItemMeta()
                        .getPersistentDataContainer()
                        .has(marker, PersistentDataType.STRING);
    }

    private int ensure(Player hunter) {
        var inv = hunter.getInventory();
        var owner = session + ":" + hunter.getUniqueId();
        int found = -1;
        for (int i = 0; i < inv.getSize(); i++) {
            var item = inv.getItem(i);
            if (!bound(item)) continue;
            if (found < 0
                    && owner.equals(
                            item.getItemMeta()
                                    .getPersistentDataContainer()
                                    .get(marker, PersistentDataType.STRING))) found = i;
            else inv.setItem(i, null);
        }
        if (found >= 0) return found;
        int slot = inv.firstEmpty();
        if (slot < 0) {
            slot = 8;
            var previous = inv.getItem(slot);
            if (previous != null)
                hunter.getWorld().dropItemNaturally(hunter.getLocation(), previous.clone());
        }
        ItemStack item = new ItemStack(Material.COMPASS);
        var meta = item.getItemMeta();
        meta.displayName(text("compass-name", "<gold>Tracking compass</gold>"));
        meta.getPersistentDataContainer().set(marker, PersistentDataType.STRING, owner);
        item.setItemMeta(meta);
        inv.setItem(slot, item);
        return slot;
    }

    private Component text(String key, String fallback) {
        return ComponentTemplates.render(
                rules.messages().getOrDefault("minehunt." + key, fallback), Map.of());
    }

    static UUID select(List<UUID> runners, UUID previous, boolean cycle) {
        if (runners.isEmpty()) return null;
        int index = previous == null ? -1 : runners.indexOf(previous);
        return runners.get(index < 0 ? 0 : (index + (cycle ? 1 : 0)) % runners.size());
    }

    public void update(Player hunter, Set<UUID> runners, boolean cycle) {
        if (bound(hunter.getItemOnCursor())) return;
        int slot = ensure(hunter);
        var item = hunter.getInventory().getItem(slot);
        if (item == null || !(item.getItemMeta() instanceof CompassMeta meta)) return;
        UUID id = hunter.getUniqueId();
        var target = select(runners.stream().sorted().toList(), selected.get(id), cycle);
        if (target != null) selected.put(id, target);
        var here = hunter.getLocation();
        var result = target == null ? null : tracker.resolve(target, here.getWorld().getName());
        boolean held = cycle || hunter.getInventory().getHeldItemSlot() == slot || slot == 40;
        if (result == null || result.position() == null) {
            meta.setLodestone(null);
            if (held)
                hunter.sendActionBar(text("unavailable", "<gray>Tracking unavailable</gray>"));
        } else {
            var at = result.position();
            var hint =
                    CompassVectorQuantizer.quantize(
                            at.x() - here.getX(),
                            at.y() - here.getY(),
                            at.z() - here.getZ(),
                            rules.settings().verticalThreshold());
            meta.setLodestone(here.clone().add(hint.offsetX(), 0, hint.offsetZ()));
            if (held) {
                var tier = hint.tier().name().toLowerCase(Locale.ROOT);
                var vertical = hint.vertical().name().toLowerCase(Locale.ROOT);
                var source = result.source().name().toLowerCase(Locale.ROOT);
                hunter.sendActionBar(
                        ComponentTemplates.render(
                                rules.messages()
                                        .getOrDefault(
                                                "minehunt.compass",
                                                "<gold>%runner%</gold> %source% %tier% %vertical%"),
                                ComponentTemplates.arguments(
                                        Map.of(
                                                "runner",
                                                at.name(),
                                                "tier",
                                                text("tier." + tier, tier.replace('_', ' ')),
                                                "vertical",
                                                text("vertical." + vertical, vertical),
                                                "source",
                                                text(source, source)))));
            }
        }
        meta.setLodestoneTracked(false);
        item.setItemMeta(meta);
        hunter.getInventory().setItem(slot, item);
    }

    public void remove(Player player) {
        var inv = player.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            var item = inv.getItem(i);
            if (bound(item)
                    && (session + ":" + player.getUniqueId())
                            .equals(
                                    item.getItemMeta()
                                            .getPersistentDataContainer()
                                            .get(marker, PersistentDataType.STRING)))
                inv.setItem(i, null);
        }
    }
}
