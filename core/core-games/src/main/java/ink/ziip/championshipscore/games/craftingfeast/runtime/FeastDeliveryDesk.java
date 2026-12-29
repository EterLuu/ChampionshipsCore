package ink.ziip.championshipscore.games.craftingfeast.runtime;

import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;
import ink.ziip.championshipscore.games.craftingfeast.presentation.FeastBoardText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import io.papermc.paper.entity.TeleportFlag;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Vindicator;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;
import java.util.function.IntFunction;

/**
 * A restaurant's delivery counter: numbered shelf slots in the kitchen, the rider who walks the
 * delivery route to the pickup window, and the delivery half of the order board. Delivery orders
 * have no guest; the board lists ticket status and the dispatched rider's arrival time.
 */
final class FeastDeliveryDesk implements AutoCloseable {
    /** Assumed rider pace for the walk-in lead time; arrival itself follows the board clock. */
    private static final double RIDER_BLOCKS_PER_SECOND = 2.5;

    private static final double RIDER_SPEED = 0.45;
    private static final int LESSON_PICKUP_TICKS = 3 * 20;
    static final int PARTIAL_SALVAGE_PERCENT = 80;

    private final FeastRestaurant restaurant;
    private final CraftingFeastSession area;
    private final CraftingFeastConfig config;
    private final FeastDelivery delivery;
    private final IntFunction<FeastRequest> orders;
    private final List<Block> slots = new ArrayList<>();
    private final List<TextDisplay> slotLabels = new ArrayList<>();
    private final Map<Integer, ItemDisplay> slotIcons = new HashMap<>();
    private final Map<Integer, Slot> inventories = new HashMap<>();
    private final List<Location> route;
    private final int walkSeconds;
    private BlockFace shelfFront = BlockFace.NORTH;
    private Rider rider;
    private boolean closed;
    int delivered;
    int lost;

    /**
     * {@code timing} and {@code orders} come from the map and the shared guest sequence in a real
     * game, and from the beginner lesson during the rule introduction.
     */
    FeastDeliveryDesk(
            FeastRestaurant restaurant,
            CraftingFeastSession area,
            FeastDelivery.Timing timing,
            IntFunction<FeastRequest> orders) {
        this.restaurant = restaurant;
        this.orders = orders;
        this.area = area;
        config = area.slot().getGameConfig();
        route = config.deliveryRouteLocations().stream().map(restaurant::at).toList();
        double length = 0;
        for (int i = 1; i < route.size(); i++) length += route.get(i - 1).distance(route.get(i));
        walkSeconds = (int) Math.ceil(length / RIDER_BLOCKS_PER_SECOND) + 2;
        delivery = new FeastDelivery(timing, config.deliverySlotLocations().size());
    }

    void open() {
        List<Location> points = config.deliverySlotLocations();
        // Every shelf sign faces the kitchen side of the shelf. The area sign hangs above open air
        // (the window), where the nearest walkable side would turn it sideways along the wall.
        BlockFace front = restaurant.openSide(restaurant.at(points.getFirst()).getBlock());
        shelfFront = front;
        for (Location point : points) {
            Block block = restaurant.at(point).getBlock();
            if (block.getType() != Material.BARREL)
                throw new IllegalStateException(
                        "Crafting Feast delivery slot needs BARREL at " + block.getLocation());
            slots.add(block);
            // Copy-local point: the label helper applies the restaurant offset itself.
            slotLabels.add(
                    restaurant.labelAt(point, FeastKitchen.text("delivery-slot-free"), front));
        }
        Location centre = points.getFirst().clone().add(points.getLast()).multiply(0.5);
        centre.setY(points.getFirst().getY() + 1);
        restaurant.labelAt(centre, FeastKitchen.text("delivery-area-label"), front);
    }

    // ------------------------------------------------------------------ clock

