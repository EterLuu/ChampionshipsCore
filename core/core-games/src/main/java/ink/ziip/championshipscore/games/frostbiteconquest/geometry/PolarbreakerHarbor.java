package ink.ziip.championshipscore.games.frostbiteconquest.geometry;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.mechanics.ConquestWorks;
import ink.ziip.championshipscore.games.frostbiteconquest.mechanics.ConquestWorks.PlanarSpan;

import org.bukkit.Difficulty;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Procedural builder for the flagship 384x320 single-layer Frostbite Conquest venue {@code
 * polarbreaker_harbor}.
 *
 * <p>Architectural invariant: inside the playable arena {@code [-192..192] x [-160..160]}, every
 * {@code (X, Z)} column has at most one walkable elevation (zero Y-axis vertical layer stacking).
 * Non-walkable structures fill solidly from floor level and terminate with a barrier cap so roofs
 * and props never create a second walkable storey.
 */
public final class PolarbreakerHarbor {
    public static final String PRESET = "polarbreaker_harbor";
    public static final String PRESET_WORLD = "conquest_polarbreaker_harbor";

    public static final int MIN_X = -192;
    public static final int MAX_X = 192;
    public static final int MIN_Z = -160;
    public static final int MAX_Z = 160;

    public static final int SCENIC_MIN_X = -224;
    public static final int SCENIC_MAX_X = 224;
    public static final int SCENIC_MIN_Z = -192;
    public static final int SCENIC_MAX_Z = 192;

    public static final int BASE_Y = 63;
    public static final int WATER_Y = 65;
    public static final int HARBOR_FLOOR_Y = 69;
    public static final int SPAWN_TERRACE_Y = 72;

    @FunctionalInterface
    public interface BlockCanvas {
        void set(int x, int y, int z, Material material);
    }

    public record Point2D(int x, int z, float yaw) {}

    private record DistrictTheme(
            Material plazaA,
            Material plazaB,
            Material roadTrim,
            Material wallBase,
            Material wallMain,
            Material wallAccent,
            Material roofMain,
            Material roofTrim,
            Material metalMain,
            Material metalTrim,
            Material lightBlock,
            Material glassScreen,
            Material cargoA,
            Material cargoB) {}

    private static final DistrictTheme OIL_YARD =
            new DistrictTheme(
                    Material.POLISHED_DEEPSLATE,
                    Material.ANDESITE,
                    Material.POLISHED_BLACKSTONE_BRICKS,
                    Material.BLACKSTONE,
                    Material.TERRACOTTA,
                    Material.ORANGE_TERRACOTTA,
                    Material.WAXED_EXPOSED_CUT_COPPER,
                    Material.WAXED_EXPOSED_CHISELED_COPPER,
                    Material.IRON_BLOCK,
                    Material.RAW_IRON_BLOCK,
                    Material.OCHRE_FROGLIGHT,
                    Material.ORANGE_STAINED_GLASS,
                    Material.YELLOW_TERRACOTTA,
                    Material.COAL_BLOCK);

    private static final DistrictTheme BOILER_WORKS =
            new DistrictTheme(
                    Material.TUFF_BRICKS,
                    Material.POLISHED_ANDESITE,
                    Material.DEEPSLATE_BRICKS,
                    Material.POLISHED_BASALT,
                    Material.BRICKS,
                    Material.MUD_BRICKS,
                    Material.WAXED_CUT_COPPER,
                    Material.WAXED_CHISELED_COPPER,
                    Material.WAXED_COPPER_BLOCK,
                    Material.RAW_COPPER_BLOCK,
                    Material.SHROOMLIGHT,
                    Material.TINTED_GLASS,
                    Material.GRANITE,
                    Material.POLISHED_GRANITE);

    private static final DistrictTheme GLACIER_SHIPYARD =
            new DistrictTheme(
                    Material.STONE_BRICKS,
                    Material.POLISHED_TUFF,
                    Material.DARK_PRISMARINE,
                    Material.DEEPSLATE_TILES,
                    Material.PRISMARINE_BRICKS,
                    Material.CYAN_TERRACOTTA,
                    Material.WAXED_WEATHERED_CUT_COPPER,
                    Material.WAXED_WEATHERED_CHISELED_COPPER,
                    Material.WAXED_WEATHERED_COPPER,
                    Material.LODESTONE,
                    Material.SEA_LANTERN,
                    Material.LIGHT_BLUE_STAINED_GLASS,
                    Material.SPRUCE_LOG,
                    Material.BARREL);

    private static final DistrictTheme POLAR_PORT_TOWN =
            new DistrictTheme(
                    Material.COBBLESTONE,
                    Material.POLISHED_DIORITE,
                    Material.MOSSY_STONE_BRICKS,
                    Material.SPRUCE_WOOD,
                    Material.WHITE_TERRACOTTA,
                    Material.BLUE_TERRACOTTA,
                    Material.DARK_OAK_PLANKS,
                    Material.SPRUCE_PLANKS,
                    Material.STRIPPED_DARK_OAK_LOG,
                    Material.CALCITE,
                    Material.PEARLESCENT_FROGLIGHT,
                    Material.WHITE_STAINED_GLASS,
                    Material.HAY_BLOCK,
                    Material.DRIED_KELP_BLOCK);

    public static final List<Point2D> OBJECTIVES =
            List.of(
                    // Sector 0: West-North (North Oil Yard A/B/C; C is central equidistant rollout
                    // site)
                    new Point2D(-132, -96, 0f),
                    new Point2D(-64, -96, 0f),
                    new Point2D(-98, -54, 0f),
                    // Sector 1: West-South (Geothermal Boiler Works A/B/C)
                    new Point2D(-132, 96, 180f),
                    new Point2D(-64, 96, 180f),
                    new Point2D(-98, 54, 180f),
                    // Sector 2: East-North (Glacier Shipyard A/B/C)
                    new Point2D(132, -96, 0f),
                    new Point2D(64, -96, 0f),
                    new Point2D(98, -54, 0f),
                    // Sector 3: East-South (Polar Port Town A/B/C)
                    new Point2D(132, 96, 180f),
                    new Point2D(64, 96, 180f),
                    new Point2D(98, 54, 180f),
                    // Port (West) & Starboard (East) Icebreaker Overdrive Deck Cores
                    new Point2D(-44, 0, 0f),
                    new Point2D(44, 0, 0f));

