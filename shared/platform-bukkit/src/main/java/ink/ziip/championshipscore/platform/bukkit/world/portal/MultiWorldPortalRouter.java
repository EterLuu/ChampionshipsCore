package ink.ziip.championshipscore.platform.bukkit.world.portal;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Only a published, running triad can be a portal endpoint. */
public final class MultiWorldPortalRouter implements Listener, AutoCloseable {
    private final Listener backend;
    final Function<World, ? extends PortalWorldSet> lookup;
    final PlatformScheduler scheduler;
    private final Map<UUID, PortalWorldSet> exits = new ConcurrentHashMap<>();
    private final PortalDepartureListener departures;

    public MultiWorldPortalRouter(
            Plugin plugin,
            boolean folia,
            Function<World, ? extends PortalWorldSet> lookup,
            PortalDepartureListener departures) {
        this.lookup = lookup;
        this.departures = departures;
        scheduler = new PlatformScheduler(plugin);
        var manager = plugin.getServer().getPluginManager();
        backend = folia ? new FoliaPortalBackend(this, plugin) : new PaperPortalBackend(this);
        manager.registerEvents(this, plugin);
        manager.registerEvents(backend, plugin);
    }

    @Override
    public void close() {
        HandlerList.unregisterAll(backend);
        HandlerList.unregisterAll(this);
        exits.clear();
    }

    public static World destination(PortalWorldSet triad, World source, PortalType kind) {
        if (triad == null || !triad.contains(source)) return null;
        return switch (kind) {
            case NETHER ->
                    source == triad.overworld()
                            ? triad.nether()
                            : source == triad.nether() ? triad.overworld() : null;
            case ENDER -> source == triad.end() ? triad.overworld() : triad.end();
            case END_GATEWAY -> source == triad.end() ? source : null;
            default -> null;
        };
    }

    void departure(Entity entity, PortalWorldSet triad, World target) {
        departures.departing(entity, entity.getLocation().clone(), target);
        if (entity instanceof Player
                && entity.getWorld() == triad.end()
                && target == triad.overworld()) {
            var id = entity.getUniqueId();
            exits.put(id, triad);
            scheduler.runGlobalLater(() -> exits.remove(id, triad), 200);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void create(PortalCreateEvent event) {
        if (lookup.apply(event.getWorld()) == null) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void respawn(PlayerRespawnEvent event) {
        if (event.getRespawnReason() != PlayerRespawnEvent.RespawnReason.END_PORTAL) return;
        var triad =
                exits.getOrDefault(
                        event.getPlayer().getUniqueId(),
                        lookup.apply(event.getPlayer().getWorld()));
        if (triad == null || lookup.apply(triad.overworld()) != triad) return;
        var world = event.getRespawnLocation().getWorld();
        if (!triad.contains(world) || !event.isBedSpawn() && !event.isAnchorSpawn())
            event.setRespawnLocation(triad.overworld().getSpawnLocation());
    }

    @EventHandler
    public void changed(PlayerChangedWorldEvent event) {
        var player = event.getPlayer();
        var triad = exits.remove(player.getUniqueId());
        if (triad != null
                && event.getFrom() == triad.end()
                && !triad.contains(player.getWorld())
                && lookup.apply(triad.overworld()) == triad) {
            var arrived = player.getWorld();
            scheduler.runEntity(
                    player,
                    () -> {
                        if (player.getWorld() == arrived
                                && lookup.apply(triad.overworld()) == triad)
                            player.teleportAsync(triad.overworld().getSpawnLocation());
                    });
        }
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        exits.remove(event.getPlayer().getUniqueId());
    }

    void platform(World end) {
        for (int x = 98; x <= 102; x++)
            for (int z = -2; z <= 2; z++) {
                int px = x, pz = z;
                Runnable build =
                        () -> {
                            if (lookup.apply(end) == null) return;
                            for (int y = 48; y <= 52; y++) {
                                var block = end.getBlockAt(px, y, pz);
                                var material = y == 48 ? Material.OBSIDIAN : Material.AIR;
                                if (block.getType() != material) block.setType(material, false);
                            }
                        };
                if (Bukkit.isOwnedByCurrentRegion(end, x >> 4, z >> 4)) build.run();
                else scheduler.runAt(new Location(end, x, 48, z), build);
            }
    }
}
