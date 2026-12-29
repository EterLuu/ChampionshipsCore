package ink.ziip.championshipscore.games.frosthunter.runtime;

import ink.ziip.championshipscore.core.util.glow.GlowingEntities;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.*;

/** Viewer-to-entity pairs only. Eligibility and target selection come from the current session. */
final class HuntOutlines implements AutoCloseable {
    private final GlowingEntities glow;
    private final Map<UUID, Set<UUID>> shown = new HashMap<>();

    HuntOutlines(GlowingEntities glow) {
        this.glow = glow;
    }

    void sync(Player viewer, List<Player> allies, List<Player> prey) {
        var current = shown.computeIfAbsent(viewer.getUniqueId(), key -> new HashSet<>());
        var next = new HashSet<UUID>();
        for (var group : List.of(allies, prey))
            for (var p : group) {
                if (p == viewer) continue;
                next.add(p.getUniqueId());
                if (current.add(p.getUniqueId())) glow.setGlowing(p, viewer);
            }
        current.removeIf(
                id -> {
                    if (next.contains(id)) return false;
                    var target = Bukkit.getPlayer(id);
                    if (target != null) glow.unsetGlowing(target, viewer);
                    return true;
                });
    }

    void refresh(Player viewer, Player target) {
        if (shown.getOrDefault(viewer.getUniqueId(), Set.of()).contains(target.getUniqueId()))
            glow.refreshGlowing(target, viewer);
    }

    void clear(Player player) {
        var id = player.getUniqueId();
        var targets = shown.remove(id);
        if (targets != null)
            for (var target : targets) {
                var p = Bukkit.getPlayer(target);
                if (p != null) glow.unsetGlowing(p, player);
            }
        shown.forEach(
                (viewer, ids) -> {
                    if (ids.remove(id)) {
                        var p = Bukkit.getPlayer(viewer);
                        if (p != null) glow.unsetGlowing(player, p);
                    }
                });
    }

    @Override
    public void close() {
        for (var id : List.copyOf(shown.keySet())) {
            var player = Bukkit.getPlayer(id);
            if (player != null) clear(player);
        }
        shown.clear();
    }
}
