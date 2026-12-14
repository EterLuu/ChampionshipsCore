package ink.ziip.championshipscore.core.listener;

import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.world.WorldManager;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.jetbrains.annotations.NotNull;

/** Blocks vanilla portal travel outside Bingo's dedicated linked dimensions. */
public final class PortalGuardListener extends BaseListener {
    public PortalGuardListener(@NotNull RuntimePlugin plugin) {
        super(plugin);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerPortal(@NotNull PlayerPortalEvent event) {
        if (!WorldManager.isBingoWorld(event.getFrom().getWorld())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityPortal(@NotNull EntityPortalEvent event) {
        if (!WorldManager.isBingoWorld(event.getFrom().getWorld())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPortalCreate(@NotNull PortalCreateEvent event) {
        if (!WorldManager.isBingoWorld(event.getWorld())) event.setCancelled(true);
    }
}
