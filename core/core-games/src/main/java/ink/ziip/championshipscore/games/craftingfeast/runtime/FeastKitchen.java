package ink.ziip.championshipscore.games.craftingfeast.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastSupply;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.Furnace;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;

/** Native workstations and infinite material sources owned by one restaurant. */
final class FeastKitchen {
    private final CraftingFeastSession area;
    private final int restaurant;
    private final Map<Block, Material> resources = new LinkedHashMap<>();
    private final Map<Block, Material> workstations = new LinkedHashMap<>();
    private final Set<Block> trashBins = new HashSet<>();
    private final Set<TrashInventory> trashViews = new HashSet<>();
    private final Map<Block, SupplyInventory> supplies = new LinkedHashMap<>();
    private final Map<Block, FeastStation> privateStations = new HashMap<>();
    private final Set<Block> activeFurnaces = new HashSet<>();
    private final Set<UUID> equipped = new HashSet<>();
    private boolean open;

    FeastKitchen(CraftingFeastSession area, int restaurant) {
        this.area = area;
        this.restaurant = restaurant;
    }

    private static final String MESSAGE_PREFIX = "games.CraftingFeast.";

    static String text(String key, Object... args) {
        return MessageConfig.codeText(MESSAGE_PREFIX + key, args);
    }

    static void message(Player player, String text) {
        player.sendMessage(LegacyText.component(text));
    }

    void tell(Player player, String key, Object... args) {
        message(player, text(key, args));
    }

    void actionBar(Player player, String key, Object... args) {
        CoreMessages.sendActionBar(player, LegacyText.component(text(key, args)));
    }

    void sound(Player player, Sound sound, float pitch) {
        player.playSound(player.getLocation(), sound, 0.8f, pitch);
    }

    private Block block(Location location) {
        return area.slot().getGameConfig().at(location, restaurant).getBlock();
    }

    void open() {
        var config = area.slot().getGameConfig();
        config.resourceLocations()
                .forEach(
                        (material, points) ->
                                points.forEach(point -> resources.put(block(point), material)));
        config.workstationLocations()
                .forEach(
                        (material, points) ->
                                points.forEach(point -> workstations.put(block(point), material)));
        config.supplyBarrels()
                .forEach(
                        supply ->
                                supplies.put(
                                        block(config.supplyLocation(supply)),
                                        new SupplyInventory(supply)));
        config.trashBinLocations().forEach(point -> trashBins.add(block(point)));
        trashBins.forEach(block -> requireBlock(block, Material.COMPOSTER));
        resources.forEach(FeastKitchen::requireBlock);
        workstations.forEach(FeastKitchen::requireBlock);
        supplies.keySet().forEach(block -> requireBlock(block, Material.BARREL));
        if (area.sharedKitchen(restaurant)) {
            workstations.forEach(
                    (block, type) -> {
                        if (FeastStation.storesItems(type))
                            privateStations.put(block, new FeastStation(type));
                    });
        }
        clearStations();
        open = true;
    }

    private static void requireBlock(Block block, Material material) {
        if (block.getType() != material)
            throw new IllegalStateException(
                    "Crafting Feast workspace needs " + material + " at " + block.getLocation());
    }

    boolean interact(Player player, Block block) {
        if (!open || !area.canPlay(player)) return false;
        if (trashBins.contains(block)) {
            if (block.getType() != Material.COMPOSTER) return false;
            var bin = new TrashInventory(player.getUniqueId());
            trashViews.add(bin);
            if (player.openInventory(bin.getInventory()) == null) bin.discard(area);
            return false;
        }
        SupplyInventory supply = supplies.get(block);
        if (supply != null) {
            player.openInventory(supply.getInventory());
            return false;
        }
        if (workstations.get(block) != block.getType()) return false;
        var station = privateStations.get(block);
        if (station == null) return true;
        player.openInventory(station.getInventory());
        return false;
    }

