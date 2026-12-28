package ink.ziip.championshipscore.platform.bukkit.player;

import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.*;

import io.github.retrooper.packetevents.util.SpigotConversionUtil;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/** Single-recipient packets built on the tracked player's thread, never shared across sends. */
record PlayerTrackingSnapshot(UUID world, int entityId, List<PacketWrapper<?>> packets) {
    private static boolean tracked(Player target, Player viewer) {
        if (!target.isValid()) return false;
        // Folia's isTrackedBy dereferences both handles. Compare identities across regions.
        return Bukkit.isOwnedByCurrentRegion(viewer)
                ? target.isTrackedBy(viewer)
                : target.getTrackedBy().stream().anyMatch(player -> player == viewer);
    }

    static PlayerTrackingSnapshot capture(Player target, Player viewer) {
        if (!tracked(target, viewer)) return null;
        int id = target.getEntityId();
        var location = target.getLocation();
        var velocity = target.getVelocity();
        var inventory = target.getInventory();
        List<PacketWrapper<?>> packets = new ArrayList<>();
        packets.add(
                new WrapperPlayServerSpawnEntity(
                        id,
                        Optional.of(target.getUniqueId()),
                        EntityTypes.PLAYER,
                        new Vector3d(location.getX(), location.getY(), location.getZ()),
                        location.getPitch(),
                        location.getYaw(),
                        location.getYaw(),
                        0,
                        Optional.of(
                                new Vector3d(velocity.getX(), velocity.getY(), velocity.getZ()))));
        packets.add(
                new WrapperPlayServerEntityMetadata(
                        id, SpigotConversionUtil.getEntityMetadata(target)));
        List<Equipment> equipment = new ArrayList<>();
        add(equipment, EquipmentSlot.MAIN_HAND, inventory.getItemInMainHand());
        add(equipment, EquipmentSlot.OFF_HAND, inventory.getItemInOffHand());
        add(equipment, EquipmentSlot.HELMET, inventory.getHelmet());
        add(equipment, EquipmentSlot.CHEST_PLATE, inventory.getChestplate());
        add(equipment, EquipmentSlot.LEGGINGS, inventory.getLeggings());
        add(equipment, EquipmentSlot.BOOTS, inventory.getBoots());
        if (!equipment.isEmpty()) packets.add(new WrapperPlayServerEntityEquipment(id, equipment));
        packets.add(new WrapperPlayServerEntityHeadLook(id, location.getYaw()));
        // Destroying a rider also drops its client-side mount relationship.
        Entity vehicle = target.getVehicle();
        if (vehicle != null) passengers(packets, vehicle);
        passengers(packets, target);
        return new PlayerTrackingSnapshot(location.getWorld().getUID(), id, List.copyOf(packets));
    }

    /** Both hand slots, or nothing while neither holds an item. */
    static List<Equipment> hands(Player target, Player viewer) {
        if (!tracked(target, viewer)) return List.of();
        var inventory = target.getInventory();
        ItemStack main = inventory.getItemInMainHand(), off = inventory.getItemInOffHand();
        if (main.isEmpty() && off.isEmpty()) return List.of();
        return List.of(
                new Equipment(
                        EquipmentSlot.MAIN_HAND, SpigotConversionUtil.fromBukkitItemStack(main)),
                new Equipment(
                        EquipmentSlot.OFF_HAND, SpigotConversionUtil.fromBukkitItemStack(off)));
    }

    private static void passengers(List<PacketWrapper<?>> packets, Entity vehicle) {
        var riders = vehicle.getPassengers();
        if (!riders.isEmpty())
            packets.add(
                    new WrapperPlayServerSetPassengers(
                            vehicle.getEntityId(),
                            riders.stream().mapToInt(Entity::getEntityId).toArray()));
    }

    private static void add(List<Equipment> list, EquipmentSlot slot, ItemStack item) {
        if (item != null && !item.isEmpty())
            list.add(new Equipment(slot, SpigotConversionUtil.fromBukkitItemStack(item)));
    }
}