    public static final List<Point2D> SPAWNS =
            List.of(
                    // Sector 0 (West-North): symmetric staging arc around C(-98, -54)
                    // (85.5m..91.6m!)
                    new Point2D(-146, -142, -25f),
                    new Point2D(-114, -148, -10f),
                    new Point2D(-82, -148, 10f),
                    new Point2D(-50, -142, 25f),
                    // Sector 1 (West-South)
                    new Point2D(-146, 142, -155f),
                    new Point2D(-114, 148, -170f),
                    new Point2D(-82, 148, 170f),
                    new Point2D(-50, 142, 155f),
                    // Sector 2 (East-North)
                    new Point2D(146, -142, 25f),
                    new Point2D(114, -148, 10f),
                    new Point2D(82, -148, -10f),
                    new Point2D(50, -142, -25f),
                    // Sector 3 (East-South)
                    new Point2D(146, 142, 155f),
                    new Point2D(114, 148, 170f),
                    new Point2D(82, 148, -170f),
                    new Point2D(50, 142, -155f));

    public static final List<Point2D> REGULAR_SUPPLIES = buildRegularSupplyPoints();
    public static final List<Point2D> TACTICAL_SUPPLIES = buildTacticalSupplyPoints();

    private PolarbreakerHarbor() {}

    private static List<Point2D> buildRegularSupplyPoints() {
        int[][] sectorBase = {
            {156, 114},
            {156, 50},
            {116, 116},
            {98, 80},
            {130, 80},
            {64, 76},
            {44, 116},
            {52, 30}
        };
        List<Point2D> out = new ArrayList<>(32);
        int[][] signs = {{-1, -1}, {-1, 1}, {1, -1}, {1, 1}};
        for (int[] s : signs) {
            for (int[] p : sectorBase) {
                out.add(new Point2D(s[0] * p[0], s[1] * p[1], 0f));
            }
        }
        return List.copyOf(out);
    }

    private static List<Point2D> buildTacticalSupplyPoints() {
        int[][] sectorTactical = {
            {124, 28},
            {30, 82}
        };
        List<Point2D> out = new ArrayList<>(8);
        int[][] signs = {{-1, -1}, {-1, 1}, {1, -1}, {1, 1}};
        for (int[] s : signs) {
            for (int[] p : sectorTactical) {
                out.add(new Point2D(s[0] * p[0], s[1] * p[1], 0f));
            }
        }
        return List.copyOf(out);
    }

