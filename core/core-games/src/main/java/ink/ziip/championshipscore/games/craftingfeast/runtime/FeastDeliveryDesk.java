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

/**
 * A restaurant's delivery counter. All restaurants race for the same order: this desk shows it,
 * holds the shelf and hands over the finished item, while {@link FeastDelivery} keeps the shared
 * clock and the places. Every shelf barrel opens the one shelf, so no barrel is the wrong one.
 */
final class FeastDeliveryDesk implements AutoCloseable {
    /** Assumed rider pace for the walk-in lead time; the race clock itself never waits. */
    private static final double RIDER_BLOCKS_PER_SECOND = 2.5;

    private static final double RIDER_SPEED = 0.45;
    private static final int HURRY_SECONDS = 15;

    private final FeastRestaurant restaurant;
    private final CraftingFeastSession area;
    private final CraftingFeastConfig config;
    private final FeastDelivery delivery;
    private final List<Block> slots = new ArrayList<>();
    private ItemDisplay icon;
    private TextDisplay shelfLabel;
    private Slot shelf;
    private final List<Location> route;
    private final int walkSeconds;
    private BlockFace shelfFront = BlockFace.NORTH;
    private Rider rider;
    private boolean warnedMisplaced;
    private boolean closed;
    int delivered;
    int lost;

