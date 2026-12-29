package ink.ziip.championshipscore.games.tntrun.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.games.tntrun.TNTRunManager;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

class TNTRunBoundsTest {
    @Test
    void selectedArenaRestrictsSpawnsTerrainAndPlayerBoundsTogether() throws Exception {
        var area = TNTRunMovementBoundsCases.area(GameStageEnum.WAITING);
        area.slot().getGameConfig().setCopies(4);
        set(area, "venue", TNTRunManager.layout(area.slot().getGameConfig()));
        var world = TNTRunMovementBoundsCases.world("arena");
        var main = new Location(world, -19, 85, -9);
        area.slot().getGameConfig().setCopySpawn(main);
        set(area, "activeSubArenas", List.of(2));
        var selected = main.clone().add(area.slot().getGameConfig().getCopyGrid().delta(2));
        assertTrue(area.slot().notInArea(main));
        assertTrue(area.notInPlayerArea(main));
        assertFalse(area.slot().notInArea(selected));
        assertFalse(area.notInPlayerArea(selected.clone().subtract(0, 15, 0)));
        var spawnSource = TNTRunSession.class.getDeclaredMethod("selectedSpawnPoints");
        spawnSource.setAccessible(true);
        assertEquals(
                List.of(area.slot().getGameConfig().getPlayerSpawnPoints().get(2)),
                spawnSource.invoke(area));
        set(area, "activeSubArenas", List.of(0, 1, 2, 3));
        assertFalse(area.slot().notInArea(main));
        assertEquals(area.slot().getGameConfig().getPlayerSpawnPoints(), spawnSource.invoke(area));
    }

    @Nested
    class TNTRunPlayerBoundsCases {
        @Test
        void fallingBelowTheTemplateSurvivesUntilTheExplicitHeight() {
            TNTRunConfig config = preparedConfig();
            config.setEliminationY(60.5);

            Vector belowTemplate = new Vector(0, 70, 0);
            assertFalse(config.getCopyBoxes().getFirst().contains(belowTemplate));
            assertTrue(config.isInsidePlayerBounds(belowTemplate));
            assertTrue(config.isInsidePlayerBounds(new Vector(0, 60.5, 0)));
            assertFalse(config.isInsidePlayerBounds(new Vector(0, 60.499, 0)));
            assertEquals(
                    80,
                    config.getCopyBoxes().getFirst().getMinY(),
                    "Terrain bounds must stay at the template");
        }

        @Test
        void higherAndNegativeEliminationHeightsAlsoOverrideTheTemplateBottom() {
            TNTRunConfig config = preparedConfig();
            config.setEliminationY(90.0);
            assertFalse(config.isInsidePlayerBounds(new Vector(0, 85, 0)));
            assertTrue(config.isInsidePlayerBounds(new Vector(0, 90, 0)));

            config.setEliminationY(-64.0);
            assertTrue(config.isInsidePlayerBounds(new Vector(0, -64, 0)));
            assertFalse(config.isInsidePlayerBounds(new Vector(0, -64.01, 0)));
        }

        @Test
        void allCopiesKeepTheirOwnFootprintAndTopWithoutIncludingTheGaps() {
            TNTRunConfig config = preparedConfig();
            config.setEliminationY(60.0);
            Vector second = config.getCopyGrid().origin(1).add(new Vector(10, -10, 10));
            assertTrue(config.isInsidePlayerBounds(second));
            assertFalse(config.isInsidePlayerBounds(new Vector(80, 70, 0)), "Gap between copies");
            assertTrue(config.isInsidePlayerBounds(new Vector(-20, 70, -10)));
            assertFalse(
                    config.isInsidePlayerBounds(new Vector(20, 70, 0)), "Maximum X is exclusive");
            assertFalse(
                    config.isInsidePlayerBounds(new Vector(0, 70, 10)), "Maximum Z is exclusive");
            assertFalse(
                    config.isInsidePlayerBounds(new Vector(0, 120, 0)),
                    "Template top is exclusive");
            assertFalse(config.isInsidePlayerBounds(null));
        }

