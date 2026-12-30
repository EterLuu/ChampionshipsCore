package ink.ziip.championshipscore.games.frosthunter.config;

import static ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig.GateList.*;
import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.games.frosthunter.mechanics.BorderTimeline.Stage;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;
import java.util.stream.IntStream;

class FrostHunterConfigTest {
    private TestPlugin plugin;
    private FrostHunterConfig map;

    @BeforeEach
    void init(@TempDir Path folder) throws Exception {
        plugin = allocate(TestPlugin.class);
        set(plugin, "logger", Logger.getAnonymousLogger());
        set(plugin, "classLoader", getClass().getClassLoader());
        map = new FrostHunterConfig(plugin, "arena");
        assertTrue(map.createTemplateDraft(folder.resolve("map.yml"), folder.resolve("assets")));
    }

    private static ConfiguredLocation point(double x) {
        return new ConfiguredLocation(null, x, 70, 0, 0, 0);
    }

    private void setup() {
        map.setAreaPos1(new Vector(-100, 60, -100));
        map.setAreaPos2(new Vector(100, 80, 100));
        map.setBorderCenter(new Location(null, 0, 70, 0));
        map.setSpectatorSpawnPoint(new Location(null, 0, 79, 3));
        map.setTeamSpawnPoints(List.of(point(-10), point(10)));
    }

    @Test
    void blankMapInheritsClockAndHasThreeStagesAndOptionalGates() {
        assertNull(map.timerOverride());
        assertEquals(180, map.getTimer());
        assertEquals(90, map.getCenterOpenRemaining());
        assertEquals(168, map.getInitialSize());
        assertEquals(
                List.of(
                        new Stage(102, 4, 120, 20, 20, 0),
                        new Stage(34, 2, 80, 20, 20, 90),
                        new Stage(24, 0, 30, 0, 5, 0)),
                map.getBorderStages());
        assertFalse(map.onUpperFloor(120, 1));
        assertTrue(map.markPrepareDirty());
        assertNotNull(map.settingsError());
        setup();
        assertTrue(map.markPrepareDirty());
        assertNull(map.settingsError());
        assertEquals(4, map.seats(0).size());
        for (Location p : map.seats(0)) assertEquals(point(-10).toVector(), p.toVector());
        map.setBorderCenter(null);
        assertTrue(map.markPrepareDirty());
        assertNotNull(map.settingsError());
    }

    @Test
    void seatsUseDistinctSafeOffsetsAndFallBackAtAnUnsafeCellOrBorder() {
        setup();
        try (var ground = mockStatic(TeleportPositions.class)) {
            ground.when(() -> TeleportPositions.ground(any()))
                    .thenAnswer(call -> call.getArgument(0));
            var seats = map.seats(0);
            assertEquals(4, Set.copyOf(seats).size());
            for (var seat : seats) {
                assertEquals(1, Math.abs(seat.getX() + 10));
                assertEquals(1, Math.abs(seat.getZ()));
            }
            ground.when(() -> TeleportPositions.ground(seats.getFirst())).thenReturn(null);
            assertEquals(point(-10).toVector(), map.seats(0).getFirst().toVector());
            map.setTeamSpawnPoints(List.of(point(83), point(-10)));
            assertEquals(2, map.seats(0).stream().filter(p -> p.getX() == 83).count());
        }
    }

    @Test
    void distinctInsideSpawnsAndFourSeatsPerTeam() {
        setup();
        var all = IntStream.range(0, 16).mapToObj(FrostHunterConfigTest::point).toList();
        map.setTeamSpawnPoints(all);
        assertTrue(map.markPrepareDirty());
        assertNull(map.settingsError());
        assertTrue(map.formalCapacity(0).fits(16, 4, 64));
        assertFalse(map.formalCapacity(1).fits(16, 5, 64));
        assertFalse(map.formalCapacity(1).fits(16, 4, 65));
        var duplicate = new ConfiguredLocation(null, 0, 70, 0, 90, 45);
        map.setTeamSpawnPoints(List.of(point(0), duplicate));
        assertEquals(1, map.formalCapacity(0).maxTeams());
        assertTrue(map.markPrepareDirty());
        assertNotNull(map.settingsError());
        for (var invalid :
                List.of(
                        List.of(point(0)),
                        List.of(point(0), point(84)),
                        List.of(point(0), point(-85)),
                        List.of(point(0), new ConfiguredLocation(null, 1, 81, 0, 0, 0)),
                        IntStream.range(0, 17).mapToObj(FrostHunterConfigTest::point).toList())) {
            map.setTeamSpawnPoints(invalid);
            assertTrue(map.markPrepareDirty());
            assertNotNull(map.settingsError());
        }
    }

