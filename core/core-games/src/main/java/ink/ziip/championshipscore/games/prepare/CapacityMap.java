package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.type.Slab;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.util.*;

enum CapacityMap {
    MANOR(GameTypeEnum.CraftingFeast, "Manor", 1),
    COD("cod", -72, 172, 35, -53, 38),
    INDUSTRY("industry", -91, 62, -606, -70, -604),
    BADLANDS("badlands", 346, 66, -569, 348, -548),
    CLIFF("cliff", 262, 114, 479, 283, 481),
    BOAT("boat", 276, 113, 77, 289, 81),
    CODUSK_BASIN(GameTypeEnum.HotyCodyDusky, "codusk_basin", 2),
    TSF1("tsf1", 7719, 218, 10001, 7726, 10008),
    SKYWARS_16(GameTypeEnum.SkyWars, "area2_16teams", 3);

    private final MapTemplateId id;
    private final int tier;
    private final StudioRegion start;

    CapacityMap(GameTypeEnum game, String map, int tier) {
        this.id = new MapTemplateId(game, map);
        this.tier = tier;
        this.start = null;
    }

    CapacityMap(String map, int x, int y, int z, int endX, int endZ) {
        id = new MapTemplateId(GameTypeEnum.TGTTOS, map);
        tier = map.equals("tsf1") ? 3 : 2;
        start = StudioRegion.of(new Vector(x, y, z), new Vector(endX, y, endZ));
    }

    MapTemplateId id() {
        return id;
    }

    MapTemplateId source() {
        return this == SKYWARS_16 ? new MapTemplateId(GameTypeEnum.SkyWars, "area1") : id;
    }

    int revision() {
        return this == SKYWARS_16 ? 1 : this == MANOR ? 5 : 2;
    }

    int cells() {
        return start.size().getBlockX() * start.size().getBlockZ();
    }

    static List<CapacityMap> select(String key) {
        return Arrays.stream(values())
                .filter(
                        map ->
                                key.equals("all")
                                        || key.equals("tier" + map.tier)
                                        || key.equalsIgnoreCase(map.name())
                                        || key.equalsIgnoreCase(map.id.map())
                                        || key.equals("tgttos-tier2a")
                                                && map.tier == 2
                                                && map.start != null
                                                && map != BOAT)
                .toList();
    }

    static void require(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException(detail);
    }

    void apply(PrepareSession session, World world) throws IOException {
        var config = session.getTarget().config();
        var replication = session.replication();
        switch (this) {
            case MANOR -> {
                var c = (CraftingFeastConfig) config;
                require(
                        c.getRestaurants() == 8
                                && c.getCopyOrigin().equals(new Vector(0, 62, 0))
                                && c.getCopySize().equals(new Vector(43, 18, 49))
                                && c.getCopyStep().equals(new Vector(64, 0, 0)),
                        "Unexpected restaurant layout");
                replication.changeCount(16);
                replication.syncInEditor(world);
            }
            case CODUSK_BASIN -> {
                var c = (HotyCodyDuskyConfig) config;
                require(
                        c.getCopies() == 1
                                && replication.source().min().equals(new Vector(-144, 0, 912))
                                && replication.source().size().equals(new Vector(288, 112, 224)),
                        "Unexpected basin source");
                c.setCeilingOffset(48);
                replication.toggleMode();
                replication.changeCount(4);
                replication.syncInEditor(world);
            }
            case SKYWARS_16 -> SkyUpgrade.build(world, (SkyIslandConfig) config);
            default -> {
                var c = (TGTTOSConfig) config;
                if (this == BOAT) boat(world);
                if (this == TSF1) launch(world, c);
                c.setPlayerSpawnAreaPos1(start.min().clone());
                c.setPlayerSpawnAreaPos2(start.max().clone());
                require(c.markPrepareWorldBuilt(), "Cannot save start");
            }
        }
    }

    String verify(BaseGameConfig config, World world) {
        return switch (this) {
            case MANOR -> verifyManor(world, (CraftingFeastConfig) config);
            case CODUSK_BASIN -> verifyBasin(world, (HotyCodyDuskyConfig) config);
            case SKYWARS_16 -> SkyUpgrade.verify(world, (SkyIslandConfig) config);
            default -> {
                var c = (TGTTOSConfig) config;
                require(
                        c.getPlayerSpawnAreaPos1().equals(start.min())
                                && c.getPlayerSpawnAreaPos2().equals(start.max())
                                && c.formalCapacity(16).maxPlayers() == cells(),
                        "Unexpected spawn rectangle");
                if (this == TSF1) {
                    checkDoor(world, c);
                    for (int x = 7719; x <= 7738; x++)
                        for (int z = 10001; z <= 10008; z++)
                            for (int y = x <= 7726 ? 219 : 213; y <= 221; y++)
                                require(
                                        world.getBlockAt(x, y, z).isEmpty(),
                                        "Obstructed launch or dive lane");
                }
                if (this == BOAT) checkLine(world);
                yield "safe=" + cells();
            }
        };
    }

    private static void checkLine(World world) {
        for (int x = 276; x <= 289; x++) {
            require(
                    world.getBlockAt(x, 113, 82).getType()
                            == ((x - 276) % 4 < 2 ? Material.BLACK_WOOL : Material.WHITE_WOOL),
                    "Boat start line");
            require(world.getBlockAt(x, 113, 83).getType() == Material.BLUE_ICE, "Boat ice");
        }
    }

