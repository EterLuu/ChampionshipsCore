package ink.ziip.championshipscore.api.game.laserbox.runtime;

import ink.ziip.championshipscore.api.game.arena.GamePickup;
import ink.ziip.championshipscore.api.game.laser.presentation.LaserEquipmentItems;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

final class LaserBoxSupplies {

    private final List<Location> supplyLocations;
    private final NamespacedKey itemKey;
    private final Map<UUID, Drop> drops = new HashMap<>();
    private final ArrayDeque<String> supplyPool = new ArrayDeque<>();

    LaserBoxSupplies(List<Location> supplyLocations, NamespacedKey itemKey) {
        this.supplyLocations = List.copyOf(supplyLocations);
        this.itemKey = itemKey;
    }

    private record Drop(Item item, GamePickup display, int supplySlot) {
        void remove() {
            item.remove();
            display.remove();
        }

        boolean update(int tick) {
            if (!item.isValid() || !display.isValid()) {
                remove();
                return false;
            }
            display.follow(item.getLocation().add(0, .35, 0));
            display.tick(tick);
            return true;
        }
    }

    void drop(Location location, ItemStack stack) {
        spawnDrop(location, stack, -1);
    }

    private void spawnDrop(Location location, ItemStack stack, int supplySlot) {
        // Keep the native pickup volume, gravity and lifetime. Only the display is visible.
        Item item =
                location.getWorld()
                        .dropItem(
                                location,
                                stack,
                                drop -> {
                                    drop.setPersistent(false);
                                    drop.setVisibleByDefault(false);
                                    drop.setInvulnerable(true);
                                    drop.setPickupDelay(0);
                                    if (supplySlot >= 0) {
                                        drop.setVelocity(new Vector());
                                        drop.setGravity(false);
                                    }
                                });
        try {
            GamePickup display =
                    new GamePickup(
                            item.getLocation().add(0, .35, 0),
                            stack,
                            GamePickup.Motion.FLOAT_AND_SPIN,
                            true);
            drops.put(item.getUniqueId(), new Drop(item, display, supplySlot));
        } catch (RuntimeException failure) {
            item.remove();
            throw failure;
        }
    }

    boolean owns(Entity entity) {
        return drops.containsKey(entity.getUniqueId());
    }

    boolean available(Item item) {
        Drop drop = drops.get(item.getUniqueId());
        return drop != null && drop.item() == item && item.isValid() && drop.display().isValid();
    }

    void remove(Item item) {
        Drop drop = drops.remove(item.getUniqueId());
        if (drop != null) drop.remove();
    }

    void tick(int tick) {
        if (tick % 2 == 0) drops.values().removeIf(drop -> !drop.update(tick));
        if (tick % 400 == 0) {
            Set<Integer> occupied = new HashSet<>();
            for (Drop drop : drops.values()) occupied.add(drop.supplySlot());
            List<Integer> free = new ArrayList<>();
            for (int i = 0; i < supplyLocations.size(); i++) if (!occupied.contains(i)) free.add(i);
            if (!free.isEmpty()) {
                var random = ThreadLocalRandom.current();
                int slot = free.get(random.nextInt(free.size()));
                if (supplyPool.isEmpty()) {
                    List<String> kinds =
                            new ArrayList<>(List.of("shield", "grenade", "strike", "reveal"));
                    Collections.shuffle(kinds, random);
                    supplyPool.addAll(kinds);
                }
                String kind = supplyPool.removeFirst();
                Location location = supplyLocations.get(slot);
                spawnDrop(location, LaserEquipmentItems.box(kind, itemKey), slot);
            }
        }
    }

    void clear() {
        drops.values().forEach(Drop::remove);
        drops.clear();
        supplyPool.clear();
    }
}
