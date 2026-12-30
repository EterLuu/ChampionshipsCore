package ink.ziip.championshipscore.games.craftingfeast.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.games.craftingfeast.mechanics.FeastVanillaRecipes;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastPace;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastSupply;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.util.Vector;

import java.io.File;
import java.util.*;

@Getter
@Setter
public final class CraftingFeastConfig extends BaseGameConfig {
    /**
     * Queue points a map may define. Guests are not capped by a count: a restaurant takes a guest
     * while a seat is free and the line still has a spot, and arrivals are paced by the flow.
     */
    public static final int MAX_QUEUE = 32;

    public static final int LATEST_VERSION = 2;

    private final String resourceName = "craftingfeast/map.yml";
    private final String folderName = "games/craftingfeast/";

    /** Runs the interactive beginner lesson in each team's restaurant during the introduction. */
    @ConfigOption(path = "tutorial-enabled")
    private boolean tutorialEnabled = true;

    /** Merges reachable dishes, riddles and visitor profiles from the bundled order pool. */
    @ConfigOption(path = "supplement-orders", nullable = true)
    private Boolean supplementOrders;

    public boolean isSupplementOrders() {
        return supplementOrders == null || supplementOrders;
    }

    @ConfigOption(path = "replication.count")
    private int restaurants;

    @ConfigOption(path = "arrival-seconds")
    private int arrivalSeconds;

    @ConfigOption(path = "patience-seconds")
    private int patienceSeconds;

    @ConfigOption(path = "maximum-tip")
    private int maximumTip;

    @ConfigOption(path = "vip-every")
    private int vipEvery;

    @ConfigOption(path = "vip-patience-percent")
    private int vipPatiencePercent;

    @ConfigOption(path = "vip-bonus-percent", nullable = true)
    private Integer vipBonusPercent;

    public int getVipBonusPercent() {
        return vipBonusPercent == null
                ? games().craftingFeast().scoring().defaultVipBonusPercent()
                : vipBonusPercent;
    }

    @ConfigOption(path = "arrival-start-percent")
    private int arrivalStartPercent;

    @ConfigOption(path = "arrival-peak-percent")
    private int arrivalPeakPercent;

    @ConfigOption(path = "arrival-peak-seconds")
    private int arrivalPeakSeconds;

    @ConfigOption(path = "special-chance-percent")
    private int specialChancePercent;

    @ConfigOption(path = "replication.origin", nullable = true)
    private Vector copyOrigin;

    @ConfigOption(path = "replication.step", nullable = true)
    private Vector copyStep;

    @ConfigOption(path = "replication.size", nullable = true)
    private Vector copySize;

    @ConfigOption(path = "spawn", nullable = true)
    private ConfiguredLocation spawn;

    public Location getSpawn() {
        return resolveLocation(spawn);
    }

    public void setSpawn(Location value) {
        this.spawn = captureLocation(value);
    }

    @ConfigOption(path = "entrance", nullable = true)
    private ConfiguredLocation entrance;

    public Location getEntrance() {
        return resolveLocation(entrance);
    }

    public void setEntrance(Location value) {
        this.entrance = captureLocation(value);
    }

    @ConfigOption(path = "aisle", nullable = true)
    private ConfiguredLocation aisle;

    public Location getAisle() {
        return resolveLocation(aisle);
    }

    public void setAisle(Location value) {
        this.aisle = captureLocation(value);
    }

    @ConfigOption(path = "order-counter", nullable = true)
    private ConfiguredLocation orderCounter;

    public Location getOrderCounter() {
        return resolveLocation(orderCounter);
    }

    public void setOrderCounter(Location value) {
        this.orderCounter = captureLocation(value);
    }

    @ConfigOption(path = "order-board", nullable = true)
    private ConfiguredLocation orderBoard;

    public Location getOrderBoard() {
        return resolveLocation(orderBoard);
    }

    public void setOrderBoard(Location value) {
        this.orderBoard = captureLocation(value);
    }