    private static void boat(World world) {
        checkLine(world);
        for (int x = 275; x <= 290; x++)
            for (int z = 76; z <= 81; z++) {
                boolean edge = x == 275 || x == 290 || z == 76;
                var floor = world.getBlockAt(x, 113, z);
                if (edge || z <= 79) {
                    require(floor.isEmpty(), "Boat extension obstructed");
                    floor.setType(Material.QUARTZ_BLOCK, false);
                }
                require(floor.getType() == Material.QUARTZ_BLOCK, "Boat floor");
                for (int y = 114; y <= 115; y++) {
                    var block = world.getBlockAt(x, y, z);
                    require(block.isEmpty(), "Boat headroom");
                    if (edge) block.setType(Material.BARRIER, false);
                }
            }
    }

    private static void checkDoor(World world, TGTTOSConfig c) {
        require(
                "ELYTRA".equals(c.getAreaType())
                        && "DOOR_NORTH_SOUTH".equals(c.getCountdownBlockDisappearanceMode())
                        && c.getCountdownBlockDisappearancePos1()
                                .equals(new Vector(7724, 212, 9998))
                        && c.getCountdownBlockDisappearancePos2()
                                .equals(new Vector(7739, 212, 10011)),
                "Unexpected launch door");
        Map<Material, Integer> door = new EnumMap<>(Material.class);
        for (int x = 7724; x <= 7739; x++)
            for (int z = 9998; z <= 10011; z++)
                door.merge(world.getBlockAt(x, 212, z).getType(), 1, Integer::sum);
        require(
                door.equals(
                        Map.of(
                                Material.IRON_BLOCK,
                                104,
                                Material.RED_TERRACOTTA,
                                88,
                                Material.YELLOW_TERRACOTTA,
                                32)),
                "Incomplete launch door");
    }

    private static void launch(World world, TGTTOSConfig c) {
        checkDoor(world, c);
        var slab = (Slab) Material.SMOOTH_STONE_SLAB.createBlockData();
        slab.setType(Slab.Type.TOP);
        // Retain the original +X lip. Move the two short barrier returns out to the new sides.
        for (int x = 7718; x <= 7727; x++)
            for (int z = 10000; z <= 10009; z++) {
                boolean rim = x == 7718 || z == 10000 || z == 10009;
                if (!rim && x <= 7726) {
                    var floor = world.getBlockAt(x, 218, z);
                    if (floor.isEmpty()
                            || floor.getType() == Material.SMOOTH_STONE_SLAB
                                    && ((Slab) floor.getBlockData()).getType() == Slab.Type.BOTTOM)
                        floor.setBlockData(slab, false);
                    require(
                            floor.getType() == Material.SMOOTH_STONE_SLAB
                                    || floor.getType() == Material.IRON_BLOCK,
                            "Unexpected ledge");
                }
                for (int y = 219; y <= 223; y++) {
                    var b = world.getBlockAt(x, y, z);
                    if (rim && b.getType() == Material.CYAN_TERRACOTTA) continue;
                    require(
                            b.isEmpty()
                                    || b.getType() == Material.BARRIER
                                    || b.getType() == Material.SMOOTH_STONE_SLAB,
                            "Unexpected launch obstacle");
                    if (rim || !b.isEmpty())
                        b.setType(rim ? Material.BARRIER : Material.AIR, false);
                }
            }
    }

    private static String verifyManor(World world, CraftingFeastConfig c) {
        require(
                c.getRestaurants() == 16 && c.grid().origin(15).equals(new Vector(960, 62, 0)),
                "Restaurant count or spacing");
        Map<Vector, Material> points = new HashMap<>();
        c.resourcePoints().forEach((m, ps) -> ps.forEach(p -> points.put(p, m)));
        c.workstationPoints().forEach((m, ps) -> ps.forEach(p -> points.put(p, m)));
        c.supplyBarrels().forEach(s -> points.put(c.supplyLocation(s).toVector(), Material.BARREL));
        require(points.size() == 55, "Expected 55 restaurant fixtures");
        for (int i = 0; i < 16; i++) {
            var delta = c.grid().delta(i);
            points.forEach(
                    (p, m) -> {
                        var at = p.clone().add(delta).toLocation(world);
                        require(at.getBlock().getType() == m, "Expected " + m + " at " + at);
                    });
        }
        return "restaurants=16 fixtures=880";
    }

    private static String verifyBasin(World world, HotyCodyDuskyConfig c) {
        require(
                c.getCopies() == 4
                        && c.getCeilingOffset() != null
                        && c.getCeilingOffset() == 48
                        && c.getCopySize().equals(new Vector(288, 112, 224))
                        && c.getCopyLayoutStep().equals(new Vector(416, 0, 0))
                        && c.getCopyGrid().origin(3).equals(new Vector(1104, 0, 912)),
                "Unexpected basin extent");
        require(BasinMechanisms.verify(world, c) == 120, "Expected 120 basin entities");
        // Source and step are chunk-aligned. Compare air too, without creating millions of live
        // Blocks.
        for (int cx = -9; cx <= 8; cx++)
            for (int cz = 57; cz <= 70; cz++) {
                var source = world.getChunkAt(cx, cz).getChunkSnapshot(false, false, false);
                for (int i = 1; i < 4; i++) {
                    var target =
                            world.getChunkAt(cx + i * 26, cz).getChunkSnapshot(false, false, false);
                    for (int x = 0; x < 16; x++)
                        for (int z = 0; z < 16; z++)
                            for (int y = 0; y < 112; y++)
                                if (source.getBlockType(x, y, z) != target.getBlockType(x, y, z))
                                    throw new IllegalStateException(
                                            "Basin "
                                                    + i
                                                    + " mismatch at "
                                                    + (cx * 16 + x)
                                                    + ","
                                                    + y
                                                    + ","
                                                    + (cz * 16 + z));
                }
            }
        return "arenas=4 entities=480";
    }
}
