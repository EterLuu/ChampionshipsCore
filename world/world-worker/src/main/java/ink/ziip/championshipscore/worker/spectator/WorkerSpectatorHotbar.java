package ink.ziip.championshipscore.worker.spectator;

import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Entity-thread overlay. A displaced item stays in the inventory even if the process stops. */
final class WorkerSpectatorHotbar {
    private record Move(int to, ItemStack expected) {}

    private final Map<Integer, Move> moved = new HashMap<>();

    void put(
            PlayerInventory inventory,
            int slot,
            ItemStack item,
            Set<Integer> reserved,
            Predicate<ItemStack> owned) {
        var current = inventory.getItem(slot);
        if (current != null && !owned.test(current)) {
            if (moved.containsKey(slot)) return;
            var storage = inventory.getStorageContents();
            int free = storage.length - 1;
            while (free >= 0 && (storage[free] != null || reserved.contains(free))) free--;
            // With a full inventory preserve the player's item instead of discarding it.
            if (free < 0) return;
            inventory.setItem(free, current);
            moved.put(slot, new Move(free, current.clone()));
        }
        inventory.setItem(slot, item);
    }

    void clear(PlayerInventory inventory, Predicate<ItemStack> owned) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            var item = inventory.getItem(slot);
            if (item != null && owned.test(item)) inventory.setItem(slot, null);
        }
        moved.forEach(
                (slot, move) -> {
                    var item = inventory.getItem(move.to());
                    if (inventory.getItem(slot) == null && move.expected().equals(item)) {
                        inventory.setItem(slot, item);
                        inventory.setItem(move.to(), null);
                    }
                });
        moved.clear();
    }
}