    void tick(boolean second, boolean acceptingOrders) {
        if (closed) return;
        // A batch completed in the rider's last second still leaves whole, not as a partial one.
        if (second
                && !restaurant.isLesson()
                && waiting()
                && delivery.countdown() <= 1
                && complete()) {
            recordReady(delivery.orders());
            pickUp();
        } else if (second && (acceptingOrders || delivery.phase() != FeastDelivery.Phase.IDLE)) {
            FeastDelivery.Tick tick = delivery.tick(orders);
            switch (tick.event()) {
                case DISPATCHED, ORDER -> tick.orders().forEach(this::announce);
                case ARRIVED -> arrive(restaurant.isLesson() || !complete());
                case EXPIRED -> expire(tick.orders());
                default -> {}
            }
        }
        recordReady(delivery.orders());
        if (restaurant.isLesson()) {
            FeastDelivery.Order first = delivery.slot(0);
            if (first != null && filled(first)) delivery.approachEarly(walkSeconds);
        } else if (complete() && delivery.approachEarly(walkSeconds)) {
            if (restaurant.telemetry != null) restaurant.telemetry.hurried();
            restaurant.teamActionBar(FeastKitchen.text("delivery-hurried", delivery.countdown()));
        }
        if (delivery.phase() == FeastDelivery.Phase.DISPATCHED
                && rider == null
                && delivery.countdown() <= walkSeconds) rider = new Rider(route.getFirst());
        if (waiting()
                && complete()
                && (!restaurant.isLesson()
                        || rider != null && rider.waitingTicks >= LESSON_PICKUP_TICKS)) pickUp();
        if (rider != null && !rider.move()) {
            rider.close();
            rider = null;
        }
        if (second
                && waiting()
                && !complete()
                && !restaurant.isLesson()
                && delivery.countdown() == 10) {
            restaurant.teamActionBar(FeastKitchen.text("delivery-hurry", delivery.countdown()));
            restaurant.teamSound(Sound.BLOCK_BELL_USE, 1.55f);
        }
        if (second && rider != null) rider.label();
        if (second && !inventories.isEmpty()) refreshSlotIndicators();
    }

    private final Set<Integer> warnedMisplacedSlots = new HashSet<>();

    private void refreshSlotIndicators() {
        for (FeastDelivery.Order order : delivery.orders()) {
            int slotIndex = order.slot();
            if (slotIndex < 0 || slotIndex >= slotLabels.size()) continue;
            TextDisplay label = slotLabels.get(slotIndex);
            if (!label.isValid()) continue;
            boolean ready = filled(order);
            boolean wrong = !ready && misplaced(order);
            String badge = statusBadge(order, ready, wrong);
            String hint = slotHint(order, ready, wrong);
            String suffix = !badge.isEmpty() ? " " + badge : !hint.isEmpty() ? " " + hint : "";
            label.text(
                    LegacyText.component(
                            FeastKitchen.text("delivery-slot-label", order.number()) + suffix));
            if (wrong) {
                if (warnedMisplacedSlots.add(slotIndex)) {
                    restaurant.teamActionBar(
                            ink.ziip.championshipscore.core.config.message.MessageConfig.codeText(
                                    "games.CraftingFeast.delivery-wrong-in-slot", order.number()));
                    restaurant.teamSound(Sound.ENTITY_VILLAGER_NO, 0.85f);
                }
            } else {
                warnedMisplacedSlots.remove(slotIndex);
            }
        }
    }

    private String statusBadge(FeastDelivery.Order order, boolean ready, boolean wrong) {
        if (ready) return FeastKitchen.text("delivery-ready");
        if (wrong)
            return ink.ziip.championshipscore.core.config.message.MessageConfig.codeText(
                    "games.CraftingFeast.delivery-misplaced");
        int partial = partialCount(order);
        return partial > 0
                ? FeastKitchen.text("delivery-progress", partial, order.request().amount())
                : "";
    }

    private static String slotHint(FeastDelivery.Order order, boolean ready, boolean wrong) {
        if (ready || wrong) return "";
        if (order.request().clue()) return FeastKitchen.text("board-clue-prefix");
        return order.request().amount() > 1
                ? FeastKitchen.text("delivery-slot-amount", order.request().amount())
                : "";
    }

