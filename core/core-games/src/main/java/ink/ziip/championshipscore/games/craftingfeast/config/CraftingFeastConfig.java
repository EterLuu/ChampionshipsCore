package ink.ziip.championshipscore.games.craftingfeast.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.game.arena.RowArenaGrid;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.games.craftingfeast.mechanics.FeastVanillaRecipes;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastCluePricing;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastGuestProfile;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastPace;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastSupply;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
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

    @ConfigOption(path = "special-guests", nullable = true)
    private ConfigurationSection specialGuests;

    @ConfigOption(path = "vip-guests", nullable = true)
    private ConfigurationSection vipGuests;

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
    private ConfiguredLocation deliveryBoard;

    public Location getDeliveryBoard() {
        return resolveLocation(deliveryBoard);
    }

    public void setDeliveryBoard(Location value) {
        this.deliveryBoard = captureLocation(value);
    }

    /** Numbered delivery shelf barrels, in slot order; an empty list disables delivery. */
    @ConfigOption(path = "delivery-slots", nullable = true)
    private List<ConfiguredLocation> deliverySlots = new ArrayList<>();

    /** Rider waypoints: the first is where the rider appears, the last the pickup window. */
    @ConfigOption(path = "delivery-route", nullable = true)
    private List<ConfiguredLocation> deliveryRoute = new ArrayList<>();

    @ConfigOption(path = "delivery-first-seconds")
    private int deliveryFirstSeconds;

    @ConfigOption(path = "delivery-eta-seconds")
    private int deliveryEtaSeconds;

    @ConfigOption(path = "delivery-order-seconds")
    private int deliveryOrderSeconds;

    @ConfigOption(path = "delivery-max-orders")
    private int deliveryMaxOrders;

    @ConfigOption(path = "delivery-wait-seconds")
    private int deliveryWaitSeconds;

    @ConfigOption(path = "delivery-cooldown-seconds")
    private int deliveryCooldownSeconds;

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

    @ConfigOption(path = "resources", nullable = true)
    private ConfigurationSection resources;

    @ConfigOption(path = "supplies", nullable = true)
    private ConfigurationSection supplies;

    @ConfigOption(path = "workstations", nullable = true)
    private ConfigurationSection workstations;

    @ConfigOption(path = "trash-bins", nullable = true)
    private List<Vector> trashBins = new ArrayList<>();

    @ConfigOption(path = "requests", nullable = true)
    private ConfigurationSection requests;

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
                deliveryFirstSeconds,
                deliveryEtaSeconds,
                deliveryOrderSeconds,
                deliveryMaxOrders,
                deliveryWaitSeconds,
                deliveryCooldownSeconds);
    }

    public Location supplyLocation(FeastSupply supply) {
        return resolveLocation(supply.location());
    }

    public Map<Material, List<Vector>> resourcePoints() {
        return blockPoints(resources);
    }

    public Map<Material, List<Vector>> workstationPoints() {
        return blockPoints(workstations);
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

    private static Map<Material, List<Vector>> blockPoints(ConfigurationSection section) {
        if (section == null) return Map.of();
        Map<Material, List<Vector>> result = new LinkedHashMap<>();
        for (String key : section.getKeys(false)) {
            Material material = Material.matchMaterial(key);
            if (material == null || !material.isBlock() || material.isAir())
                throw new IllegalArgumentException("Invalid workspace block: " + key);
            List<Vector> points =
                    section.getList(key, List.of()).stream().map(VectorConfig::read).toList();
            if (points.isEmpty())
                throw new IllegalArgumentException("Missing workspace points: " + key);
            result.put(material, points);
        }
        return result;
    }

    public List<FeastSupply> supplyBarrels() {
        if (supplies == null) return List.of();
        List<FeastSupply> result = new ArrayList<>();
        for (String key : supplies.getKeys(false)) {
            ConfigurationSection supply =
                    Objects.requireNonNull(supplies.getConfigurationSection(key));
            ConfigurationSection items =
                    Objects.requireNonNull(supply.getConfigurationSection("items"));
            Map<Material, Integer> materials = new LinkedHashMap<>();
            for (String item : items.getKeys(false)) {
                Material material = Material.matchMaterial(item);
                if (material == null) throw new IllegalArgumentException("Invalid supply: " + item);
                materials.put(material, items.getInt(item));
            }
            result.add(
                    new FeastSupply(
                            supply.getString("name", key),
                            ConfiguredLocation.read(supply.get("location")),
                            materials));
        }
        return List.copyOf(result);
    }

    public List<FeastRequest> menu() {
        return menu(FeastVanillaRecipes.reachability(this));
    }

    public List<FeastRequest> menu(FeastVanillaRecipes.Reachability reachability) {
        List<FeastRequest> rawMenu = parseRequests(requests);
        if (rawMenu.isEmpty()) return rawMenu;
        List<FeastGuestProfile> rawSpecials = profiles(specialGuests, false);
        List<FeastGuestProfile> rawVips = profiles(vipGuests, true);
        Set<String> authoredIds = collectRequestIds(rawMenu, rawSpecials, rawVips);
        List<FeastRequest> combinedMenu =
                isSupplementOrders()
                        ? FeastOrderSupplement.supplementMenu(rawMenu, authoredIds, reachability)
                        : rawMenu;
        Set<String> reservedForGuests = new HashSet<>(authoredIds);
        combinedMenu.forEach(r -> reservedForGuests.add(r.id()));
        List<FeastGuestProfile> specials =
                isSupplementOrders()
                        ? FeastOrderSupplement.supplementSpecialGuests(
                                rawSpecials, reservedForGuests, reachability)
                        : rawSpecials;
        specials.forEach(g -> g.requests().forEach(r -> reservedForGuests.add(r.id())));
        List<FeastGuestProfile> vips =
                isSupplementOrders()
                        ? FeastOrderSupplement.supplementVipGuests(
                                rawVips, getVipBonusPercent(), reservedForGuests, reachability)
                        : rawVips;
        List<FeastRequest> extras = new ArrayList<>();
        specials.forEach(g -> extras.addAll(g.requests()));
        vips.forEach(g -> extras.addAll(g.requests()));
        Set<Material> rawAvailable =
                reachability != null && !reachability.raw().isEmpty()
                        ? reachability.raw()
                        : FeastVanillaRecipes.rawAvailableMaterials(this);
        Set<Material> reachableAvailable =
                reachability != null ? reachability.available() : Set.of();
        return FeastCluePricing.calibrateMenu(
                combinedMenu, extras, rawAvailable, reachableAvailable);
    }

    public static List<FeastRequest> parseRequests(ConfigurationSection section) {
        if (section == null) return List.of();
        List<FeastRequest> result = new ArrayList<>();
        for (String key : section.getKeys(false)) {
            ConfigurationSection request =
                    Objects.requireNonNull(section.getConfigurationSection(key));
            boolean clue = request.contains("answers");
            if (clue && (request.contains("material") || !request.isString("name")))
                throw new IllegalArgumentException("Clue needs a description and answers: " + key);
            List<?> names =
                    clue
                            ? request.getList("answers", List.of())
                            : List.of(request.getString("material", ""));
            Set<Material> answers = EnumSet.noneOf(Material.class);
            for (Object entry : names) {
                Material material =
                        entry instanceof String name ? Material.matchMaterial(name) : null;
                if (material == null)
                    throw new IllegalArgumentException("Invalid answer for " + key + ": " + entry);
                answers.add(material);
            }
            result.add(
                    new FeastRequest(
                            key,
                            request.getString("name", key),
                            answers,
                            clue,
                            request.getInt("amount", 1),
                            request.getInt("points"),
                            request.getString("profession"),
                            request.getString("biome")));
        }
        return List.copyOf(result);
    }

    public List<FeastGuestProfile> specialGuestList() {
        return specialGuestList(FeastVanillaRecipes.reachability(this));
    }

    public List<FeastGuestProfile> specialGuestList(FeastVanillaRecipes.Reachability reachability) {
        List<FeastGuestProfile> rawSpecials = profiles(specialGuests, false);
        if (!isSupplementOrders() || rawSpecials.isEmpty()) return rawSpecials;
        List<FeastRequest> rawMenu = parseRequests(requests);
        if (rawMenu.isEmpty()) return rawSpecials;
        List<FeastGuestProfile> rawVips = profiles(vipGuests, true);
        Set<String> reserved = collectRequestIds(rawMenu, rawSpecials, rawVips);
        FeastOrderSupplement.supplementMenu(rawMenu, reserved, reachability)
                .forEach(r -> reserved.add(r.id()));
        return FeastOrderSupplement.supplementSpecialGuests(rawSpecials, reserved, reachability);
    }

    public List<FeastGuestProfile> vipGuestList() {
        return vipGuestList(FeastVanillaRecipes.reachability(this));
    }

    public List<FeastGuestProfile> vipGuestList(FeastVanillaRecipes.Reachability reachability) {
        List<FeastGuestProfile> rawVips = profiles(vipGuests, true);
        if (!isSupplementOrders() || rawVips.isEmpty()) return rawVips;
        List<FeastRequest> rawMenu = parseRequests(requests);
        if (rawMenu.isEmpty()) return rawVips;
        List<FeastGuestProfile> rawSpecials = profiles(specialGuests, false);
        Set<String> reserved = collectRequestIds(rawMenu, rawSpecials, rawVips);
        FeastOrderSupplement.supplementMenu(rawMenu, reserved, reachability)
                .forEach(r -> reserved.add(r.id()));
        FeastOrderSupplement.supplementSpecialGuests(rawSpecials, reserved, reachability)
                .forEach(g -> g.requests().forEach(r -> reserved.add(r.id())));
        return FeastOrderSupplement.supplementVipGuests(
                rawVips, getVipBonusPercent(), reserved, reachability);
    }

    private static Set<String> collectRequestIds(
            List<FeastRequest> menu,
            List<FeastGuestProfile> specials,
            List<FeastGuestProfile> vips) {
        Set<String> ids = new HashSet<>();
        menu.forEach(r -> ids.add(r.id()));
        specials.forEach(g -> g.requests().forEach(r -> ids.add(r.id())));
        vips.forEach(g -> g.requests().forEach(r -> ids.add(r.id())));
        return ids;
    }

    private List<FeastGuestProfile> profiles(ConfigurationSection section, boolean vip) {
        if (section == null) return List.of();
        List<FeastGuestProfile> result = new ArrayList<>();
        for (String key : section.getKeys(false)) {
            ConfigurationSection guest =
                    Objects.requireNonNull(section.getConfigurationSection(key));
            ConfigurationSection orders = guest.getConfigurationSection("requests");
            String entity = vip ? "VILLAGER" : guest.getString("entity", "");
            if (!vip && "VILLAGER".equals(entity))
                throw new IllegalArgumentException(
                        "Villager profiles belong in vip-guests: " + key);
            result.add(
                    new FeastGuestProfile(
                            key,
                            guest.getString("name", key),
                            entity,
                            vip ? getVipBonusPercent() : guest.getInt("bonus-percent"),
                            orders == null ? List.of() : parseRequests(orders)));
        }
        return List.copyOf(result);
    }

    /** Every request a guest can make, for reachability and stack-size checks. */
    public List<FeastRequest> allRequests() {
        FeastVanillaRecipes.Reachability reachability = FeastVanillaRecipes.reachability(this);
        List<FeastRequest> result = new ArrayList<>(menu(reachability));
        specialGuestList(reachability).forEach(guest -> result.addAll(guest.requests()));
        vipGuestList(reachability).forEach(guest -> result.addAll(guest.requests()));
        return List.copyOf(result);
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

    private static Vector blockPosition(ConfiguredLocation point) {
        Vector vector = point.toVector();
        return new Vector(vector.getBlockX(), vector.getBlockY(), vector.getBlockZ());
    }

    public void validate() {
        if (copyOrigin == null
                || copyStep == null
                || copySize == null
                || spawn == null
                || entrance == null
                || aisle == null
                || orderCounter == null
                || orderBoard == null
                || spectatorSpawnPoint == null)
            throw new IllegalArgumentException("Missing required Crafting Feast locations");
        int seatCount = seats == null ? 0 : seats.size();
        int queueCount = queue == null ? 0 : queue.size();
        if (getTimer() < 30
                || getTimer() > 3600
                || restaurants < 1
                || restaurants > 16
                || arrivalSeconds < 5
                || patienceSeconds < 10
                || maximumTip < 0
                || maximumTip > 1000
                || vipEvery < 0
                || vipEvery > 100
                || vipPatiencePercent < 30
                || vipPatiencePercent > 100
                || getVipBonusPercent() < 0
                || getVipBonusPercent() > 300
                || arrivalStartPercent < 20
                || arrivalStartPercent > 400
                || arrivalPeakPercent < arrivalStartPercent
                || arrivalPeakPercent > 400
                || arrivalPeakSeconds < 0
                || arrivalPeakSeconds > 3600
                || seatCount == 0
                || seatCount + privateSeatCount() > 128
                || queueCount > MAX_QUEUE
                || specialChancePercent < 0
                || specialChancePercent > 50
                || workstationPoints().isEmpty())
            throw new IllegalArgumentException("Invalid Crafting Feast timing/capacity");
        // Adjacent restaurants may share a barrier plane, but it must not enter either interior.
        ink.ziip.championshipscore.core.game.arena.ArenaPreparer.validateNonOverlappingCopies(
                grid(), restaurants, copySize.clone().add(new Vector(1, 1, 1)));
        List<ConfiguredLocation> locations =
                new ArrayList<>(
                        List.of(
                                spawn,
                                entrance,
                                aisle,
                                orderCounter,
                                orderBoard,
                                spectatorSpawnPoint));
        var allSeats = new ArrayList<>(points(seats));
        allSeats.addAll(points(privateSeats));
        locations.addAll(allSeats);
        Set<Vector> chairs = new HashSet<>();
        for (ConfiguredLocation seat : allSeats)
            if (!chairs.add(blockPosition(seat)))
                throw new IllegalArgumentException("Duplicate Crafting Feast seat: " + seat);
        locations.addAll(points(queue));
        List<ConfiguredLocation> waiting = new ArrayList<>(points(queue));
        waiting.add(orderCounter);
        for (int i = 0; i < waiting.size(); i++)
            for (int j = i + 1; j < waiting.size(); j++)
                if (waiting.get(i).toVector().distanceSquared(waiting.get(j).toVector()) < 2.25)
                    throw new IllegalArgumentException(
                            "Customer queue points must be 1.5 blocks apart");
        Set<org.bukkit.util.Vector> occupied = new HashSet<>();
        List<ConfiguredLocation> blocks = new ArrayList<>();
        resourcePoints().values().stream()
                .flatMap(List::stream)
                .map(CraftingFeastConfig::blockPoint)
                .forEach(blocks::add);
        workstationPoints().values().stream()
                .flatMap(List::stream)
                .map(CraftingFeastConfig::blockPoint)
                .forEach(blocks::add);
        points(trashBins).stream().map(CraftingFeastConfig::blockPoint).forEach(blocks::add);
        supplyBarrels().forEach(s -> blocks.add(s.location()));
        if (isDeliveryEnabled()) {
            if (deliveryBoard == null
                    || deliverySlots.size() > 9
                    || deliveryRoute == null
                    || deliveryRoute.size() < 2
                    || getDeliveryBonusPercent() < 0
                    || getDeliveryBonusPercent() > 300)
                throw new IllegalArgumentException("Invalid Crafting Feast delivery counter");
            deliveryTiming(); // throws on an invalid timeline
            blocks.addAll(points(deliverySlots));
            locations.add(deliveryBoard);
            locations.addAll(points(deliveryRoute));
        }
        for (ConfiguredLocation block : blocks)
            if (!occupied.add(blockPosition(block)))
                throw new IllegalArgumentException("Overlapping workspace points: " + block);
        locations.addAll(blocks);
        for (Material material : workstationPoints().keySet())
            if (!Set.of(
                            Material.CRAFTING_TABLE,
                            Material.FURNACE,
                            Material.SMOKER,
                            Material.BLAST_FURNACE,
                            Material.STONECUTTER,
                            Material.CHEST,
                            Material.BARREL)
                    .contains(material))
                throw new IllegalArgumentException("Unsupported workstation: " + material);
        for (ConfiguredLocation location : locations) {
            if (location == null
                    || !org.bukkit.util.BoundingBox.of(copyOrigin, copyOrigin.clone().add(copySize))
                            .contains(location.acceptWorld(runtimeWorldName()).toVector()))
                throw new IllegalArgumentException(
                        "Crafting Feast point outside restaurant: " + location);
        }
        if (menu().isEmpty()) throw new IllegalArgumentException("Empty Crafting Feast menu");
        Set<String> ids = new HashSet<>();
        for (FeastRequest request : allRequests()) {
            if (!ids.add(request.id()))
                throw new IllegalArgumentException("Duplicate request id: " + request.id());
            if (request.answers().stream()
                    .anyMatch(item -> !item.isItem() || request.amount() > item.getMaxStackSize()))
                throw new IllegalArgumentException(
                        "Invalid request item or stack size: " + request.id());
            if (request.profession() != null
                    && org.bukkit.Registry.VILLAGER_PROFESSION.get(
                                    org.bukkit.NamespacedKey.minecraft(request.profession()))
                            == null)
                throw new IllegalArgumentException("Unknown villager profession: " + request.id());
            if (request.biome() != null
                    && org.bukkit.Registry.VILLAGER_TYPE.get(
                                    org.bukkit.NamespacedKey.minecraft(request.biome()))
                            == null)
                throw new IllegalArgumentException("Unknown villager biome: " + request.id());
        }
    }

    @Override
    public boolean isPrepareReady() {
        if (!super.isPrepareReady() || !isPrepareWorldBuilt()) return false;
        try {
            validate();
            ink.ziip.championshipscore.games.craftingfeast.mechanics.FeastVanillaRecipes.validate(
                    this);
            return true;
        } catch (RuntimeException failure) {
            return false;
        }
    }

    public File restaurantSchematicFile() {
        return new File(mapAssetsDir(), "restaurant.schem");
    }

    @Override
    public FormalCapacity formalCapacity(int selectedArenas) {
        return FormalCapacity.teams(Math.min(restaurants, selectedArenas), "replication.count");
    }
}