    public static void build(World world, ConquestConfig config) {
        world.setDifficulty(Difficulty.PEACEFUL);
        world.setTime(13200L);
        world.setGameRule(GameRules.ADVANCE_TIME, false);
        world.setGameRule(GameRules.ADVANCE_WEATHER, false);
        world.setGameRule(GameRules.SPAWN_MOBS, false);
        world.setStorm(false);

        int minChunkX = SCENIC_MIN_X >> 4;
        int maxChunkX = SCENIC_MAX_X >> 4;
        int minChunkZ = SCENIC_MIN_Z >> 4;
        int maxChunkZ = SCENIC_MAX_Z >> 4;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                world.getChunkAt(cx, cz);
            }
        }

        generate((x, y, z, mat) -> world.getBlockAt(x, y, z).setType(mat, false));
        configureAnchors(world, config);
    }

    public static void configureAnchors(World world, ConquestConfig config) {
        config.setSpectatorSpawnPoint(new Location(world, 0.5, 98.0, 0.5, 0f, 35f));
        config.setAreaPos1(new Vector(MIN_X, BASE_Y, MIN_Z));
        config.setAreaPos2(new Vector(MAX_X, 128, MAX_Z));

        config.setSpawnPoints(
                SPAWNS.stream()
                        .map(
                                p ->
                                        new ConfiguredLocation(
                                                null,
                                                p.x() + 0.5,
                                                SPAWN_TERRACE_Y + 1.0,
                                                p.z() + 0.5,
                                                p.yaw(),
                                                0f))
                        .toList());

        config.setObjectives(
                OBJECTIVES.stream()
                        .map(
                                p ->
                                        new ConfiguredLocation(
                                                null,
                                                p.x() + 0.5,
                                                HARBOR_FLOOR_Y + 1.0,
                                                p.z() + 0.5,
                                                p.yaw(),
                                                0f))
                        .toList());

        config.setSupplyPoints(
                REGULAR_SUPPLIES.stream()
                        .map(
                                p ->
                                        new ConfiguredLocation(
                                                null,
                                                p.x() + 0.5,
                                                surfaceHeightAt(p.x(), p.z()) + 1.0,
                                                p.z() + 0.5,
                                                0f,
                                                0f))
                        .toList());

        config.setTacticalSupplyPoints(
                TACTICAL_SUPPLIES.stream()
                        .map(
                                p ->
                                        new ConfiguredLocation(
                                                null,
                                                p.x() + 0.5,
                                                surfaceHeightAt(p.x(), p.z()) + 1.0,
                                                p.z() + 0.5,
                                                0f,
                                                0f))
                        .toList());
    }

    public static int surfaceHeightAt(int x, int z) {
        int ax = Math.abs(x);
        int az = Math.abs(z);
        if (az <= 22) return HARBOR_FLOOR_Y;
        int outerExcess = Math.max(ax - 160, az - 127);
        if (outerExcess <= 0) return HARBOR_FLOOR_Y;
        return Math.min(SPAWN_TERRACE_Y, HARBOR_FLOOR_Y + (outerExcess + 2) / 3);
    }

    public static void generate(BlockCanvas canvas) {
        buildPlayableTerrainAndCanal(canvas);
        buildSlipstreamBoulevards(canvas);
        buildCanalBridgesAndGangways(canvas);
        buildStrandedIcebreaker(canvas);
        buildReactorSpineAndPerimeter(canvas);
        buildCourtyards(canvas);
        buildSpawnHalls(canvas);
        buildDistrictLandmarksAndProps(canvas);
        buildSupplyPedestals(canvas);
        buildScenicPolarFjordRim(canvas);
    }

    private static DistrictTheme themeFor(int x, int z) {
        if (x < 0) return z < 0 ? OIL_YARD : BOILER_WORKS;
        return z < 0 ? GLACIER_SHIPYARD : POLAR_PORT_TOWN;
    }

    private static boolean inBridgeOrGangway(int x, int z) {
        for (PlanarSpan s : ConquestWorks.HARBOR_CANAL_BRIDGES) {
            if (x >= s.minX() && x <= s.maxX() && z >= -15 && z <= 15) return true;
        }
        for (PlanarSpan s : ConquestWorks.HARBOR_DECK_GANGWAYS) {
            if (x >= s.minX() && x <= s.maxX() && z >= s.minZ() - 1 && z <= s.maxZ() + 1)
                return true;
        }
        return false;
    }

    private static boolean inIcebreakerHull(int x, int z) {
        int ax = Math.abs(x);
        int az = Math.abs(z);
        if (ax <= 66 && az <= 15) return true;
        if (ax > 66 && ax <= 86) {
            double taper = 15.0 * (1.0 - (ax - 66) / 22.0);
            return az <= Math.round(taper);
        }
        return false;
    }

    private static boolean inCanalWater(int x, int z) {
        int ax = Math.abs(x);
        int az = Math.abs(z);
        if (inBridgeOrGangway(x, z) || inIcebreakerHull(x, z)) return false;
        if (ax <= 3) return false;
        if (ax >= 87 && ax <= 188 && az <= 14) return true;
        return ax <= 87 && az >= 16 && az <= 21;
    }

    private static void buildPlayableTerrainAndCanal(BlockCanvas canvas) {
        for (int x = MIN_X; x <= MAX_X; x++) {
            for (int z = MIN_Z; z <= MAX_Z; z++) {
                canvas.set(x, BASE_Y, z, Material.DEEPSLATE_TILES);
                if (inCanalWater(x, z)) {
                    int hash = ((x * 734287) ^ (z * 912931)) & 31;
                    Material bed =
                            hash == 0
                                    ? Material.SEA_LANTERN
                                    : hash < 8 ? Material.PRISMARINE : Material.DARK_PRISMARINE;
                    canvas.set(x, BASE_Y, z, bed);
                    canvas.set(x, 64, z, Material.WATER);
                    canvas.set(x, WATER_Y, z, Material.WATER);
                    continue;
                }

                int topY = surfaceHeightAt(x, z);
                DistrictTheme theme = themeFor(x, z);
                for (int y = 64; y < topY; y++) {
                    canvas.set(x, y, z, Material.DEEPSLATE);
                }

                int ax = Math.abs(x);
                int az = Math.abs(z);
                Material surface;
                if (topY > HARBOR_FLOOR_Y && topY < SPAWN_TERRACE_Y) {
                    surface = ((x + z) & 1) == 0 ? theme.roadTrim() : Material.SMOOTH_STONE;
                } else if (topY == SPAWN_TERRACE_Y) {
                    surface =
                            ((ax + az) % 4 == 0)
                                    ? theme.roadTrim()
                                    : ((x + z) & 1) == 0 ? theme.plazaA() : theme.plazaB();
                } else if (az >= 22 && az <= 25 && ax >= 6) {
                    // Quay boardwalk trim overlooking the canal and stranded icebreaker.
                    surface = ((x + z) & 1) == 0 ? Material.SPRUCE_PLANKS : theme.roadTrim();
                } else {
                    int checker = ((x >> 2) + (z >> 2)) & 3;
                    surface =
                            checker == 0
                                    ? theme.plazaA()
                                    : checker == 2
                                            ? theme.plazaB()
                                            : ((x + z) & 1) == 0
                                                    ? Material.ANDESITE
                                                    : Material.SNOW_BLOCK;
                }
                canvas.set(x, topY, z, surface);
            }
        }
    }

    private static void buildSlipstreamBoulevards(BlockCanvas canvas) {
        for (int x = MIN_X + 6; x <= MAX_X - 6; x++) {
            int ax = Math.abs(x);
            if (ax <= 5) continue;
            for (int z = MIN_Z + 6; z <= MAX_Z - 6; z++) {
                if (surfaceHeightAt(x, z) != HARBOR_FLOOR_Y || inCanalWater(x, z)) continue;
                int az = Math.abs(z);
                // Outer E-W ice slipstream at |Z| in [121..125] and quay avenue at |Z| in [27..30]
                boolean outerEW = az >= 121 && az <= 125 && ax >= 18 && ax <= 158;
                boolean outerNS = ax >= 154 && ax <= 158 && az >= 26 && az <= 125;
                // Central bridge express & connecting avenues between sites A, B, and C
                boolean midNS = ax >= 96 && ax <= 100 && az >= 16 && az <= 121;
                boolean innerNS = ax >= 62 && ax <= 66 && az >= 26 && az <= 121;
                boolean midEW = az >= 78 && az <= 82 && ax >= 24 && ax <= 156;

                if (outerEW || outerNS || (midNS && az <= 52)) {
                    boolean edge =
                            (outerEW && (az == 121 || az == 125))
                                    || (outerNS && (ax == 154 || ax == 158));
                    canvas.set(
                            x,
                            HARBOR_FLOOR_Y,
                            z,
                            edge
                                    ? Material.POLISHED_BLACKSTONE_BRICKS
                                    : ((x + z) % 5 == 0 ? Material.PACKED_ICE : Material.BLUE_ICE));
                } else if (midNS || innerNS || midEW) {
                    DistrictTheme theme = themeFor(x, z);
                    canvas.set(
                            x,
                            HARBOR_FLOOR_Y,
                            z,
                            ((x + z) % 7 == 0)
                                    ? Material.PACKED_ICE
                                    : ((x + z) & 1) == 0
                                            ? theme.roadTrim()
                                            : Material.SMOOTH_STONE);
                }
            }
        }
    }

    private static void buildCanalBridgesAndGangways(BlockCanvas canvas) {
        for (PlanarSpan bridge : ConquestWorks.HARBOR_CANAL_BRIDGES) {
            for (int x = bridge.minX(); x <= bridge.maxX(); x++) {
                boolean rail = x == bridge.minX() || x == bridge.maxX();
                for (int z = -15; z <= 15; z++) {
                    for (int y = 64; y < HARBOR_FLOOR_Y; y++) {
                        canvas.set(x, y, z, Material.POLISHED_DEEPSLATE);
                    }
                    if (rail && Math.abs(z) <= 13) {
                        canvas.set(x, HARBOR_FLOOR_Y, z, Material.WAXED_EXPOSED_CUT_COPPER);
                        placeSolidCappedColumn(
                                canvas,
                                x,
                                HARBOR_FLOOR_Y + 1,
                                HARBOR_FLOOR_Y + 1,
                                z,
                                Math.abs(z) % 4 == 0
                                        ? Material.WAXED_COPPER_BULB
                                        : Material.CHISELED_DEEPSLATE);
                    } else {
                        Material deck =
                                Math.abs(x - (bridge.minX() + bridge.maxX()) / 2) <= 1
                                        ? Material.PACKED_ICE
                                        : ((x + z) & 1) == 0
                                                ? Material.SPRUCE_PLANKS
                                                : Material.POLISHED_ANDESITE;
                        canvas.set(x, HARBOR_FLOOR_Y, z, deck);
                    }
                }
            }
        }

        for (PlanarSpan gangway : ConquestWorks.HARBOR_DECK_GANGWAYS) {
            for (int x = gangway.minX(); x <= gangway.maxX(); x++) {
                boolean rail = x == gangway.minX() || x == gangway.maxX();
                for (int z = gangway.minZ() - 1; z <= gangway.maxZ() + 1; z++) {
                    for (int y = 64; y < HARBOR_FLOOR_Y; y++) {
                        canvas.set(x, y, z, Material.DEEPSLATE_BRICKS);
                    }
                    if (rail) {
                        canvas.set(x, HARBOR_FLOOR_Y, z, Material.WAXED_CUT_COPPER);
                        placeSolidCappedColumn(
                                canvas,
                                x,
                                HARBOR_FLOOR_Y + 1,
                                HARBOR_FLOOR_Y + 1,
                                z,
                                Material.WAXED_CHISELED_COPPER);
                    } else {
                        canvas.set(
                                x,
                                HARBOR_FLOOR_Y,
                                z,
                                ((x + z) & 1) == 0
                                        ? Material.WAXED_WEATHERED_CUT_COPPER
                                        : Material.SPRUCE_PLANKS);
                    }
                }
            }
        }
    }

    private static void buildStrandedIcebreaker(BlockCanvas canvas) {
        for (int x = -86; x <= 86; x++) {
            for (int z = -15; z <= 15; z++) {
                if (!inIcebreakerHull(x, z)) continue;
                int ax = Math.abs(x);
                int az = Math.abs(z);
                for (int y = 64; y < HARBOR_FLOOR_Y; y++) {
                    canvas.set(
                            x,
                            y,
                            z,
                            y <= 66 ? Material.RED_TERRACOTTA : Material.POLISHED_BLACKSTONE);
                }

                boolean bowOrStern = ax > 63;
                boolean centralBridge = ax <= 23;
                boolean gunwale = az == 15 && !isGangwayMouth(x);

                if (bowOrStern) {
                    int forecastleTop = HARBOR_FLOOR_Y + 3 + (ax - 63) / 4;
                    canvas.set(x, HARBOR_FLOOR_Y, z, Material.POLISHED_BLACKSTONE_BRICKS);
                    placeSolidCappedColumn(
                            canvas,
                            x,
                            HARBOR_FLOOR_Y + 1,
                            forecastleTop,
                            z,
                            az >= 11 ? Material.RED_CONCRETE : Material.GRAY_CONCRETE);
                } else if (centralBridge) {
                    buildSuperstructureColumn(canvas, x, z);
                } else if (gunwale) {
                    canvas.set(x, HARBOR_FLOOR_Y, z, Material.IRON_BLOCK);
                    placeSolidCappedColumn(
                            canvas,
                            x,
                            HARBOR_FLOOR_Y + 1,
                            HARBOR_FLOOR_Y + 2,
                            z,
                            ax % 4 == 0 ? Material.SEA_LANTERN : Material.GRAY_TERRACOTTA);
                } else {
                    // Open Port (-44, 0) & Starboard (+44, 0) Overdrive Combat Decks!
                    int cx = x < 0 ? -44 : 44;
                    double d = Math.hypot(x - cx, z);
                    Material deck;
                    if (d <= 2.2) {
                        deck = Material.LODESTONE;
                    } else if (Math.abs(d - 12.0) <= 0.65) {
                        deck =
                                ((x + z) & 1) == 0
                                        ? Material.SEA_LANTERN
                                        : Material.WAXED_CUT_COPPER;
                    } else if (Math.abs(x - cx) <= 1 || Math.abs(z) <= 1) {
                        deck = Material.POLISHED_ANDESITE;
                    } else {
                        deck = ((x + z) & 1) == 0 ? Material.SPRUCE_PLANKS : Material.OAK_PLANKS;
                    }
                    canvas.set(x, HARBOR_FLOOR_Y, z, deck);
                }
            }
        }

        // Non-climbable tactical deck cover baffles around Port (-44, 0) & Starboard (+44, 0)
        for (int cx : new int[] {-44, 44}) {
            int[][] baffles = {{-8, -6}, {-8, 6}, {8, -6}, {8, 6}};
            for (int[] b : baffles) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (Math.abs(dx) == 1 && Math.abs(dz) == 1) continue;
                        Material mat =
                                (dx == 0 && dz == 0)
                                        ? Material.WAXED_OXIDIZED_COPPER_BULB
                                        : (dx == 0
                                                ? Material.CYAN_STAINED_GLASS
                                                : Material.WAXED_COPPER_BLOCK);
                        placeSolidCappedColumn(
                                canvas,
                                cx + b[0] + dx,
                                HARBOR_FLOOR_Y + 1,
                                HARBOR_FLOOR_Y + 3,
                                b[1] + dz,
                                mat);
                    }
                }
            }
        }
    }

    private static boolean isGangwayMouth(int x) {
        for (PlanarSpan g : ConquestWorks.HARBOR_DECK_GANGWAYS) {
            if (x >= g.minX() + 1 && x <= g.maxX() - 1) return true;
        }
        return false;
    }

    private static void buildSuperstructureColumn(BlockCanvas canvas, int x, int z) {
        int ax = Math.abs(x);
        int az = Math.abs(z);
        canvas.set(x, HARBOR_FLOOR_Y, z, Material.DEEPSLATE_TILES);
        if (az > 12) {
            placeSolidCappedColumn(
                    canvas, x, HARBOR_FLOOR_Y + 1, HARBOR_FLOOR_Y + 3, z, Material.IRON_BLOCK);
            return;
        }

        int topY = HARBOR_FLOOR_Y + 9;
        Material body = Material.WHITE_CONCRETE;
        if (ax <= 4) {
            // Glowing cyan reactor core spine cutting right through the ship bridge!
            topY = HARBOR_FLOOR_Y + 26;
            body =
                    (az % 3 == 0)
                            ? Material.SEA_LANTERN
                            : (ax <= 1 ? Material.CYAN_CONCRETE : Material.CYAN_STAINED_GLASS);
        } else if (ax <= 11 && az <= 8) {
            topY = HARBOR_FLOOR_Y + 19;
            body =
                    (az == 8 || ax == 11)
                            ? Material.LIGHT_BLUE_STAINED_GLASS
                            : Material.QUARTZ_BRICKS;
        } else if (ax >= 13 && ax <= 17 && az <= 4) {
            // Twin raked icebreaker smokestacks!
            topY = HARBOR_FLOOR_Y + 23;
            body = Material.RED_CONCRETE;
        }
        for (int y = HARBOR_FLOOR_Y + 1; y <= topY; y++) {
            Material m =
                    (y == topY && ax >= 13 && ax <= 17 && az <= 4)
                            ? Material.CAMPFIRE
                            : (y % 5 == 0 ? Material.GRAY_CONCRETE : body);
            if (m == Material.CAMPFIRE) m = Material.COAL_BLOCK;
            canvas.set(x, y, z, m);
        }
        canvas.set(x, topY + 1, z, Material.BARRIER);
        canvas.set(x, topY + 2, z, Material.BARRIER);
    }

    private static void buildReactorSpineAndPerimeter(BlockCanvas canvas) {
        // 1. Permanent transparent Cyan Reactor Spine along X in [-3..+3] separating West & East!
        for (int z = MIN_Z; z <= MAX_Z; z++) {
            int az = Math.abs(z);
            if (az <= 15) continue;
            for (int x = -3; x <= 3; x++) {
                int ax = Math.abs(x);
                int baseFloor = surfaceHeightAt(x, z);
                canvas.set(x, baseFloor, z, Material.WAXED_OXIDIZED_CUT_COPPER);
                boolean pylon = (az % 16 <= 1);
                int height = pylon ? baseFloor + 11 : baseFloor + 5;
                for (int y = baseFloor + 1; y <= height; y++) {
                    Material m;
                    if (pylon) {
                        m =
                                (y == height)
                                        ? Material.SEA_LANTERN
                                        : (ax == 3
                                                ? Material.WAXED_OXIDIZED_CHISELED_COPPER
                                                : Material.DEEPSLATE_TILES);
                    } else if (ax == 0) {
                        m =
                                (y == baseFloor + 2)
                                        ? Material.SEA_LANTERN
                                        : Material.CYAN_STAINED_GLASS;
                    } else if (ax <= 2) {
                        m = Material.LIGHT_BLUE_STAINED_GLASS;
                    } else {
                        m = (y == baseFloor + 1) ? Material.WAXED_OXIDIZED_COPPER : Material.AIR;
                    }
                    if (m != Material.AIR) {
                        canvas.set(x, y, z, m);
                    }
                }
                int capBase = (ax == 3 && !pylon) ? baseFloor + 2 : height + 1;
                canvas.set(x, capBase, z, Material.BARRIER);
                canvas.set(x, capBase + 1, z, Material.BARRIER);
            }
        }

        // 2. Outer playable perimeter seawall & barrier curtain along |X| in [189..192], |Z| in
        // [157..160]
        for (int x = MIN_X; x <= MAX_X; x++) {
            for (int z = MIN_Z; z <= MAX_Z; z++) {
                int ax = Math.abs(x);
                int az = Math.abs(z);
                if (ax < 189 && az < 157) continue;
                int floorY = surfaceHeightAt(x, z);
                DistrictTheme theme = themeFor(x, z);
                boolean lanternPost = ((ax + az) % 10 == 0);
                int wallTop = floorY + (lanternPost ? 6 : 4);
                for (int y = floorY; y <= wallTop; y++) {
                    Material m =
                            (y == wallTop && lanternPost)
                                    ? theme.lightBlock()
                                    : (y <= floorY + 1 ? theme.wallBase() : theme.wallMain());
                    canvas.set(x, y, z, m);
                }
                canvas.set(x, wallTop + 1, z, Material.BARRIER);
                canvas.set(x, wallTop + 2, z, Material.BARRIER);
            }
        }
    }

    private static void buildCourtyards(BlockCanvas canvas) {
        for (int idx = 0; idx < 12; idx++) {
            Point2D c = OBJECTIVES.get(idx);
            DistrictTheme theme = themeFor(c.x(), c.z());
            int cx = c.x();
            int cz = c.z();

            for (int dx = -13; dx <= 13; dx++) {
                for (int dz = -13; dz <= 13; dz++) {
                    double r = Math.hypot(dx, dz);
                    if (r > 13.2) continue;
                    int x = cx + dx;
                    int z = cz + dz;
                    Material floor;
                    if (r <= 1.8) {
                        floor = Material.LODESTONE;
                    } else if (Math.abs(r - 9.0) <= 0.65) {
                        floor = ((x + z) & 1) == 0 ? theme.lightBlock() : theme.roofMain();
                    } else if (Math.abs(dx) <= 1 || Math.abs(dz) <= 1) {
                        floor = theme.roadTrim();
                    } else if (r <= 9.0) {
                        floor = ((dx + dz) & 1) == 0 ? Material.SMOOTH_QUARTZ : theme.plazaA();
                    } else {
                        floor = ((dx + dz) & 1) == 0 ? theme.plazaB() : Material.POLISHED_ANDESITE;
                    }
                    canvas.set(x, HARBOR_FLOOR_Y, z, floor);

                    // 4 offset diagonal cover screens at 5.6 <= r <= 7.0 leaving 4 wide
                    // cardinal/diagonal breaches
                    if (r >= 5.6 && r <= 7.0) {
                        double angle = Math.toDegrees(Math.atan2(dz, dx));
                        if (angle < 0) angle += 360.0;
                        int sectorAngle = (int) (angle / 90.0);
                        double localAngle = angle - sectorAngle * 90.0;
                        if (localAngle >= 24.0 && localAngle <= 66.0) {
                            boolean frostedScreen = (sectorAngle % 2 == 1);
                            Material screenMat =
                                    (localAngle <= 29.0 || localAngle >= 61.0)
                                            ? theme.wallBase()
                                            : (frostedScreen
                                                    ? theme.glassScreen()
                                                    : theme.wallMain());
                            placeSolidCappedColumn(
                                    canvas,
                                    x,
                                    HARBOR_FLOOR_Y + 1,
                                    HARBOR_FLOOR_Y + 3,
                                    z,
                                    screenMat);
                        }
                    }
                }
            }
        }
    }

    private static void buildSpawnHalls(BlockCanvas canvas) {
        for (Point2D sp : SPAWNS) {
            DistrictTheme theme = themeFor(sp.x(), sp.z());
            int sx = sp.x();
            int sz = sp.z();
            for (int dx = -5; dx <= 5; dx++) {
                for (int dz = -5; dz <= 5; dz++) {
                    int x = sx + dx;
                    int z = sz + dz;
                    if (Math.abs(x) >= 189 || Math.abs(z) >= 157) continue;
                    for (int y = 64; y < SPAWN_TERRACE_Y; y++) {
                        canvas.set(x, y, z, Material.DEEPSLATE);
                    }
                    Material padFloor =
                            (Math.abs(dx) <= 1 && Math.abs(dz) <= 1)
                                    ? Material.SEA_LANTERN
                                    : (Math.abs(dx) == 5 || Math.abs(dz) == 5)
                                            ? theme.roofMain()
                                            : Material.QUARTZ_BRICKS;
                    canvas.set(x, SPAWN_TERRACE_Y, z, padFloor);

                    // Corner ceremonial pillars only (zero overhead roof so zero 2nd Y-layer!)
                    if (Math.abs(dx) >= 4 && Math.abs(dz) >= 4) {
                        placeSolidCappedColumn(
                                canvas,
                                x,
                                SPAWN_TERRACE_Y + 1,
                                SPAWN_TERRACE_Y + 5,
                                z,
                                (Math.abs(dx) == 4 && Math.abs(dz) == 4)
                                        ? theme.lightBlock()
                                        : theme.wallBase());
                    }
                }
            }
        }
    }

    private static void buildDistrictLandmarksAndProps(BlockCanvas canvas) {
        int[][] signs = {{-1, -1}, {-1, 1}, {1, -1}, {1, 1}};
        for (int sIdx = 0; sIdx < signs.length; sIdx++) {
            int sx = signs[sIdx][0];
            int sz = signs[sIdx][1];
            DistrictTheme theme = themeFor(sx * 50, sz * 50);

            // 1. Primary Towering District Landmark at (sx * 130, sz * 66) - clear of A/B/C &
            // roads!
            buildPrimaryLandmark(canvas, sx * 130, sz * 66, sIdx, theme);

            // 2. Secondary Mid-District Architectural Hall at (sx * 44, sz * 66)
            buildThemedWarehouse(canvas, sx * 44, sz * 66, 9, 7, 14, theme);

            // 3. Harbor Quay Customs / Crane Tower at (sx * 74, sz * 34)
            buildQuayTower(canvas, sx * 74, sz * 34, sIdx, theme);

            // 4. Outer Boulevard Cover Pavilions & Cargo Stacks
            buildThemedWarehouse(canvas, sx * 82, sz * 94, 5, 5, 9, theme);
            buildCargoCluster(canvas, sx * 116, sz * 74, theme);
            buildCargoCluster(canvas, sx * 148, sz * 36, theme);
            buildCargoCluster(canvas, sx * 24, sz * 106, theme);
            buildCargoCluster(canvas, sx * 24, sz * 44, theme);
        }
    }

    private static void buildPrimaryLandmark(
            BlockCanvas canvas, int cx, int cz, int sectorKind, DistrictTheme theme) {
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                int adx = Math.abs(dx);
                int adz = Math.abs(dz);
                if (adx + adz > 12) continue;
                int x = cx + dx;
                int z = cz + dz;

                // Shared symmetric plinth footprint across all 4 districts for 100% fair
                // walkability!
                int topY = HARBOR_FLOOR_Y + 3;
                Material mat = ((adx + adz) & 1) == 0 ? theme.wallBase() : theme.roadTrim();

                if (sectorKind == 0) {
                    // North Oil Yard: 36m Steel Lattice Oil Derrick + Twin Crude Storage Silos
                    if (adx <= 4 && adz <= 4) {
                        topY = HARBOR_FLOOR_Y + 34 - Math.max(adx, adz) * 4;
                        mat =
                                (adx == adz)
                                        ? Material.POLISHED_BLACKSTONE
                                        : ((adx + adz) % 2 == 0
                                                ? Material.ORANGE_TERRACOTTA
                                                : Material.IRON_BLOCK);
                    } else if (Math.hypot(dx - 5, dz - 3) <= 2.8
                            || Math.hypot(dx + 5, dz + 3) <= 2.8) {
                        topY = HARBOR_FLOOR_Y + 12;
                        mat = Material.WHITE_TERRACOTTA;
                    }
                } else if (sectorKind == 1) {
                    // Geothermal Boiler Works: Twin 38m Brick Smokestacks & Copper Pressure Furnace
                    if (Math.hypot(dx + 4, dz) <= 2.8 || Math.hypot(dx - 4, dz) <= 2.8) {
                        topY = HARBOR_FLOOR_Y + 36;
                        mat = Material.BRICKS;
                    } else if (adx <= 6 && adz <= 4) {
                        topY = HARBOR_FLOOR_Y + 13;
                        mat =
                                (adx % 3 == 0)
                                        ? Material.WAXED_COPPER_BLOCK
                                        : (adz == 4 ? Material.SHROOMLIGHT : Material.MUD_BRICKS);
                    }
                } else if (sectorKind == 2) {
                    // Glacier Shipyard: Towering 36m Yellow & Weathered-Copper Shipyard Gantry
                    // Crane
                    if (adx <= 3 && adz <= 3) {
                        topY = HARBOR_FLOOR_Y + 34;
                        mat =
                                (adx == 3 || adz == 3)
                                        ? Material.YELLOW_CONCRETE
                                        : Material.WAXED_WEATHERED_CUT_COPPER;
                    } else if (adz <= 2 && adx <= 8) {
                        topY = HARBOR_FLOOR_Y + 16;
                        mat = Material.DARK_PRISMARINE;
                    }
                } else {
                    // Polar Port Town: Steep-Gable Nordic Guildhall & 36m Clocktower Steeple
                    if (adx <= 3 && adz <= 3) {
                        topY = HARBOR_FLOOR_Y + 35 - (adx + adz) * 2;
                        mat = (adx <= 1 && adz <= 1) ? Material.DARK_OAK_PLANKS : Material.CALCITE;
                    } else if (adx <= 7 && adz <= 5) {
                        topY = HARBOR_FLOOR_Y + 15 - adz;
                        mat =
                                (adx == 7 || adz == 5)
                                        ? Material.STRIPPED_DARK_OAK_LOG
                                        : Material.BLUE_TERRACOTTA;
                    }
                }
                placeSolidCappedColumn(canvas, x, HARBOR_FLOOR_Y + 1, topY, z, mat);
            }
        }
    }

    private static void buildThemedWarehouse(
            BlockCanvas canvas,
            int cx,
            int cz,
            int halfW,
            int halfD,
            int height,
            DistrictTheme theme) {
        for (int dx = -halfW; dx <= halfW; dx++) {
            for (int dz = -halfD; dz <= halfD; dz++) {
                int x = cx + dx;
                int z = cz + dz;
                int gable = HARBOR_FLOOR_Y + height - Math.abs(dz) / 2;
                boolean corner = Math.abs(dx) == halfW && Math.abs(dz) == halfD;
                boolean border = Math.abs(dx) == halfW || Math.abs(dz) == halfD;
                for (int y = HARBOR_FLOOR_Y + 1; y <= gable; y++) {
                    Material m;
                    if (y == gable) {
                        m = ((dx + dz) & 1) == 0 ? theme.roofMain() : theme.roofTrim();
                    } else if (corner) {
                        m = theme.wallBase();
                    } else if (border && y == HARBOR_FLOOR_Y + 3 && (dx + dz) % 3 == 0) {
                        m = theme.lightBlock();
                    } else if (border) {
                        m = (y <= HARBOR_FLOOR_Y + 2) ? theme.wallAccent() : theme.wallMain();
                    } else {
                        m = Material.DEEPSLATE;
                    }
                    canvas.set(x, y, z, m);
                }
                canvas.set(x, gable + 1, z, Material.BARRIER);
                canvas.set(x, gable + 2, z, Material.BARRIER);
            }
        }
    }

    private static void buildQuayTower(
            BlockCanvas canvas, int cx, int cz, int sectorKind, DistrictTheme theme) {
        Material[] trims = {
            Material.BLAST_FURNACE,
            Material.SMOKER,
            Material.SMITHING_TABLE,
            Material.CARTOGRAPHY_TABLE
        };
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                if (Math.abs(dx) == 4 && Math.abs(dz) == 4) continue;
                int top = HARBOR_FLOOR_Y + 16 - (Math.abs(dx) + Math.abs(dz));
                Material m =
                        (dx == 0 && dz == 0)
                                ? theme.lightBlock()
                                : (Math.abs(dx) >= 3 || Math.abs(dz) >= 3)
                                        ? trims[sectorKind]
                                        : theme.metalMain();
                placeSolidCappedColumn(canvas, cx + dx, HARBOR_FLOOR_Y + 1, top, cz + dz, m);
            }
        }
    }

    private static void buildCargoCluster(BlockCanvas canvas, int cx, int cz, DistrictTheme theme) {
        Material[] props = {
            theme.cargoA(),
            theme.cargoB(),
            Material.BARREL,
            Material.CRAFTING_TABLE,
            Material.LOOM,
            Material.FLETCHING_TABLE,
            Material.NOTE_BLOCK,
            Material.BOOKSHELF
        };
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (Math.abs(dx) == 2 && Math.abs(dz) == 2) continue;
                int h = HARBOR_FLOOR_Y + ((Math.abs(dx) + Math.abs(dz) <= 1) ? 3 : 2);
                Material m = props[Math.floorMod(cx + dx * 3 + dz * 5, props.length)];
                placeSolidCappedColumn(canvas, cx + dx, HARBOR_FLOOR_Y + 1, h, cz + dz, m);
            }
        }
    }

    private static void buildSupplyPedestals(BlockCanvas canvas) {
        for (Point2D p : REGULAR_SUPPLIES) {
            int y = surfaceHeightAt(p.x(), p.z());
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    canvas.set(
                            p.x() + dx,
                            y,
                            p.z() + dz,
                            (dx == 0 && dz == 0)
                                    ? Material.GOLD_BLOCK
                                    : Material.CHISELED_STONE_BRICKS);
                }
            }
        }
        for (Point2D p : TACTICAL_SUPPLIES) {
            int y = surfaceHeightAt(p.x(), p.z());
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    canvas.set(
                            p.x() + dx,
                            y,
                            p.z() + dz,
                            (dx == 0 && dz == 0)
                                    ? Material.EMERALD_BLOCK
                                    : Material.CHISELED_TUFF_BRICKS);
                }
            }
        }
    }

    private static void buildScenicPolarFjordRim(BlockCanvas canvas) {
        // Non-playable polar fjord sea, jagged glacier peaks, and North Polar Lighthouse!
        for (int x = SCENIC_MIN_X; x <= SCENIC_MAX_X; x++) {
            for (int z = SCENIC_MIN_Z; z <= SCENIC_MAX_Z; z++) {
                if (x >= MIN_X && x <= MAX_X && z >= MIN_Z && z <= MAX_Z) continue;
                int distOut =
                        Math.max(Math.max(MIN_X - x, x - MAX_X), Math.max(MIN_Z - z, z - MAX_Z));
                canvas.set(x, BASE_Y, z, Material.BLUE_ICE);
                if (distOut <= 10) {
                    canvas.set(x, 64, z, Material.PACKED_ICE);
                    canvas.set(
                            x,
                            WATER_Y,
                            z,
                            ((x * 17 + z * 31) & 3) == 0 ? Material.BLUE_ICE : Material.PACKED_ICE);
                    continue;
                }
                double wave =
                        Math.sin(x * 0.09) * 9.0
                                + Math.cos(z * 0.08) * 9.0
                                + Math.sin((x + z) * 0.05) * 7.0;
                int peak =
                        HARBOR_FLOOR_Y + Math.max(2, (int) Math.round((distOut - 8) * 1.45 + wave));
                peak = Math.min(124, peak);
                for (int y = 64; y <= peak; y++) {
                    Material m =
                            y >= peak - 2
                                    ? Material.SNOW_BLOCK
                                    : y >= peak - 7
                                            ? Material.PACKED_ICE
                                            : ((x + y + z) % 5 == 0
                                                    ? Material.BLUE_ICE
                                                    : Material.CALCITE);
                    canvas.set(x, y, z, m);
                }
            }
        }

        // Iconic 56m Red-and-White Polar Beacon Lighthouse on North Promontory (0, -176)
        buildPolarLighthouse(canvas, 0, -176, 54, Material.RED_CONCRETE, Material.WHITE_CONCRETE);
        // South Fjord Signal Watchtower on South Promontory (0, +176)
        buildPolarLighthouse(canvas, 0, 176, 44, Material.CYAN_CONCRETE, Material.QUARTZ_BLOCK);
    }

    private static void buildPolarLighthouse(
            BlockCanvas canvas, int cx, int cz, int height, Material stripeA, Material stripeB) {
        for (int y = 64; y <= HARBOR_FLOOR_Y + height; y++) {
            int dy = Math.max(0, y - HARBOR_FLOOR_Y);
            double radius = Math.max(2.2, 6.2 - dy * 0.065);
            for (int dx = -7; dx <= 7; dx++) {
                for (int dz = -7; dz <= 7; dz++) {
                    if (Math.hypot(dx, dz) > radius) continue;
                    Material m;
                    if (dy >= height - 5 && dy <= height - 2) {
                        m =
                                (Math.hypot(dx, dz) <= radius - 1.0)
                                        ? Material.GLOWSTONE
                                        : Material.YELLOW_STAINED_GLASS;
                    } else if (dy > height - 2) {
                        m = Material.WAXED_OXIDIZED_CUT_COPPER;
                    } else {
                        m = ((dy / 5) % 2 == 0) ? stripeA : stripeB;
                    }
                    canvas.set(cx + dx, y, cz + dz, m);
                }
            }
        }
    }

    private static void placeSolidCappedColumn(
            BlockCanvas canvas, int x, int startY, int endY, int z, Material material) {
        for (int y = startY; y <= endY; y++) {
            canvas.set(x, y, z, material);
        }
        canvas.set(x, endY + 1, z, Material.BARRIER);
        canvas.set(x, endY + 2, z, Material.BARRIER);
    }
}