    private int partialCount(FeastDelivery.Order order) {
        Slot slot = inventories.get(order.slot());
        if (slot == null) return 0;
        int matched =
                order.request().countMatching(Arrays.asList(slot.getInventory().getContents()));
        return matched > 0 && matched < order.request().amount() ? matched : 0;
    }

    private void recordReady(List<FeastDelivery.Order> batch) {
        if (restaurant.telemetry == null) return;
        for (FeastDelivery.Order order : batch)
            if (filled(order)) restaurant.telemetry.ready(order);
    }

    private void recordBatch(FeastTelemetry.Batch outcome, int fulfilled, int points) {
        if (restaurant.telemetry != null) restaurant.telemetry.settled(outcome, fulfilled, points);
    }

    private void announce(FeastDelivery.Order order) {
        if (restaurant.telemetry != null) restaurant.telemetry.issued(order);
        Slot slot = new Slot(order);
        inventories.put(order.slot(), slot);
        String hint = slotHint(order, false, false);
        slotLabels
                .get(order.slot())
                .text(
                        LegacyText.component(
                                FeastKitchen.text("delivery-slot-label", order.number())
                                        + (hint.isEmpty() ? "" : " " + hint)));
        spawnSlotIcon(order);
        restaurant.teamActionBar(
                FeastKitchen.text(
                        "delivery-new",
                        order.number(),
                        order.request().name(),
                        order.request().amount(),
                        delivery.countdown()));
        restaurant.teamSound(Sound.BLOCK_NOTE_BLOCK_PLING, 1.6f);
    }

    private void spawnSlotIcon(FeastDelivery.Order order) {
        if (closed || order.slot() < 0 || order.slot() >= slots.size()) return;
        ItemDisplay old = slotIcons.remove(order.slot());
        if (old != null) old.remove();
        Block shelf = slots.get(order.slot());
        Location iconLoc = shelf.getLocation().add(0.5, 1.52, 0.5);
        BlockFace facing = shelfFront == null ? BlockFace.NORTH : shelfFront;
        iconLoc.setDirection(facing.getDirection());
        Material iconMat =
                order.request().clue() ? Material.KNOWLEDGE_BOOK : order.request().material();
        if (iconMat == null || !iconMat.isItem()) return;
        ItemDisplay icon =
                shelf.getWorld()
                        .spawn(
                                iconLoc,
                                ItemDisplay.class,
                                display -> {
                                    display.setPersistent(false);
                                    // Lies on the shelf like its label instead of turning with the
                                    // viewer.
                                    display.setBillboard(Display.Billboard.FIXED);
                                    display.setItemStack(new ItemStack(iconMat));
                                    display.setTransformation(
                                            new Transformation(
                                                    new Vector3f(),
                                                    new AxisAngle4f(),
                                                    new Vector3f(0.46f, 0.46f, 0.46f),
                                                    new AxisAngle4f()));
                                });
        slotIcons.put(order.slot(), icon);
    }

    private void arrive(boolean announce) {
        if (rider == null) rider = new Rider(route.getLast());
        rider.arrive();
        if (restaurant.telemetry != null) restaurant.telemetry.riderArrived();
        if (!announce) return;
        restaurant.teamActionBar(
                FeastKitchen.text(
                        "delivery-arrived",
                        delivery.orders().size(),
                        delivery.timing().waitSeconds()));
        restaurant.teamSound(Sound.BLOCK_BELL_USE, 1.0f);
    }

    private boolean complete() {
        List<FeastDelivery.Order> orders = delivery.orders();
        if (orders.isEmpty()) return false;
        for (FeastDelivery.Order order : orders) if (!filled(order)) return false;
        return true;
    }

    boolean filled(FeastDelivery.Order order) {
        Slot slot = inventories.get(order.slot());
        return slot != null
                && order.request().fills(Arrays.asList(slot.getInventory().getContents()));
    }

    List<FeastDelivery.Order> orders() {
        return delivery.orders();
    }