        @Test
        void mapsWithoutExplicitHeightHaveNoPlayableBounds() {
            TNTRunConfig config = preparedConfig();
            assertNull(config.getEliminationY());
            assertEquals(80, config.getDefaultEliminationY());
            assertFalse(config.isInsidePlayerBounds(new Vector(0, 80, 0)));
            assertFalse(config.isInsidePlayerBounds(new Vector(0, 79.999, 0)));
        }

        @Test
        void mapsWithoutGeneratedCopiesHaveNoPlayableBounds() {
            TNTRunConfig config = config();
            config.setAreaPos1(new Vector(-20, 80, -10));
            config.setAreaPos2(new Vector(19, 119, 9));
            config.setEliminationY(60.0);
            assertFalse(config.isInsidePlayerBounds(new Vector(0, 70, 0)));
        }

        @Test
        void configurationAcceptsIntegerAndFractionalHeightsAndClearsRemovedValuesOnReload() {
            TNTRunConfig config = config();
            YamlConfiguration yaml = yaml();
            yaml.set("elimination-y", -64);
            config.loadFromConfiguration(yaml);
            assertEquals(-64.0, config.getEliminationY());
            yaml.set("elimination-y", 60.5);
            config.loadFromConfiguration(yaml);
            assertEquals(60.5, config.getEliminationY());
            yaml.set("elimination-y", null);
            config.loadFromConfiguration(yaml);
            assertNull(config.getEliminationY());
            assertFalse(config.isInsidePlayerBounds(new Vector(0, 70, 0)));
        }

        @Test
        void configurationRejectsNonFiniteHeights() {
            TNTRunConfig config = config();
            for (double value :
                    new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
                YamlConfiguration yaml = yaml();
                yaml.set("elimination-y", value);
                assertThrows(
                        IllegalArgumentException.class, () -> config.loadFromConfiguration(yaml));
            }
        }

        static TNTRunConfig preparedConfig() {
            TNTRunConfig config = config();
            config.setAreaPos1(new Vector(-20, 80, -10));
            config.setAreaPos2(new Vector(19, 119, 9));
            config.prepareCopyGrid(new Vector(40, 40, 20));
            config.setCopies(2);
            return config;
        }

        private static TNTRunConfig config() {
            try {

                TestPlugin plugin = allocate(TestPlugin.class);
                return new TNTRunConfig(plugin, "test");
            } catch (ReflectiveOperationException exception) {
                throw new AssertionError(exception);
            }
        }

        private static YamlConfiguration yaml() {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set("name", "test");
            yaml.set("timer", 180);
            VectorConfig.write(yaml, "bounds.min", new org.bukkit.util.Vector(-20, 80, -10));
            VectorConfig.write(yaml, "bounds.max", new org.bukkit.util.Vector(19, 119, 9));
            ink.ziip.championshipscore.core.config.location.LocationConfig.write(
                    yaml, "spawns.spectator", new Location(null, 0, 100, 0));
            yaml.set("spawn-points", List.of());
            yaml.set("prepare.published", true);
            yaml.set("prepare.dirty", false);
            yaml.set("prepare.revision", 1);
            yaml.set("prepare.world-built", true);
            return yaml;
        }
    }

    @Nested
    class TNTRunMovementBoundsCases {
        @Test
        void progressMovementBelowTheSchematicUsesTheIndependentEliminationHeight()
                throws Exception {
            HeadlessArea area = area(GameStageEnum.PROGRESS);
            World arenaWorld = world("arena");
            Location location = new Location(arenaWorld, 0, 70, 0);
            assertTrue(area.slot().notInArea(location));
            assertFalse(area.notInPlayerArea(location));
            Player player = player(location);
            TNTRunEvents handler = new TNTRunEvents(area);

            handler.handleRoutedPlayerMoveLow(
                    new PlayerMoveEvent(player, location.clone().add(0, 1, 0), location));
            assertEquals(0, area.teleports);
            java.lang.ref.Reference.reachabilityFence(arenaWorld);
        }

        @Test
        void preparationStillReturnsPlayersWhoFallBelowTheTemplateToSpawn() throws Exception {
            HeadlessArea area = area(GameStageEnum.PREPARATION);
            World arenaWorld = world("arena");
            Location location = new Location(arenaWorld, 0, 70, 0);
            TNTRunEvents handler = new TNTRunEvents(area);
            handler.handleRoutedPlayerMoveLow(
                    new PlayerMoveEvent(player(location), location.clone().add(0, 1, 0), location));
            assertEquals(1, area.teleports);
            java.lang.ref.Reference.reachabilityFence(arenaWorld);
        }