    /** {@code delivery} is shared by every racing restaurant, or private to one lesson. */
    FeastDeliveryDesk(
            FeastRestaurant restaurant, CraftingFeastSession area, FeastDelivery delivery) {
        this.restaurant = restaurant;
        this.area = area;
        this.delivery = delivery;
        config = area.slot().getGameConfig();
        route = config.deliveryRouteLocations().stream().map(restaurant::at).toList();
        double length = 0;
        for (int i = 1; i < route.size(); i++) length += route.get(i - 1).distance(route.get(i));
        walkSeconds = (int) Math.ceil(length / RIDER_BLOCKS_PER_SECOND) + 2;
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
        }
        // Copy-local point: the label helper applies the restaurant offset itself.
        shelfLabel =
                restaurant.labelAt(
                        points.get(points.size() / 2),
                        FeastKitchen.text("delivery-slot-free"),
                        front);
        Location centre = points.getFirst().clone().add(points.getLast()).multiply(0.5);
        centre.setY(points.getFirst().getY() + 1);
        restaurant.labelAt(centre, FeastKitchen.text("delivery-area-label"), front);
    }

    // ------------------------------------------------------------------ clock

    /** The rider walks in just before an order opens, so a waiting rider means the race is on. */
    void tick(boolean second, boolean acceptingOrders) {
        if (closed) return;
        if (delivery.order() == null
                && acceptingOrders
                && rider == null
                && delivery.countdown() <= walkSeconds) rider = new Rider(route.getFirst());
        if (rider != null && !rider.move()) {
            rider.close();
            rider = null;
        }
        if (!second) return;
        if (rider != null) rider.label();
        if (shelf == null) return;
        refreshShelf();
        if (delivery.countdown() == HURRY_SECONDS && !restaurant.isLesson()) {
            restaurant.teamActionBar(FeastKitchen.text("delivery-hurry", HURRY_SECONDS));
            restaurant.teamSound(Sound.BLOCK_BELL_USE, 1.55f);
        }
    }

    private void refreshShelf() {
        boolean ready = filled();
        boolean wrong = !ready && misplaced();
        if (shelfLabel != null && shelfLabel.isValid())
            shelfLabel.text(LegacyText.component(shelfText(ready, wrong)));
        if (wrong && !warnedMisplaced) {
            restaurant.teamActionBar(
                    FeastKitchen.text("delivery-wrong-in-slot", shelf.order.number()));
            restaurant.teamSound(Sound.ENTITY_VILLAGER_NO, 0.85f);
        }
        warnedMisplaced = wrong;
    }

    private String shelfText(boolean ready, boolean wrong) {
        FeastRequest request = shelf.order.request();
        String status = statusBadge(ready, wrong);
        if (status.isEmpty())
            status =
                    request.clue()
                            ? FeastKitchen.text("board-clue-prefix")
                            : request.amount() > 1
                                    ? FeastKitchen.text("delivery-slot-amount", request.amount())
                                    : "";
        String number = FeastKitchen.text("delivery-slot-label", shelf.order.number());
        return status.isEmpty() ? number : number + " " + status;
    }

    private String statusBadge(boolean ready, boolean wrong) {
        if (ready) return FeastKitchen.text("delivery-ready");
        if (wrong) return FeastKitchen.text("delivery-misplaced");
        FeastRequest request = shelf.order.request();
        int matched = request.countMatching(Arrays.asList(shelf.getInventory().getContents()));
        return matched > 0 ? FeastKitchen.text("delivery-progress", matched, request.amount()) : "";
    }

    // ------------------------------------------------------------------- race

    /** The shared order opened. */
    void opened() {
        if (closed) return;
        clearShelf();
        FeastDelivery.Order order = delivery.order();
        shelf = new Slot(order);
        if (shelfLabel != null && shelfLabel.isValid())
            shelfLabel.text(LegacyText.component(shelfText(false, false)));
        spawnIcon(order.request());
        if (rider != null && rider.state == Rider.State.LEAVING) {
            rider.close();
            rider = null;
        }
        if (rider == null) rider = new Rider(route.getLast());
        rider.arrive();
        if (restaurant.telemetry != null) restaurant.telemetry.issued(order);
        restaurant.teamActionBar(
                FeastKitchen.text(
                        "delivery-new",
                        order.number(),
                        order.request().name(),
                        order.request().amount(),
                        delivery.countdown()));
        restaurant.teamSound(Sound.BLOCK_BELL_USE, 1.0f);
    }

    /** True once the open order lies complete on this restaurant's shelf. */
    boolean ready() {
        return !closed && shelf != null && filled();
    }

    /** The rider takes the order; {@code place} decides the bonus. */
    void finish(int place) {
        if (closed || shelf == null) return;
        FeastDelivery.Order order = shelf.order;
        int bonus = FeastDelivery.bonusPercent(place, config.getDeliveryBonusPercent());
        int points = order.request().deliveryPoints(bonus);
        Block barrel = slots.get(slots.size() / 2);
        if (order.request().clue()) shelf.returnClueSurplus(barrel);
        UUID prepper = shelf.credit.resolve(shelf.matching());
        if (prepper != null) restaurant.recordDeliveryPrep(prepper);
        clearShelf();
        delivered++;
        restaurant.award(points);
        if (restaurant.telemetry != null) restaurant.telemetry.delivered(place, points);
        restaurant.orderDone(points, barrel.getLocation().add(.5, 0, .5));
        if (!restaurant.isLesson())
            restaurant.teamMessage(
                    bonus > 0
                            ? FeastKitchen.text("delivery-placed", order.number(), place, bonus)
                            : FeastKitchen.text("delivery-base-only", order.number(), place));
        restaurant.onDeliveryCompleted();
        if (rider != null) rider.leave(true);
    }

    /** Another restaurant handed in the order this one is still working on. */
    void rivalFinished(String team, int place) {
        if (closed || shelf == null || place > FeastDelivery.BONUS_PLACES) return;
        int next =
                FeastDelivery.bonusPercent(delivery.nextPlace(), config.getDeliveryBonusPercent());
        restaurant.teamActionBar(
                next > 0
                        ? FeastKitchen.text("delivery-rival", team, place, next)
                        : FeastKitchen.text("delivery-rival-last", team, place));
    }

    /** The order closed; a restaurant that never handed it in loses nothing but the chance. */
    void expired() {
        if (closed || shelf == null) return;
        int number = shelf.order.number();
        clearShelf();
        lost++;
        if (restaurant.telemetry != null) restaurant.telemetry.missedDelivery();
        restaurant.teamActionBar(FeastKitchen.text("delivery-expired", number));
        restaurant.teamSound(Sound.ENTITY_VILLAGER_NO, 0.8f);
        if (rider != null) rider.leave(false);
    }

    private void spawnIcon(FeastRequest request) {
        Material material = request.clue() ? Material.KNOWLEDGE_BOOK : request.material();
        if (material == null || !material.isItem()) return;
        Block barrel = slots.get(slots.size() / 2);
        Location at = barrel.getLocation().add(0.5, 1.52, 0.5);
        at.setDirection(shelfFront.getDirection());
        icon =
                barrel.getWorld()
                        .spawn(
                                at,
                                ItemDisplay.class,
                                display -> {
                                    display.setPersistent(false);
                                    // Lies on the shelf like its label instead of turning with the
                                    // viewer.
                                    display.setBillboard(Display.Billboard.FIXED);
                                    display.setItemStack(new ItemStack(material));
                                    display.setTransformation(
                                            new Transformation(
                                                    new Vector3f(),
                                                    new AxisAngle4f(),
                                                    new Vector3f(0.46f, 0.46f, 0.46f),
                                                    new AxisAngle4f()));
                                });
    }

    /** The order this restaurant still has to hand in, or null. */
    FeastDelivery.Order order() {
        return shelf == null ? null : shelf.order;
    }

    int countdown() {
        return delivery.countdown();
    }

    boolean filled() {
        return shelf != null
                && shelf.order.request().fills(Arrays.asList(shelf.getInventory().getContents()));
    }

    boolean misplaced() {
        if (shelf == null) return false;
        for (var item : shelf.getInventory().getContents())
            if (item != null && !item.getType().isAir() && !shelf.order.request().matchesItem(item))
                return true;
        return false;
    }

    private void clearShelf() {
        if (icon != null) icon.remove();
        icon = null;
        if (shelf != null) shelf.discard();
        shelf = null;
        warnedMisplaced = false;
        if (shelfLabel != null && shelfLabel.isValid())
            shelfLabel.text(LegacyText.component(FeastKitchen.text("delivery-slot-free")));
    }

    // ---------------------------------------------------------------- players

    /** Opens the shelf; returns true when {@code block} belongs to this counter. */
    boolean interact(Player player, Block block) {
        if (closed || !slots.contains(block)) return false;
        if (shelf == null) {
            CoreMessages.sendActionBar(
                    player, LegacyText.component(FeastKitchen.text("delivery-slot-empty")));
            return true;
        }
        player.openInventory(shelf.getInventory());
        return true;
    }

    void recordSlotModification(Player player, Inventory inventory) {
        if (closed || shelf == null || inventory.getHolder() != shelf) return;
        shelf.credit.beforeAction(player.getUniqueId(), shelf.matching());
    }

    boolean canUse(Player player, Inventory inventory) {
        return shelf != null && inventory.getHolder() == shelf && area.canPlay(player);
    }

    boolean owns(Entity entity) {
        return rider != null && rider.owns(entity);
    }

    // ----------------------------------------------------------- presentation

    /**
     * The clock on the header, then this restaurant's ticket with the bonus still open to it, or
     * its place once it is done.
     */
    String boardText() {
        int width = FeastRestaurant.boardWidth();
        FeastDelivery.Order order = delivery.order();
        boolean open = order != null;
        boolean accepting = restaurant.acceptingDeliveries();
        int seconds = delivery.countdown();
        String state =
                open
                        ? FeastKitchen.text(
                                "board-seconds",
                                seconds > HURRY_SECONDS ? "<highlight>" : "<danger>",
                                seconds)
                        : accepting ? FeastKitchen.text("delivery-next", seconds) : "";
        String header = FeastBoardText.row(FeastKitchen.text("delivery-header"), state, width);
        if (!open)
            return header
                    + "\n"
                    + FeastKitchen.text(accepting ? "delivery-none" : "delivery-closed");
        int place = delivery.place(restaurant);
        String ticket;
        String prize;
        if (place > 0) {
            ticket =
                    FeastKitchen.text(
                            "delivery-ticket", order.number(), FeastKitchen.text("delivery-ready"));
            prize = FeastKitchen.text("delivery-place", place);
        } else {
            boolean ready = filled();
            ticket =
                    FeastKitchen.text(
                            "delivery-ticket",
                            order.number(),
                            shelf == null ? "" : statusBadge(ready, !ready && misplaced()));
            int bonus =
                    FeastDelivery.bonusPercent(
                            delivery.nextPlace(), config.getDeliveryBonusPercent());
            prize =
                    bonus > 0
                            ? FeastKitchen.text("delivery-prize", delivery.nextPlace(), bonus)
                            : FeastKitchen.text("delivery-prize-base");
        }
        return header
                + "\n"
                + FeastBoardText.row(ticket, prize, width)
                + "\n"
                + FeastKitchen.text("delivery-finished", delivery.finished());
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (icon != null) icon.remove();
        icon = null;
        if (shelf != null) shelf.discard();
        shelf = null;
        if (rider != null) rider.close();
        rider = null;
        if (slots != null) slots.clear();
        shelfLabel = null; // removed with the restaurant's other labels
    }

    /** The shelf compartment holding the open order's items. */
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
            if (state == State.WAITING) return true;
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