    int countdown() {
        return delivery.countdown();
    }

    boolean waiting() {
        return delivery.phase() == FeastDelivery.Phase.WAITING;
    }

    boolean misplaced(FeastDelivery.Order order) {
        Slot slot = inventories.get(order.slot());
        if (slot == null) return false;
        for (var item : slot.getInventory().getContents())
            if (item != null && !item.getType().isAir() && !order.request().matchesItem(item))
                return true;
        return false;
    }

    private void pickUp() {
        if (closed) return;
        List<FeastDelivery.Order> batch = delivery.pickUp();
        if (batch.isEmpty()) return;
        settleFullBatch(batch, FeastTelemetry.Batch.FULL);
        if (rider != null) rider.leave(true);
    }

    private void settleFullBatch(List<FeastDelivery.Order> batch, FeastTelemetry.Batch outcome) {
        int points =
                batch.stream()
                        .mapToInt(o -> o.request().deliveryPoints(config.getDeliveryBonusPercent()))
                        .sum();
        returnClueSurpluses(batch);
        creditPreppers(batch);
        clearSlots();
        delivered += batch.size();
        restaurant.award(points);
        recordBatch(outcome, batch.size(), points);
        if (!slots.isEmpty() && batch.getFirst().slot() < slots.size()) {
            restaurant.orderDone(
                    points, slots.get(batch.getFirst().slot()).getLocation().add(.5, 0, .5));
        }
        restaurant.onDeliveryBatchCompleted();
    }

    private void returnClueSurpluses(List<FeastDelivery.Order> settled) {
        for (FeastDelivery.Order order : settled) {
            if (!order.request().clue() || order.slot() < 0 || order.slot() >= slots.size())
                continue;
            Block shelf = slots.get(order.slot());
            Slot slot = inventories.get(order.slot());
            if (slot != null) slot.returnClueSurplus(shelf);
        }
    }

    private void creditPreppers(List<FeastDelivery.Order> settled) {
        for (FeastDelivery.Order order : settled) {
            var slot = inventories.get(order.slot());
            if (slot == null) continue;
            UUID prepper = slot.credit.resolve(slot.matching());
            if (prepper != null) restaurant.recordDeliveryPrep(prepper);
        }
    }

    private void expire(List<FeastDelivery.Order> batch) {
        if (closed) return;
        recordReady(batch);
        if (!restaurant.isLesson()) {
            List<FeastDelivery.Order> ready = batch.stream().filter(this::filled).toList();
            if (!ready.isEmpty()) {
                int salvagePoints =
                        ready.stream()
                                .mapToInt(o -> o.request().points() * PARTIAL_SALVAGE_PERCENT / 100)
                                .sum();
                returnClueSurpluses(ready);
                creditPreppers(ready);
                int missedCount = batch.size() - ready.size();
                clearSlots();
                delivered += ready.size();
                lost += missedCount;
                restaurant.award(salvagePoints);
                recordBatch(FeastTelemetry.Batch.PARTIAL, ready.size(), salvagePoints);
                restaurant.teamActionBar(
                        FeastKitchen.text(
                                "delivery-partial", ready.size(), salvagePoints, missedCount));
                if (rider != null) rider.leave(true);
                return;
            }
        }
        clearSlots();
        lost += batch.size();
        recordBatch(FeastTelemetry.Batch.MISSED, 0, 0);
        restaurant.teamActionBar(FeastKitchen.text("delivery-expired", batch.size()));
        restaurant.teamSound(Sound.ENTITY_VILLAGER_NO, 0.8f);
        if (rider != null) rider.leave(false);
    }

