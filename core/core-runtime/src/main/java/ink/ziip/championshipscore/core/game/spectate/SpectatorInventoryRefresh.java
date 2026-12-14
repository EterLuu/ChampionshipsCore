package ink.ziip.championshipscore.core.game.spectate;

import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;

/** Coalesces cancelled inventory operations until Bukkit has applied the final cursor state. */
final class SpectatorInventoryRefresh {
    private record Request(Player player, UUID token) {}

    private final Function<Runnable, BukkitTask> schedule;
    private final BiPredicate<Player, UUID> current;
    private final Map<UUID, Request> pending = new HashMap<>();
    private BukkitTask task;

    SpectatorInventoryRefresh(
            Function<Runnable, BukkitTask> schedule, BiPredicate<Player, UUID> current) {
        this.schedule = schedule;
        this.current = current;
    }

    void request(Player player, UUID token) {
        pending.put(player.getUniqueId(), new Request(player, token));
        if (task != null) return;
        try {
            task = schedule.apply(this::flush);
        } catch (RuntimeException failure) {
            pending.clear();
            throw failure;
        }
    }

    void forget(UUID id) {
        pending.remove(id);
    }

    void clear() {
        pending.clear();
        if (task != null) task.cancel();
        task = null;
    }

    private void flush() {
        task = null;
        var batch = java.util.List.copyOf(pending.values());
        pending.clear();
        for (var request : batch)
            if (current.test(request.player, request.token)) request.player.updateInventory();
    }
}
