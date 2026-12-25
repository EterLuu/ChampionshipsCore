package ink.ziip.championshipscore.core.util.glow;

import ink.ziip.championshipscore.core.RuntimePlugin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

/** Owns short player reveals; closing a life or arena always releases its outstanding glow. */
public final class TimedPlayerGlow {
    private final RuntimePlugin plugin;
    private final Map<UUID, Reveal> reveals = new HashMap<>();

    public TimedPlayerGlow(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    public void show(Player viewer, Collection<Player> targets, long ticks) {
        UUID viewerId = viewer.getUniqueId();
        clearViewer(viewerId);
        Reveal reveal = new Reveal(viewer);
        reveals.put(viewerId, reveal);
        for (Player target : targets) {
            if (target == viewer) continue;
            reveal.targets.add(target.getUniqueId());
            plugin.getGlowingEntities().setGlowing(target, viewer);
        }
        reveal.task =
                Bukkit.getScheduler()
                        .runTaskLater(
                                plugin,
                                () -> {
                                    if (reveals.get(viewerId) == reveal) clearViewer(viewerId);
                                },
                                ticks);
    }

    public void clearPlayer(UUID player) {
        clearViewer(player);
        Player target = Bukkit.getPlayer(player);
        for (Reveal reveal : reveals.values()) {
            Player viewer = reveal.connectedViewer();
            if (reveal.targets.remove(player) && target != null && viewer != null)
                plugin.getGlowingEntities().unsetGlowing(target, viewer);
        }
    }

    public void clear() {
        for (UUID viewer : List.copyOf(reveals.keySet())) clearViewer(viewer);
    }

    private void clearViewer(UUID id) {
        Reveal reveal = reveals.remove(id);
        if (reveal == null) return;
        if (reveal.task != null) reveal.task.cancel();
        Player viewer = reveal.connectedViewer();
        if (viewer == null) return;
        for (UUID targetId : reveal.targets) {
            Player target = Bukkit.getPlayer(targetId);
            if (target != null) plugin.getGlowingEntities().unsetGlowing(target, viewer);
        }
    }

    private static final class Reveal {
        final java.lang.ref.WeakReference<Player> viewer;
        final Set<UUID> targets = new HashSet<>();
        BukkitTask task;

        Reveal(Player viewer) {
            this.viewer = new java.lang.ref.WeakReference<>(viewer);
        }

        Player connectedViewer() {
            Player player = viewer.get();
            return player != null && Bukkit.getPlayer(player.getUniqueId()) == player
                    ? player
                    : null;
        }
    }
}