    @ConfigOption(path = "queue", nullable = true)
    private List<ConfiguredLocation> queue = new ArrayList<>();

    @ConfigOption(path = "delivery-board", nullable = true)
    @Setter(lombok.AccessLevel.NONE)
    private ConfiguredLocation deliveryBoard;

    public Location getDeliveryBoard() {
        return resolveLocation(deliveryBoard);
    }

    /** Delivery shelf barrels, all opening the same shelf; an empty list disables delivery. */
    @ConfigOption(path = "delivery-slots", nullable = true)
    private List<ConfiguredLocation> deliverySlots = new ArrayList<>();

    /** Rider waypoints: the first is where the rider appears, the last the pickup window. */
    @ConfigOption(path = "delivery-route", nullable = true)
    private List<ConfiguredLocation> deliveryRoute = new ArrayList<>();

    @ConfigOption(path = "delivery-first-seconds")
    private int deliveryFirstSeconds;

    /** Time to hand in a delivery order before it closes for every restaurant. */
    @ConfigOption(path = "delivery-wait-seconds")
    private int deliveryWaitSeconds;

    @ConfigOption(path = "delivery-cooldown-seconds")
    private int deliveryCooldownSeconds;

    /** Bonus for the first restaurant; it falls in even steps down to the sixth. */
    @ConfigOption(path = "delivery-bonus-percent", nullable = true)
    private Integer deliveryBonusPercent;

    public int getDeliveryBonusPercent() {
        return deliveryBonusPercent == null
                ? games().craftingFeast().scoring().defaultDeliveryBonusPercent()
                : deliveryBonusPercent;
    }

    @ConfigOption(path = "spawns.spectator", nullable = true)
    private ConfiguredLocation spectatorSpawnPoint;

    public Location getSpectatorSpawnPoint() {
        return resolveLocation(spectatorSpawnPoint);
    }

    public void setSpectatorSpawnPoint(Location value) {
        this.spectatorSpawnPoint = captureLocation(value);
    }

    @ConfigOption(path = "seats", nullable = true)
    private List<ConfiguredLocation> seats = new ArrayList<>();

    @ConfigOption(path = "private-seats", nullable = true)
    private List<ConfiguredLocation> privateSeats = new ArrayList<>();

    @ConfigOption(path = "trash-bins", nullable = true)
    private List<Vector> trashBins = new ArrayList<>();

    @Setter(lombok.AccessLevel.NONE)
    @lombok.experimental.Accessors(fluent = true)
    private Map<Material, List<Vector>> resourcePoints = Map.of();

    @Setter(lombok.AccessLevel.NONE)
    @lombok.experimental.Accessors(fluent = true)
    private Map<Material, List<Vector>> workstationPoints = Map.of();

    @Setter(lombok.AccessLevel.NONE)
    @lombok.experimental.Accessors(fluent = true)
    private List<FeastSupply> supplyBarrels = List.of();

    @Getter(lombok.AccessLevel.NONE)
    @Setter(lombok.AccessLevel.NONE)
    private FeastMenu authoredMenu;

    public CraftingFeastConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public GameTypeEnum gameType() {
        return GameTypeEnum.CraftingFeast;
    }

    @Override
    public int getLatestVersion() {
        return LATEST_VERSION;
    }

    @Override
    public Vector getAreaPos1() {
        return copyOrigin == null ? null : copyOrigin.clone();
    }

    @Override
    public Vector getAreaPos2() {
        if (copyOrigin == null || copyStep == null || copySize == null || restaurants < 1)
            return null;
        return grid().origin(restaurants - 1).add(copySize);
    }

    public RowArenaGrid grid() {
        Vector origin = copyOrigin == null ? new Vector() : copyOrigin;
        Vector step = copyStep == null ? new Vector(64, 0, 0) : copyStep;
        return new RowArenaGrid(origin, step);
    }

    public Location at(Location location, int restaurant) {
        return location.clone().add(grid().delta(restaurant));
    }