    @Test
    void inclusiveGateBoundsAndAggregateVolumeLimit() {
        setup();
        map.setGates(
                OUTER, List.of(new BlockBox(new Vector(100, 80, 100), new Vector(100, 80, 100))));
        assertTrue(map.markPrepareDirty());
        assertNull(map.settingsError());
        map.setGates(CENTER, List.of(new BlockBox(new Vector(-101, 70, 1), new Vector(0, 70, 1))));
        assertTrue(map.markPrepareDirty());
        assertNotNull(map.settingsError());
        map.setGates(CENTER, List.of(new BlockBox(new Vector(0, 60, 0), new Vector(63, 67, 63))));
        assertTrue(map.markPrepareDirty());
        assertNotNull(map.settingsError());
        map.setGates(OUTER, List.of());
        assertTrue(map.markPrepareDirty());
        assertNull(map.settingsError());
    }

    @Test
    void upperFloorRequiresHeightAndBothThresholds() {
        var yaml = BundledYaml.load(map.getResourceName());
        yaml.set("upper-floor.enabled", true);
        map.loadFromConfiguration(yaml);
        assertTrue(map.getRejectedSettings().contains("upper-floor.min-y"));
        yaml.set("upper-floor.min-y", 75.5);
        map.loadFromConfiguration(yaml);
        assertFalse(map.onUpperFloor(80, 34.01));
        assertFalse(map.onUpperFloor(75.49, 34));
        assertTrue(map.onUpperFloor(75.5, 34));
    }

    @Test
    void malformedStagesAndGatesFailClosed() {
        var yaml = BundledYaml.load(map.getResourceName());
        var first = yaml.getMapList("border.stages").getFirst();
        for (var entry :
                Map.of(
                                "size",
                                168,
                                "trigger-teams",
                                17,
                                "delay-seconds",
                                -1,
                                "duration-seconds",
                                0,
                                "not-before-remaining",
                                -1,
                                "trigger-remaining",
                                "5")
                        .entrySet()) {
            Map<Object, Object> invalid = new HashMap<>(first);
            invalid.put(entry.getKey(), entry.getValue());
            yaml.set("border.stages", List.of(invalid));
            map.loadFromConfiguration(yaml);
            assertTrue(map.getRejectedSettings().contains("border.stages[0]." + entry.getKey()));
        }
        var invalid = new HashMap<Object, Object>(first);
        invalid.put("trigger-teams", 0);
        invalid.put("trigger-remaining", 0);
        yaml.set("border.stages", List.of(first, invalid));
        yaml.set(
                "gates.outer",
                List.of(
                        Map.of(
                                "min",
                                Map.of("x", .5, "y", 1, "z", 0),
                                "max",
                                Map.of("x", 1, "y", 1, "z", 1))));
        map.loadFromConfiguration(yaml);
        assertTrue(
                map.getRejectedSettings()
                        .containsAll(
                                List.of(
                                        "border.stages[1].trigger-teams",
                                        "border.stages[1].trigger-remaining",
                                        "border.stages[1].size",
                                        "gates.outer[0].min")));
    }

    @Test
    void gatesRoundTripAsStructuredLocalVectors(@TempDir Path root) throws Exception {
        var file = root.resolve("map.yml");
        var assets = root.resolve("assets");
        assertTrue(map.createTemplateDraft(file, assets));
        setup();
        var outer = new BlockBox(new Vector(-10, 60, -3), new Vector(-9, 75, 4));
        var inner = new BlockBox(new Vector(0, 64, 1), new Vector(2, 70, 2));
        map.setGates(OUTER, List.of(outer));
        map.setGates(CENTER, List.of(inner));
        assertTrue(map.saveOptions());
        var yaml = Files.readString(file);
        assertFalse(yaml.contains("==:"));
        assertFalse(yaml.contains("world:"));
        var copy = new FrostHunterConfig(plugin, "arena");
        assertTrue(copy.initializeTemplateConfiguration(file, assets));
        assertNull(copy.settingsError());
        assertEquals(List.of(outer), copy.gates(OUTER));
        assertEquals(List.of(inner), copy.gates(CENTER));
        assertEquals(List.of(point(-10), point(10)), copy.templateTeamSpawnPoints());
        assertEquals(map.getBorderStages(), copy.getBorderStages());
        assertEquals(yaml, Files.readString(file));
    }
}