    /** Settles any already-prepared takeout slots at the closing bell without counting misses. */
    void settleAtClosingBell() {
        if (closed || restaurant.isLesson()) return;
        recordReady(delivery.orders());
        List<FeastDelivery.Order> readyBeforeDrain =
                delivery.orders().stream().filter(this::filled).toList();
        boolean allComplete = !delivery.orders().isEmpty() && complete();
        List<FeastDelivery.Order> batch = delivery.drainActiveBatch();
        if (batch.isEmpty()) return;
        if (allComplete) {
            settleFullBatch(batch, FeastTelemetry.Batch.BELL_FULL);
            return;
        }
        if (readyBeforeDrain.isEmpty()) {
            recordBatch(FeastTelemetry.Batch.BELL_MISSED, 0, 0);
            clearSlots();
            return;
        }
        int salvagePoints =
                readyBeforeDrain.stream()
                        .mapToInt(o -> o.request().points() * PARTIAL_SALVAGE_PERCENT / 100)
                        .sum();
        returnClueSurpluses(readyBeforeDrain);
        creditPreppers(readyBeforeDrain);
        clearSlots();
        delivered += readyBeforeDrain.size();
        restaurant.award(salvagePoints);
        recordBatch(FeastTelemetry.Batch.BELL_PARTIAL, readyBeforeDrain.size(), salvagePoints);
    }

    /** The rider takes (or the expired batch voids) everything left on the shelf. */
    private void clearSlots() {
        if (slotIcons != null) {
            for (ItemDisplay icon : slotIcons.values()) if (icon != null) icon.remove();
            slotIcons.clear();
        }
        for (Slot slot : inventories.values()) slot.discard();
        inventories.clear();
        if (warnedMisplacedSlots != null) warnedMisplacedSlots.clear();
        if (slotLabels != null) {
            for (TextDisplay label : slotLabels)
                if (label != null && label.isValid())
                    label.text(LegacyText.component(FeastKitchen.text("delivery-slot-free")));
        }
    }

    // ---------------------------------------------------------------- players

    /** Opens the slot's shelf; returns true when {@code block} belongs to this counter. */
    boolean interact(Player player, Block block) {
        if (closed) return false;
        int index = slots.indexOf(block);
        if (index < 0) return false;
        Slot slot = inventories.get(index);
        if (slot == null) {
            CoreMessages.sendActionBar(
                    player, LegacyText.component(FeastKitchen.text("delivery-slot-empty")));
            return true;
        }
        player.openInventory(slot.getInventory());
        return true;
    }

    void recordSlotModification(Player player, Inventory inventory) {
        if (closed) return;
        if (inventory.getHolder() instanceof Slot slot
                && inventories.get(slot.order.slot()) == slot) {
            slot.credit.beforeAction(player.getUniqueId(), slot.matching());
        }
    }

    boolean canUse(Player player, Inventory inventory) {
        return inventory.getHolder() instanceof Slot slot
                && inventories.get(slot.order.slot()) == slot
                && area.canPlay(player);
    }

    boolean owns(Entity entity) {
        return rider != null && rider.owns(entity);
    }

    // ----------------------------------------------------------- presentation

    /**
     * The rider's state on the header, then one row per order: ticket and progress flush left, the
     * seconds until the rider leaves without it flush right.
     */
    String boardText() {
        int width = FeastRestaurant.boardWidth();
        String state =
                switch (delivery.phase()) {
                    case IDLE -> "";
                    case DISPATCHED -> FeastKitchen.text("delivery-eta", delivery.countdown());
                    case WAITING -> FeastKitchen.text("delivery-waiting");
                };
        StringBuilder text =
                new StringBuilder(
                        FeastBoardText.row(FeastKitchen.text("delivery-header"), state, width));
        List<FeastDelivery.Order> orders = delivery.orders();
        if (orders.isEmpty()) {
            boolean closedForCutoff =
                    area != null
                            && restaurant != null
                            && !restaurant.isLesson()
                            && !area.acceptingDeliveryDispatches();
            text.append('\n')
                    .append(
                            FeastKitchen.text(
                                    closedForCutoff ? "delivery-closed" : "delivery-none"));
        }
        boolean onTheWay = delivery.phase() == FeastDelivery.Phase.DISPATCHED;
        int remaining = delivery.countdown() + (onTheWay ? delivery.timing().waitSeconds() : 0);
        String urgency = onTheWay ? "<success>" : remaining > 10 ? "<highlight>" : "<danger>";
        for (FeastDelivery.Order order : orders) {
            boolean ready = filled(order);
            boolean wrong = !ready && misplaced(order);
            String badge = statusBadge(order, ready, wrong);
            text.append('\n')
                    .append(
                            FeastBoardText.row(
                                    FeastKitchen.text("delivery-ticket", order.number(), badge),
                                    FeastKitchen.text("board-seconds", urgency, remaining),
                                    width));
        }
        return text.toString();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (slotIcons != null) {
            for (ItemDisplay icon : slotIcons.values()) if (icon != null) icon.remove();
            slotIcons.clear();
        }
        if (inventories != null) {
            for (Slot slot : inventories.values()) slot.discard();
            inventories.clear();
        }
        if (rider != null) rider.close();
        rider = null;
        if (slots != null) slots.clear();
        if (slotLabels != null) slotLabels.clear(); // removed with the restaurant's other labels
    }