    /** Main-hall seats followed by private-room seats; see {@link #privateSeatCount()}. */
    public List<Location> seatLocations() {
        List<Location> result = new ArrayList<>();
        if (seats != null) seats.stream().map(this::resolveLocation).forEach(result::add);
        if (privateSeats != null)
            privateSeats.stream().map(this::resolveLocation).forEach(result::add);
        return List.copyOf(result);
    }

    public int privateSeatCount() {
        return privateSeats == null ? 0 : privateSeats.size();
    }

    public List<Location> queueLocations() {
        if (queue == null) return List.of();
        return queue.stream().map(this::resolveLocation).toList();
    }

    public boolean isDeliveryEnabled() {
        return deliverySlots != null && !deliverySlots.isEmpty();
    }

    public List<Location> deliverySlotLocations() {
        if (deliverySlots == null) return List.of();
        return deliverySlots.stream().map(this::resolveLocation).toList();
    }

    public List<Location> deliveryRouteLocations() {
        if (deliveryRoute == null) return List.of();
        return deliveryRoute.stream().map(this::resolveLocation).toList();
    }

    public FeastDelivery.Timing deliveryTiming() {
        return new FeastDelivery.Timing(
                deliveryFirstSeconds, deliveryWaitSeconds, deliveryCooldownSeconds);
    }

    public Location supplyLocation(FeastSupply supply) {
        return resolveLocation(supply.location());
    }

    public Map<Material, List<Location>> resourceLocations() {
        return liveBlocks(resourcePoints());
    }

    public Map<Material, List<Location>> workstationLocations() {
        return liveBlocks(workstationPoints());
    }

    public List<Location> trashBinLocations() {
        return liveBlocks(points(trashBins));
    }

    private List<Location> liveBlocks(List<Vector> points) {
        return points.stream()
                .map(CraftingFeastConfig::blockPoint)
                .map(this::resolveLocation)
                .toList();
    }

    private Map<Material, List<Location>> liveBlocks(Map<Material, List<Vector>> points) {
        Map<Material, List<Location>> result = new LinkedHashMap<>();
        points.forEach((material, locations) -> result.put(material, liveBlocks(locations)));
        return result;
    }

    public FeastMenu menu() {
        return menu(FeastVanillaRecipes.reachability(this));
    }

    public FeastMenu menu(FeastVanillaRecipes.Reachability reachability) {
        return authoredMenu.resolve(reachability, isSupplementOrders(), getVipBonusPercent());
    }

    public FeastPace pace() {
        return new FeastPace(
                arrivalSeconds,
                arrivalStartPercent,
                arrivalPeakPercent,
                arrivalPeakSeconds,
                getTimer());
    }

    public void validateHeight(org.bukkit.World world) {
        for (int i = 0; i < restaurants; i++) {
            int floor = grid().origin(i).getBlockY();
            if (floor < world.getMinHeight()
                    || floor + copySize.getBlockY() >= world.getMaxHeight())
                throw new IllegalArgumentException("Crafting Feast enclosure outside world height");
        }
    }

    private static <T> List<T> points(List<T> rows) {
        return rows == null ? List.of() : rows;
    }

    private static ConfiguredLocation blockPoint(Vector v) {
        return new ConfiguredLocation(null, v.getX(), v.getY(), v.getZ(), 0, 0);
    }

