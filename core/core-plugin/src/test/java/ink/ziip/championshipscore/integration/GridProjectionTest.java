package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.*;

import java.util.List;

class GridProjectionTest {
    private static final String NAME = "run_grid_123";
    private static final java.util.Map<String, Number> RAW =
            java.util.Map.of("x", 2.5, "y", 70, "z", 5.5, "yaw", 45, "pitch", 10);
    private static final Vector SHIFTED = new Vector(4098.5, 70, -4090.5);
    private Object previous;
    private TestPlugin plugin;
    private World mounted;
    private Location original;

    @BeforeEach
    void setup() throws Exception {
        previous = field(Bukkit.class, "server").get(null);
        plugin = allocate(TestPlugin.class);
        mounted = proxy(World.class, (p, m, a) -> m.getName().equals("getName") ? NAME : null);
        var server =
                proxy(
                        Server.class,
                        (p, m, a) ->
                                m.getName().equals("getWorld") && NAME.equals(a[0])
                                        ? mounted
                                        : null);
        field(Bukkit.class, "server").set(null, server);
        set(plugin, "server", server);
        original = new Location(null, 2.5, 70, 5.5, 45, 10);
    }

    @AfterEach
    void restore() throws Exception {
        field(Bukkit.class, "server").set(null, previous);
    }

    private BaseGameConfig project(BaseGameConfig config) throws Exception {
        var yaml = new YamlConfiguration();
        set(config, "configuration", yaml);
        config.setIntroductionSpawnPoint(original);
        var before = yaml.saveToString();
        var view = config.runtimeView(NAME, 4096, -4096);
        assertPoint(view.getIntroductionSpawnPoint());
        assertPoint(view.getSpectatorSpawnPoint());
        assertEquals(new Vector(4097, 60, -4094), view.getAreaPos1());
        assertEquals(new Vector(4106, 80, -4076), view.getAreaPos2());
        assertEquals("", config.runtimeWorldName());
        assertEquals(new Vector(1, 60, 2), config.getAreaPos1());
        assertEquals(before, yaml.saveToString());
        assertNull(config.getActiveRuntimeWorldName());
        return view;
    }

    private void assertPoint(Location point) {
        assertSame(mounted, point.getWorld());
        assertEquals(SHIFTED, point.toVector());
        assertEquals(45, point.getYaw());
        assertEquals(10, point.getPitch());
    }

    @Test
    void rawSectionSpawnBindsInEditorAndTranslatesOnceInGrid() {
        var config = new LaserShowdownConfig(plugin, "test");
        var spawns = new YamlConfiguration();
        spawns.set("area1", List.of("invalid", RAW));
        config.setPlayerSpawnPoints(spawns);
        config.bindActiveRuntimeWorld(NAME);
        assertSame(mounted, config.getGameSpawnPoint().getWorld());
        assertEquals(original.toVector(), config.getGameSpawnPoint().toVector());
        config.bindActiveRuntimeWorld(" ");
        assertNull(config.getGameSpawnPoint().getWorld());
        var view = config.runtimeView(NAME, 4096, -4096);
        assertPoint(view.getGameSpawnPoint());
        spawns.set("area1", RAW);
        assertNull(view.getGameSpawnPoint());
    }

    @Test
    void tgttosBindsBothSpawnRegionsMonsters() throws Exception {
        var map = new TGTTOSConfig(plugin, "map");
        map.setAreaPos1(new Vector(1, 60, 2));
        map.setAreaPos2(new Vector(10, 80, 20));
        map.setSpectatorSpawnPoint(original);
        map.setMonsterSpawnPoints(List.of(ConfiguredLocation.read(RAW)));
        map.setPlayerSpawnAreaPos1(new Vector(1, 60, 2));
        map.setPlayerSpawnAreaPos2(new Vector(5, 60, 7));
        map.setChickenSpawnAreaPos1(new Vector(6, 72, 9));
        map.setChickenSpawnAreaPos2(new Vector(10, 72, 20));
        var view = (TGTTOSConfig) project(map);
        assertEquals(new Vector(4097, 60, -4094), view.getPlayerSpawnAreaPos1());
        assertEquals(new Vector(4106, 72, -4076), view.getChickenSpawnAreaPos2());
        assertPoint(
                ink.ziip.championshipscore.core.config.location.LocationConfig.readLocation(
                        view.getMonsterSpawnPoints().getFirst()));
        assertEquals(List.of(ConfiguredLocation.read(RAW)), map.getMonsterSpawnPoints());
        assertTrue(view.roundPreloadLocations().stream().allMatch(p -> p.getWorld() == mounted));
    }

