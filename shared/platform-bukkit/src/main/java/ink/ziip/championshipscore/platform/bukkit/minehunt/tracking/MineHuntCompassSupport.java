package ink.ziip.championshipscore.platform.bukkit.minehunt.tracking;

import ink.ziip.championshipscore.minehunt.rules.tracking.CompassVectorQuantizer;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.shared.presentation.ThemePalette;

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
    private final RichMessageFormat format;

    public MineHuntCompassSupport(
            Plugin plugin, RunnerPositionTracker tracker, MineHuntManifestPayload rules) {
        marker = new NamespacedKey(plugin, "minehunt_compass");
        this.tracker = tracker;
        this.rules = rules;
        var palette = ThemePalette.from(rules.messages());
        format =
                palette.equals(ThemePalette.DEFAULT)
                        ? RichMessageFormat.active()
                        : new RichMessageFormat(palette);
    }

    public RichMessageFormat format() {
        return format;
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
        return text(key, fallback, Map.of());
    }

    private Component text(String key, String fallback, Map<String, ?> fields) {
        return ComponentTemplates.render(
                format.parse(rules.messages().getOrDefault("minehunt." + key, fallback)),
                ComponentTemplates.arguments(fields));
    }

    static UUID select(List<UUID> runners, UUID previous, boolean cycle) {
        if (runners.isEmpty()) return null;
        int index = previous == null ? -1 : runners.indexOf(previous);
        return runners.get(index < 0 ? 0 : (index + (cycle ? 1 : 0)) % runners.size());
    }

    RunnerPositionTracker.Target resolve(UUID id, Set<UUID> runners, String world, boolean cycle) {
        var sorted = runners.stream().sorted().toList();
        var target = select(sorted, selected.get(id), cycle);
        if (target == null) return null;
        var result = tracker.resolve(target, world);
        if (!cycle && (result == null || result.position() == null)) {
            for (var runner : sorted) {
                if (runner.equals(target)) continue;
                var alternative = tracker.resolve(runner, world);
                if (alternative == null || alternative.position() == null) continue;
                target = runner;
                result = alternative;
                break;
            }
        }
        selected.put(id, target);
        return result;
    }

    public void update(Player hunter, Set<UUID> runners, boolean cycle) {
        if (bound(hunter.getItemOnCursor())) return;
        int slot = ensure(hunter);
        var item = hunter.getInventory().getItem(slot);
        if (item == null || !(item.getItemMeta() instanceof CompassMeta meta)) return;
        var here = hunter.getLocation();
        var result = resolve(hunter.getUniqueId(), runners, here.getWorld().getName(), cycle);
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
                        text(
                                "compass",
                                "<gold>%runner%</gold> %source% %tier% %vertical%",
                                Map.of(
                                        "runner",
                                        at.name(),
                                        "tier",
                                        text("tier." + tier, tier.replace('_', ' ')),
                                        "vertical",
                                        text("vertical." + vertical, vertical),
                                        "source",
                                        text(source, source))));
            }
        }
        meta.setLodestoneTracked(false);
        item.setItemMeta(meta);
        hunter.getInventory().setItem(slot, item);
    }

    private boolean belongsTo(ItemStack item, String owner) {
        return bound(item)
                && owner.equals(
                        item.getItemMeta()
                                .getPersistentDataContainer()
                                .get(marker, PersistentDataType.STRING));
    }

    public void remove(Player player) {
        var owner = session + ":" + player.getUniqueId();
        var inv = player.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (belongsTo(inv.getItem(i), owner)) inv.setItem(i, null);
        }
        if (belongsTo(player.getItemOnCursor(), owner)) player.setItemOnCursor(null);
    }
}