    @Override
    protected void readSettings(MapSettings settings) {
        if (getTimer() < 30 || getTimer() > 3600) settings.reject("timer");
        if (restaurants < 1 || restaurants > 16) settings.reject("replication.count");
        if (arrivalSeconds < 5) settings.reject("arrival-seconds");
        if (patienceSeconds < 10) settings.reject("patience-seconds");
        if (maximumTip < 0 || maximumTip > 1000) settings.reject("maximum-tip");
        if (vipEvery < 0 || vipEvery > 100) settings.reject("vip-every");
        if (vipPatiencePercent < 30 || vipPatiencePercent > 100)
            settings.reject("vip-patience-percent");
        if (getVipBonusPercent() < 0 || getVipBonusPercent() > 300)
            settings.reject("vip-bonus-percent");
        if (arrivalStartPercent < 20 || arrivalStartPercent > 400)
            settings.reject("arrival-start-percent");
        if (arrivalPeakPercent < arrivalStartPercent || arrivalPeakPercent > 400)
            settings.reject("arrival-peak-percent");
        if (arrivalPeakSeconds < 0 || arrivalPeakSeconds > 3600)
            settings.reject("arrival-peak-seconds");
        if (specialChancePercent < 0 || specialChancePercent > 50)
            settings.reject("special-chance-percent");
        if (points(seats).isEmpty() || points(seats).size() + privateSeatCount() > 128)
            settings.reject("seats");
        if (points(queue).size() > MAX_QUEUE) settings.reject("queue");

        var workspace = new FeastWorkspace(settings, copyOrigin, copySize, runtimeWorldName());
        if (copyStep == null) settings.reject("replication.step");
        else if (copyOrigin != null && copySize != null && restaurants > 0 && restaurants <= 16) {
            // Neighbouring enclosures may share their outer barrier plane.
            settings.read(
                    "replication.step",
                    raw -> {
                        ArenaPreparer.validateNonOverlappingCopies(
                                grid(), restaurants, copySize.clone().add(new Vector(1, 1, 1)));
                        return copyStep;
                    });
        }
        workspace.point("spawn", spawn);
        workspace.point("entrance", entrance);
        workspace.point("aisle", aisle);
        workspace.point("order-counter", orderCounter);
        workspace.point("order-board", orderBoard);
        workspace.point("spawns.spectator", spectatorSpawnPoint);
        workspace.seats("seats", points(seats));
        workspace.seats("private-seats", points(privateSeats));
        workspace.queue(points(queue), orderCounter);
        resourcePoints = workspace.blocks("resources");
        workstationPoints = workspace.blocks("workstations");
        if (workstationPoints.isEmpty()) settings.reject("workstations");
        for (int i = 0; i < points(trashBins).size(); i++)
            workspace.block(settings, "trash-bins[" + i + "]", trashBins.get(i));
        supplyBarrels = workspace.supplies();
        if (isDeliveryEnabled()) readDelivery(settings, workspace);

        authoredMenu = FeastMenu.read(settings, getVipBonusPercent());
        var recipes = FeastVanillaRecipes.reachability(this);
        menu(recipes).validate(settings, recipes);
    }

    private void readDelivery(MapSettings settings, FeastWorkspace workspace) {
        if (deliverySlots.size() > 9) settings.reject("delivery-slots");
        if (points(deliveryRoute).size() < 2) settings.reject("delivery-route");
        if (getDeliveryBonusPercent() < 0 || getDeliveryBonusPercent() > 300)
            settings.reject("delivery-bonus-percent");
        if (deliveryFirstSeconds < 1 || deliveryFirstSeconds > 3600)
            settings.reject("delivery-first-seconds");
        if (deliveryWaitSeconds < 10 || deliveryWaitSeconds > 600)
            settings.reject("delivery-wait-seconds");
        if (deliveryCooldownSeconds < 1 || deliveryCooldownSeconds > 600)
            settings.reject("delivery-cooldown-seconds");
        workspace.point("delivery-board", deliveryBoard);
        for (int i = 0; i < deliverySlots.size(); i++) {
            String key = "delivery-slots[" + i + "]";
            workspace.point(key, deliverySlots.get(i));
            workspace.block(settings, key, deliverySlots.get(i).toVector());
        }
        for (int i = 0; i < points(deliveryRoute).size(); i++)
            workspace.point("delivery-route[" + i + "]", deliveryRoute.get(i));
    }

    @Override
    public boolean isPrepareReady() {
        return super.isPrepareReady() && isPrepareWorldBuilt();
    }

    public File restaurantSchematicFile() {
        return new File(mapAssetsDir(), "restaurant.schem");
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        return FormalCapacity.teams(Math.min(restaurants, selectedArenas), "replication.count");
    }
}