    boolean canUse(Player player, Inventory inventory) {
        if (!open || !area.canPlay(player)) return false;
        if (inventory.getHolder() instanceof TrashInventory bin)
            return trashViews.contains(bin) && bin.cook.equals(player.getUniqueId());
        if (inventory.getHolder() instanceof SupplyInventory supply)
            return supplies.containsValue(supply);
        if (inventory.getHolder() instanceof FeastStation station)
            return privateStations.containsValue(station);
        if (inventory.getType() == InventoryType.CRAFTING) return true;
        Location location = inventory.getLocation();
        return location != null
                && !privateStations.containsKey(location.getBlock())
                && workstations.containsKey(location.getBlock())
                && location.distanceSquared(player.getLocation()) <= 64;
    }

    void supply(Player player, Inventory inventory, int slot, int batches) {
        if (!canUse(player, inventory) || !(inventory.getHolder() instanceof SupplyInventory))
            return;
        if (slot < 0 || slot >= inventory.getSize() || batches < 1) return;
        ItemStack template = inventory.getItem(slot);
        if (template == null || template.getType().isAir()) return;
        int maxStack = template.getMaxStackSize();
        boolean granted = false;
        if (maxStack <= 1) {
            int count = Math.min(3, batches);
            for (int i = 0; i < count; i++) {
                if (!give(player, template.asOne())) break;
                granted = true;
            }
        } else {
            int total = Math.min(maxStack, Math.max(1, template.getAmount() * batches));
            granted = give(player, template.asQuantity(total));
        }
        if (granted) {
            area.recordSupplyAction(player.getUniqueId());
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.22f, 1.35f);
        }
    }

    boolean recycleEmptyBucket(Player player, Inventory top, ItemStack current) {
        if (!canUse(player, top)
                || !(top.getHolder() instanceof SupplyInventory)
                || current == null
                || current.getType() != Material.BUCKET
                || current.hasItemMeta()) return false;
        player.playSound(player.getLocation(), Sound.ITEM_BUCKET_EMPTY, 0.25f, 1.4f);
        actionBar(player, "bucket-recycled");
        return true;
    }

    boolean isSupply(Inventory inventory) {
        return inventory.getHolder() instanceof SupplyInventory;
    }

    boolean isResource(Block block) {
        return open && resources.get(block) == block.getType();
    }

    void harvest(Player player, Block block) {
        if (!open
                || !area.canPlay(player)
                || !resources.containsKey(block)
                || block.getType() != resources.get(block)
                || block.getLocation().distanceSquared(player.getLocation()) > 36) return;
        // Cancel the physical break: the resource remains in place and there is no delayed respawn
        // that could affect the next game. Drops still come from the server's native loot table.
        boolean granted = false;
        for (ItemStack drop : block.getDrops(player.getInventory().getItemInMainHand(), player))
            granted |= give(player, drop);
        if (granted) area.recordSupplyAction(player.getUniqueId());
    }

    private boolean give(Player player, ItemStack stack) {
        int requested = stack.getAmount();
        var leftover = player.getInventory().addItem(stack);
        if (!leftover.isEmpty()) {
            actionBar(player, "full");
            int remaining = leftover.values().stream().mapToInt(ItemStack::getAmount).sum();
            return remaining < requested;
        }
        return true;
    }

    void tick() {
        if (!open || !area.serving()) return;
        // Let vanilla ignite real fuel: current servers establish the smoker/blast furnace's
        // speed when fuel ignites. Writing burn time directly bypasses that initialization.
        for (Block block : workstations.keySet()) {
            var station = privateStations.get(block);
            if (station != null) {
                station.tick();
                continue;
            }
            if (!(block.getState(false) instanceof Furnace furnace)) continue;
            var inv = furnace.getInventory();
            ItemStack fuel = inv.getFuel();
            if (fuel == null || fuel.getType().isAir()) inv.setFuel(new ItemStack(Material.COAL));
            ItemStack input = inv.getSmelting();
            ItemStack output = inv.getResult();
            boolean hasInput = input != null && !input.getType().isAir();
            boolean hasOutput = output != null && !output.getType().isAir();
            if (hasInput) {
                activeFurnaces.add(block);
            } else if (activeFurnaces.remove(block) && hasOutput) {
                Location center = block.getLocation().add(0.5, 1.05, 0.5);
                center.getWorld()
                        .spawnParticle(Particle.HAPPY_VILLAGER, center, 6, 0.25, 0.18, 0.25, 0.02);
                center.getWorld().playSound(center, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.65f, 1.45f);
            }
        }
    }

    private static final List<Material> ISSUED_TOOLS =
            List.of(Material.NETHERITE_PICKAXE, Material.NETHERITE_AXE, Material.NETHERITE_SHOVEL);

    void equip(Player player) {
        if (!area.isGameplayParticipant(player)) return;
        equipped.add(player.getUniqueId());
        var inv = player.getInventory();
        for (Material tool : ISSUED_TOOLS) {
            if (hasIssuedTool(inv, tool)) continue;
            ItemStack item = new ItemStack(tool);
            item.editMeta(
                    meta -> {
                        meta.setUnbreakable(true);
                        meta.getPersistentDataContainer()
                                .set(
                                        FeastRequest.ISSUED_TOOL_KEY,
                                        PersistentDataType.BYTE,
                                        (byte) 1);
                    });
            inv.addItem(item);
        }
    }

    private static boolean hasIssuedTool(PlayerInventory inventory, Material tool) {
        for (ItemStack stack : inventory.getContents())
            if (stack != null && stack.getType() == tool && FeastRequest.isIssuedTool(stack))
                return true;
        return false;
    }

    private void clearStations() {
        activeFurnaces.clear();
        for (Block block : workstations.keySet()) {
            if (privateStations.containsKey(block)
                    || !(block.getState() instanceof Container container)) continue;
            for (var viewer : List.copyOf(container.getInventory().getViewers()))
                viewer.closeInventory();
            container.getInventory().clear();
            if (container instanceof Furnace furnace) {
                furnace.getSnapshotInventory().clear();
                var data = (org.bukkit.block.data.Lightable) furnace.getBlockData();
                data.setLit(false);
                furnace.setBlockData(data);
                furnace.setBurnTime((short) 0);
                furnace.setCookTime((short) 0);
                furnace.update(true, false);
            }
        }
    }

    void close() {
        open = false;
        for (var bin : List.copyOf(trashViews)) {
            for (var viewer : List.copyOf(bin.getInventory().getViewers())) viewer.closeInventory();
            bin.discard(area);
        }
        trashBins.clear();
        for (SupplyInventory supply : supplies.values())
            for (var viewer : List.copyOf(supply.getInventory().getViewers()))
                viewer.closeInventory();
        clearStations();
        privateStations.values().forEach(FeastStation::close);
        privateStations.clear();
        supplies.clear();
        resources.clear();
        workstations.clear();
    }

    final class TrashInventory implements InventoryHolder {
        private final UUID cook;
        private final Inventory inventory =
                Bukkit.createInventory(this, 27, LegacyText.component(text("trash-gui-title")));

        TrashInventory(UUID cook) {
            this.cook = cook;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        void discard(CraftingFeastSession session) {
            if (area == session && trashViews.remove(this)) inventory.clear();
        }
    }

    private static final class SupplyInventory implements InventoryHolder {
        private final Inventory inventory;

        SupplyInventory(FeastSupply supply) {
            inventory =
                    Bukkit.createInventory(
                            this,
                            27,
                            LegacyText.component(text("supply-gui-title", supply.name())));
            int slot = 0;
            for (var entry : supply.items().entrySet())
                inventory.setItem(slot++, new ItemStack(entry.getKey(), entry.getValue()));
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
