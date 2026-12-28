package ink.ziip.championshipscore.games.laserbox.presentation;

import ink.ziip.championshipscore.core.RuntimePlugin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;

/** Outlines each contestant's living teammates for that contestant only; opponents see nothing. */
public final class LaserBoxOutlines {
    private final RuntimePlugin plugin;
    private final Map<UUID, Set<UUID>> shown = new HashMap<>();

    public LaserBoxOutlines(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    /** Also repeats active outlines, which a client drops whenever it re-tracks the teammate. */
    public void sync(Collection<Player> players, BiPredicate<Player, Player> outlined) {
        var glowing = plugin.getGlowingEntities();
        for (Player viewer : players) {
            var targets = shown.computeIfAbsent(viewer.getUniqueId(), ignored -> new HashSet<>());
            for (Player target : players) {
                if (target == viewer) continue;
                if (outlined.test(viewer, target)) {
                    if (targets.add(target.getUniqueId())) glowing.setGlowing(target, viewer);
                    else glowing.refreshGlowing(target, viewer);
                } else if (targets.remove(target.getUniqueId()))
                    glowing.unsetGlowing(target, viewer);
            }
        }
    }

    /** A disconnected player's flags are already released with the connection. */
    public void forget(UUID player) {
        shown.remove(player);
        shown.values().forEach(targets -> targets.remove(player));
    }

    public void clear() {
        shown.forEach(
                (viewerId, targets) -> {
                    Player viewer = Bukkit.getPlayer(viewerId);
                    if (viewer == null) return;
                    for (UUID targetId : targets) {
                        Player target = Bukkit.getPlayer(targetId);
                        if (target != null)
                            plugin.getGlowingEntities().unsetGlowing(target, viewer);
                    }
                });
        shown.clear();
    }
}