        @Test
        void participantBoundsRejectMissingAndDifferentWorlds() throws Exception {
            HeadlessArea area = area(GameStageEnum.PROGRESS);
            assertTrue(area.notInPlayerArea(null));
            assertTrue(area.notInPlayerArea(new Location(null, 0, 70, 0)));
            assertTrue(area.notInPlayerArea(new Location(world("other"), 0, 70, 0)));
            assertTrue(area.notInPlayerArea(new Location(world("arena"), 0, 59.999, 0)));
        }

        @Test
        void spectatorVoidRecoveryKeepsItsOriginalHeightEvenWithALowerEliminationLine()
                throws Exception {
            HeadlessArea area = area(GameStageEnum.PROGRESS);
            area.slot().getGameConfig().setEliminationY(-100.0);
            ((BoundsSlot) area.slot()).spectator = true;
            Location location = new Location(world("arena"), 0, -70, 0);
            AtomicInteger teleports = new AtomicInteger();
            TNTRunEvents handler = new TNTRunEvents(area);
            assertFalse(area.notInPlayerArea(location));
            handler.handleRoutedPlayerMoveLow(
                    new PlayerMoveEvent(player(location, teleports), location.clone(), location));
            assertEquals(1, teleports.get());
        }

        private static HeadlessArea area(GameStageEnum stage) throws Exception {

            HeadlessArea area =
                    InstanceFixture.isolated(HeadlessArea.class, allocate(BoundsSlot.class));
            InstanceFixture.configure(area, TNTRunPlayerBoundsCases.preparedConfig());
            set(area.slot().getGameConfig(), "configuration", new YamlConfiguration());
            area.slot().getGameConfig().bindActiveRuntimeWorld("arena");
            area.slot().getGameConfig().setEliminationY(60.0);
            InstanceFixture.stage(area.slot(), stage);
            set(area, "venue", TNTRunManager.layout(area.slot().getGameConfig()));

            return area;
        }

        private static Player player(Location location) {
            return player(location, new AtomicInteger());
        }

        private static Player player(Location location, AtomicInteger teleports) {
            return (Player)
                    Proxy.newProxyInstance(
                            Player.class.getClassLoader(),
                            new Class<?>[] {Player.class},
                            (proxy, method, args) ->
                                    switch (method.getName()) {
                                        case "getLocation" -> location;
                                        case "setFallDistance" -> null;
                                        case "isGliding" -> false;
                                        case "teleport" -> {
                                            teleports.incrementAndGet();
                                            yield true;
                                        }
                                        default ->
                                                throw new AssertionError(
                                                        "Unexpected player call: "
                                                                + method.getName());
                                    });
        }

        private static World world(String name) {
            return (World)
                    Proxy.newProxyInstance(
                            World.class.getClassLoader(),
                            new Class<?>[] {World.class},
                            (proxy, method, args) ->
                                    switch (method.getName()) {
                                        case "getName" -> name;
                                        case "equals" -> proxy == args[0];
                                        case "hashCode" -> System.identityHashCode(proxy);
                                        default ->
                                                throw new AssertionError(
                                                        "Unexpected world call: "
                                                                + method.getName());
                                    });
        }

        private static final class HeadlessArea extends TNTRunSession {
            int teleports;

            HeadlessArea() {
                super(null);
            }

            @Override
            public Location spectatorSpawn() {
                return new Location(null, 0, 100, 0);
            }

            @Override
            public void teleportPlayerToSpawnPoint(Player p) {
                teleports++;
            }

            @Override
            public void addDeathPlayer(Player p) {
                fail("Player must survive above elimination-y");
            }
        }

        private static final class BoundsSlot extends ArenaSlot<TNTRunConfig> {
            boolean spectator;

            BoundsSlot() {
                super(null, null, null, null);
            }

            @Override
            public String getWorldName() {
                return "arena";
            }

            @Override
            public boolean notAreaPlayer(Player player) {
                return false;
            }

            @Override
            public boolean isIntroductionPhase() {
                return false;
            }

            @Override
            public boolean isManagedSpectator(Player player) {
                return spectator;
            }
        }
    }
}