    /** One numbered shelf compartment holding a single delivery order's items. */
    private static final class Slot implements InventoryHolder {
        final FeastDelivery.Order order;
        private final Inventory inventory;

        final ShelfCredit credit = new ShelfCredit();

        int matching() {
            int total = 0;
            for (var stack : inventory.getContents())
                if (stack != null && order.request().matchesItem(stack)) total += stack.getAmount();
            return total;
        }

        Slot(FeastDelivery.Order order) {
            this.order = order;
            inventory =
                    Bukkit.createInventory(
                            this,
                            9,
                            LegacyText.component(
                                    FeastKitchen.text(
                                            "delivery-slot-title",
                                            order.number(),
                                            order.request().name(),
                                            order.request().amount())));
        }

        /** A successful clue ticket costs one item even if the team deposited a stack. */
        void returnClueSurplus(Block shelf) {
            boolean taken = false;
            Location pickup = shelf.getLocation().add(0.5, 1, 0.5);
            for (var stack : inventory.getContents()) {
                if (stack == null || stack.getType().isAir()) continue;
                int surplus = stack.getAmount() - (taken ? 0 : 1);
                taken = true;
                if (surplus > 0) shelf.getWorld().dropItem(pickup, stack.asQuantity(surplus));
            }
        }

        void discard() {
            for (var viewer : List.copyOf(inventory.getViewers())) viewer.closeInventory();
            inventory.clear();
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    /**
     * The rider is a vindicator on a saddled pig. The pig walks the delivery route in, waits at the
     * window and walks it back out; the vindicator only rides, faces the way the pig goes and wears
     * the name tag.
     */
    private final class Rider implements AutoCloseable {
        enum State {
            COMING,
            WAITING,
            LEAVING
        }

        final Pig mount;
        final Vindicator rider;
        final double speed;
        State state = State.COMING;
        List<Location> path;
        int waypoint;
        int movingTicks;
        int pathTicks;
        int waitingTicks;
        boolean happy;
        String name = "";

        Rider(Location start) {
            World world = start.getWorld();
            // No random spawn data: a randomized vindicator would be handed an iron axe.
            mount =
                    world.spawn(
                            start,
                            Pig.class,
                            false,
                            pig -> {
                                protect(pig);
                                pig.setAdult();
                                pig.setAgeLock(true);
                                pig.setSaddle(true);
                            });
            rider =
                    world.spawn(
                            start,
                            Vindicator.class,
                            false,
                            vindicator -> {
                                protect(vindicator);
                                vindicator.setAI(false);
                                vindicator.setCustomNameVisible(true);
                                vindicator.setCanJoinRaid(false);
                                vindicator.setPatrolLeader(false);
                                vindicator.setCelebrating(false);
                                vindicator.setJohnny(false);
                                vindicator.getEquipment().clear();
                            });
            if (!mount.addPassenger(rider)) {
                rider.remove();
                mount.remove();
            }
            var movement = mount.getAttribute(org.bukkit.attribute.Attribute.MOVEMENT_SPEED);
            double base = movement == null ? 0.25 : movement.getBaseValue();
            speed = RIDER_SPEED / Math.max(0.05, base);
            follow(route.size() > 1 && start.equals(route.getFirst()) ? route : List.of(start));
            label();
        }

        private static void protect(LivingEntity entity) {
            entity.setInvulnerable(true);
            entity.setSilent(true);
            entity.setPersistent(false);
            entity.setRemoveWhenFarAway(false);
            entity.setCanPickupItems(false);
            entity.setCollidable(false);
        }

        boolean owns(Entity entity) {
            return mount.equals(entity) || rider.equals(entity);
        }

        private void follow(List<Location> points) {
            path = points;
            waypoint = 0;
            movingTicks = 0;
            pathTicks = 0;
            mount.setAI(true);
        }

        private void place(Location target) {
            mount.teleport(target, TeleportFlag.EntityState.RETAIN_PASSENGERS);
        }

        /** Rider and pig face {@code yaw} together, head and body alike. */
        private void face(float yaw) {
            for (LivingEntity entity : List.of(mount, rider)) {
                entity.setRotation(yaw, 0);
                entity.setBodyYaw(yaw);
            }
        }

        /** The board clock decides arrival; a late rider is placed at the window. */
        void arrive() {
            state = State.WAITING;
            waitingTicks = 0;
            Location window = route.getLast();
            if (mount.getLocation().distanceSquared(window) > 0.64) place(window);
            stop(window.getYaw());
            label();
            particles(Particle.NOTE, 3);
        }

        private void stop(float yaw) {
            mount.getPathfinder().stopPathfinding();
            mount.setAI(false);
            face(yaw);
        }

        void leave(boolean happy) {
            this.happy = happy;
            state = State.LEAVING;
            List<Location> back = new ArrayList<>(route);
            Collections.reverse(back);
            follow(back);
            label();
            particles(happy ? Particle.HAPPY_VILLAGER : Particle.ANGRY_VILLAGER, happy ? 8 : 4);
        }

        private void particles(Particle particle, int count) {
            Location head = rider.getLocation().add(0, rider.getHeight() + 0.2, 0);
            head.getWorld().spawnParticle(particle, head, count, 0.3, 0.2, 0.3, 0);
        }

        /** Returns false once the rider is gone: walked out or removed by the server. */
        boolean move() {
            if (!mount.isValid() || !rider.isValid() || rider.getVehicle() != mount) return false;
            if (state == State.WAITING) {
                waitingTicks += 5;
                return true;
            }
            // The vindicator has no AI of its own: keep it looking where the pig is going.
            float yaw = mount.getLocation().getYaw();
            rider.setRotation(yaw, 0);
            rider.setBodyYaw(yaw);
            Location target = path.get(waypoint);
            if (mount.getLocation().distanceSquared(target) > 0.64) {
                movingTicks += 5;
                // A blocked route must not hold up the board clock: skip to the waypoint.
                if (movingTicks > 200) {
                    place(target);
                    return true;
                }
                if ((pathTicks -= 5) <= 0) {
                    restaurant.navigate(mount, target, speed);
                    pathTicks = 20;
                }
                return true;
            }
            if (waypoint + 1 < path.size()) {
                waypoint++;
                movingTicks = 0;
                pathTicks = 0;
                return true;
            }
            if (state == State.LEAVING) return false;
            // Early at the window: stand and wait for the arrival time on the board.
            stop(target.getYaw());
            return true;
        }

        void label() {
            String label =
                    switch (state) {
                        case COMING -> FeastKitchen.text("rider-coming", delivery.countdown());
                        case WAITING -> FeastKitchen.text("rider-waiting", delivery.countdown());
                        case LEAVING -> FeastKitchen.text(happy ? "rider-happy" : "rider-angry");
                    };
            if (label.equals(name)) return;
            name = label;
            rider.customName(LegacyText.component(label));
        }

        @Override
        public void close() {
            rider.remove();
            mount.remove();
        }
    }
}