    @Test
    void tntRunShiftsCopyOriginWithoutShiftingStepOrSize() throws Exception {
        var map = new TNTRunConfig(plugin, "map");
        map.setAreaPos1(new Vector(1, 60, 2));
        map.setAreaPos2(new Vector(10, 80, 20));
        map.setSpectatorSpawnPoint(original);
        map.setCopySpawn(original);
        map.setCopies(4);
        map.setCopySize(new Vector(10, 20, 20));
        map.setCopyLayoutOrigin(new Vector(1, 60, 2));
        map.setCopyLayoutStep(new Vector(400, 0, 0));
        var view = (TNTRunConfig) project(map);
        assertPoint(view.getCopySpawn());
        assertPoint(view.getGameSpawnPoint());
        assertEquals(new Vector(5297, 60, -4094), view.getCopyGrid().origin(3));
        assertTrue(view.getCopyBoxes().get(3).contains(5298, 70, -4090));
        assertEquals(5298.5, view.roundPreloadLocations().getLast().getX());
    }

    @Test
    void frostHunterProjectsLocalPositionsAndGateCornersExactlyOnce() throws Exception {
        var map = new FrostHunterConfig(plugin, "hunt");
        map.setAreaPos1(new Vector(1, 60, 2));
        map.setAreaPos2(new Vector(10, 80, 20));
        map.setSpectatorSpawnPoint(original);
        map.setBorderCenter(original);
        map.setTeamSpawnPoints(List.of(ConfiguredLocation.read(RAW)));
        var gate = new BlockBox(new Vector(1, 60, 2), new Vector(10, 80, 20));
        for (var group : FrostHunterConfig.GateList.values()) map.setGates(group, List.of(gate));
        var view = (FrostHunterConfig) project(map);
        assertPoint(view.getBorderCenter());
        assertPoint(view.getGameSpawnPoint());
        assertPoint(view.roundPreloadLocations().getLast());
        assertEquals(SHIFTED, view.getTeamSpawnPoints().getFirst().toVector());
        for (var group : FrostHunterConfig.GateList.values()) {
            assertEquals(
                    List.of(new BlockBox(view.getAreaPos1(), view.getAreaPos2())),
                    view.gates(group));
            assertEquals(List.of(gate), map.gates(group));
        }
        assertEquals(original.toVector(), map.getBorderCenter().toVector());
        assertEquals(List.of(ConfiguredLocation.read(RAW)), map.templateTeamSpawnPoints());
    }

    @Test
    void skyIslandBorderAndTeamLandingsMoveTogether() throws Exception {
        for (var game : List.of(GameTypeEnum.SkyWars, GameTypeEnum.SkyBlockle)) {
            var map = new SkyIslandConfig(plugin, game, "map");
            map.setAreaPos1(new Vector(1, 60, 2));
            map.setAreaPos2(new Vector(10, 80, 20));
            map.setSpectatorSpawnPoint(original);
            map.setBoundaryCenterPoint(original);
            map.setTeamSpawnPoints(List.of(ConfiguredLocation.read(RAW)));
            var view = (SkyIslandConfig) project(map);
            assertPoint(view.resolveMapGeometry().getBoundaryCenter());
            assertPoint(view.getGameSpawnPoint());
            assertEquals(view.getAreaPos1(), view.resolveMapGeometry().getBoundaryMin());
            assertEquals(List.of(ConfiguredLocation.read(RAW)), map.getTeamSpawnPoints());
        }
    }
}
