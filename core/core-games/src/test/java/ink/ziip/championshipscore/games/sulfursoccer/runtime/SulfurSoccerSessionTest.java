package ink.ziip.championshipscore.games.sulfursoccer.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.SulfurSoccerMessages;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.games.sulfursoccer.mechanics.SulfurSoccerSpawns;
import ink.ziip.championshipscore.games.sulfursoccer.support.SulfurSoccerTestFixtures;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestObjects;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@ExtendWith(ConfigurationStateExtension.class)
class SulfurSoccerSessionTest {
    @Nested
    class SulfurSoccerSessionRulesCases {
        private SulfurSoccerSession area;

        @Test
        void arenaRosterShapeIsIndependentOfTheManagerAttendanceGate() throws Exception {
            var team =
                    new ChampionshipTeam(1, "red", "red", "", Set.of(UUID.randomUUID()), null) {};
            var method =
                    SulfurSoccerSlot.class.getDeclaredMethod(
                            "hasSupportedRoster", ChampionshipTeam.class);
            method.setAccessible(true);
            assertTrue((Boolean) method.invoke(null, team));
        }

        @BeforeEach
        void setup() throws Exception {

            area = InstanceFixture.isolated(SulfurSoccerSession.class);
            set("gameConfig", SulfurSoccerTestFixtures.config());
            set("teams", List.of(new Pause.Team(1), new Pause.Team(2)));
            set("field", new BoundingBox(-20, 0, -10, 21, 9, 11));
            set("pitchFloorY", 1.0);
            set("pearlReadyTicks", new HashMap<UUID, Integer>());
            set("pearls", new HashMap<UUID, EnderPearl>());
        }

        @Test
        void rejectsPearlsOutsideThePitchInOtherWorldsAndAboveTwoBlocksButAllowsTheExactLimit() {
            World world = world("soccer");
            assertTrue(area.validPearlDestination(new Location(world, 0, 1, 0)));
            assertTrue(area.validPearlDestination(new Location(world, 0, 3, 0)));
            for (Location location :
                    new Location[] {
                        new Location(world, 0, 3.001, 0),
                        new Location(world, 21, 1, 0),
                        new Location(world, 0, 1, 11),
                        new Location(world, -20.01, 1, 0),
                        new Location(world, 0, -1, 0),
                        new Location(world, Double.NaN, 1, 0),
                        new Location(world("other"), 0, 1, 0),
                        new Location(null, 0, 1, 0)
                    })
                assertFalse(
                        area.validPearlDestination(location), String.valueOf(location.toVector()));
            assertFalse(area.validPearlDestination(null));
        }

        @Test
        void pearlCooldownIsIndependentPerPlayerAndLastsExactlyEightSecondsAcrossCountdowns()
                throws Exception {
            UUID id = UUID.randomUUID(), other = UUID.randomUUID();
            List<Integer> visualCooldowns = new ArrayList<>();
            Player player =
                    (Player)
                            Proxy.newProxyInstance(
                                    Player.class.getClassLoader(),
                                    new Class<?>[] {Player.class},
                                    (p, m, a) ->
                                            switch (m.getName()) {
                                                case "getUniqueId" -> id;
                                                case "setCooldown" -> {
                                                    visualCooldowns.add((Integer) a[1]);
                                                    yield null;
                                                }
                                                case "isOnline" -> false;
                                                default -> throw new AssertionError(m.getName());
                                            });
            EnderPearl pearl =
                    (EnderPearl)
                            Proxy.newProxyInstance(
                                    EnderPearl.class.getClassLoader(),
                                    new Class<?>[] {EnderPearl.class},
                                    (p, m, a) ->
                                            m.getName().equals("getUniqueId")
                                                    ? UUID.randomUUID()
                                                    : null);
            List<Runnable> tasks = new ArrayList<>();
            BukkitScheduler scheduler =
                    (BukkitScheduler)
                            Proxy.newProxyInstance(
                                    BukkitScheduler.class.getClassLoader(),
                                    new Class<?>[] {BukkitScheduler.class},
                                    (p, m, a) -> {
                                        assertEquals("runTaskLater", m.getName());
                                        assertEquals(1L, a[2]);
                                        tasks.add((Runnable) a[1]);
                                        return null;
                                    });
            set("scheduler", scheduler);
            area.recordPearlLaunch(player, pearl);
            assertEquals(List.of(160), visualCooldowns);
            assertEquals(160, area.pearlCooldown(id));
            assertEquals(0, area.pearlCooldown(other));
            set("gameStageEnum", GameStageEnum.COUNTDOWN);
            set("ticks", 159);
            assertEquals(1, area.pearlCooldown(id));
            set("ticks", 160);
            assertEquals(0, area.pearlCooldown(id));
            assertEquals(1, tasks.size());
            assertDoesNotThrow(
                    tasks.getFirst()::run,
                    "A disconnected player must not receive an asynchronous inventory update");
        }

        @Test
        void openingKickoffResetsEveryPlayersPearlToAFullEightSeconds() throws Exception {
            UUID id = UUID.randomUUID();
            List<Integer> cooldowns = new ArrayList<>();
            Player player =
                    (Player)
                            Proxy.newProxyInstance(
                                    Player.class.getClassLoader(),
                                    new Class<?>[] {Player.class},
                                    (p, m, a) ->
                                            switch (m.getName()) {
                                                case "getUniqueId" -> id;
                                                case "setCooldown" -> {
                                                    cooldowns.add((Integer) a[1]);
                                                    yield null;
                                                }
                                                default -> throw new AssertionError(m.getName());
                                            });
            set("ticks", 4200);
            area.startPearlCooldown(player);
            assertEquals(160, area.pearlCooldown(id));
            assertEquals(List.of(160), cooldowns);
            set("ticks", 4359);
            assertEquals(1, area.pearlCooldown(id));
            set("ticks", 4360);
            assertEquals(0, area.pearlCooldown(id));
            area.startPearlCooldown(player);
            assertEquals(160, area.pearlCooldown(id));
        }

        @Test
        void kickoffCountdownUsesUnifiedArenaSlotTemplates() throws Exception {
            var titleMethod =
                    ink.ziip.championshipscore.core.game.instance.SlotLifecycle.class
                            .getDeclaredMethod("getFinalCountdownTitle", int.class);
            var subtitleMethod =
                    ink.ziip.championshipscore.core.game.instance.SlotLifecycle.class
                            .getDeclaredMethod(
                                    "getFinalCountdownSubtitle", String.class, int.class);
            titleMethod.setAccessible(true);
            subtitleMethod.setAccessible(true);
            String originalCount = GameMessages.GAME_START_COUNT_DOWN_TITLE;
            String originalSub = GameMessages.GAME_START_COUNT_DOWN_SUBTITLE;
            String originalName = GameMessages.GAME_SULFUR_SOCCER;
            try {
                GameMessages.GAME_START_COUNT_DOWN_TITLE = "&#ff6b26&l%time%";
                GameMessages.GAME_START_COUNT_DOWN_SUBTITLE =
                        "&#fff566&l%game% &#bababa•&#ededed 即将开始";
                GameMessages.GAME_SULFUR_SOCCER = "硫方足球";
                set("gameTypeEnum", ink.ziip.championshipscore.spi.game.GameTypeEnum.SulfurSoccer);
                assertEquals("&#ff6b26&l5", titleMethod.invoke(area.slot(), 5));
                assertEquals(
                        "&#fff566&l硫方足球 &#bababa•&#ededed 即将开始",
                        subtitleMethod.invoke(area.slot(), "ignored", 5));
            } finally {
                GameMessages.GAME_START_COUNT_DOWN_TITLE = originalCount;
                GameMessages.GAME_START_COUNT_DOWN_SUBTITLE = originalSub;
                GameMessages.GAME_SULFUR_SOCCER = originalName;
            }
        }

        @Test
        void discardsQueuedPearlRefillsAfterResetAndWhenPlayHasEnded() throws Exception {
            UUID id = UUID.randomUUID();
            List<Integer> cooldowns = new ArrayList<>();
            Player player =
                    (Player)
                            Proxy.newProxyInstance(
                                    Player.class.getClassLoader(),
                                    new Class<?>[] {Player.class},
                                    (p, m, a) ->
                                            switch (m.getName()) {
                                                case "getUniqueId" -> id;
                                                case "isOnline" -> true;
                                                case "setCooldown" -> {
                                                    cooldowns.add((Integer) a[1]);
                                                    yield null;
                                                }
                                                case "getInventory" ->
                                                        throw new AssertionError(
                                                                "A stale refill must not mutate the"
                                                                        + " inventory");
                                                default -> throw new AssertionError(m.getName());
                                            });
            InstanceFixture.roster(area, List.of(id));
            set("gameStageEnum", GameStageEnum.PREPARATION);
            var match = new SulfurSoccerMatch(5);
            match.startWarmup(180);
            set("match", match);
            List<Runnable> tasks = new ArrayList<>();
            set(
                    "scheduler",
                    Proxy.newProxyInstance(
                            BukkitScheduler.class.getClassLoader(),
                            new Class<?>[] {BukkitScheduler.class},
                            (p, m, a) -> {
                                tasks.add((Runnable) a[1]);
                                return null;
                            }));
            EnderPearl pearl =
                    (EnderPearl)
                            Proxy.newProxyInstance(
                                    EnderPearl.class.getClassLoader(),
                                    new Class<?>[] {EnderPearl.class},
                                    (p, m, a) -> UUID.randomUUID());
            area.recordPearlLaunch(player, pearl);
            assertEquals(List.of(160), cooldowns);
            set("pearlGeneration", 1L);
            assertDoesNotThrow(tasks.getFirst()::run);
            set("pearls", new HashMap<UUID, EnderPearl>());
            area.recordPearlLaunch(player, pearl);
            assertEquals(2, tasks.size());
            set("gameStageEnum", GameStageEnum.END);
            assertDoesNotThrow(tasks.getLast()::run);
        }

        @Test
        void warmupAllowsPlayDuringPreparationButOtherPreparationAndCountdownDoNot()
                throws Exception {
            var match = new SulfurSoccerMatch(5);
            set("match", match);
            set("gameStageEnum", GameStageEnum.PREPARATION);
            assertFalse(area.isPlayPhase());
            match.startWarmup(180);
            assertTrue(area.isPlayPhase());
            assertEquals(180, area.remainingSeconds());
            assertEquals("试踢 03:00（不计分）", area.getStateText());
            set("paused", true);
            assertEquals("等待选手重连", area.getStateText());
            set("gameStageEnum", GameStageEnum.COUNTDOWN);
            assertFalse(area.isPlayPhase());
        }

        private static World world(String name) {
            return (World)
                    Proxy.newProxyInstance(
                            World.class.getClassLoader(),
                            new Class<?>[] {World.class},
                            (p, m, a) -> {
                                if (m.getName().equals("getName")) return name;
                                throw new AssertionError(m.getName());
                            });
        }

        private void set(String name, Object value) throws Exception {
            switch (name) {
                case "gameConfig" -> InstanceFixture.configure(area, (SulfurSoccerConfig) value);
                case "gameStageEnum" -> InstanceFixture.stage(area.slot(), (GameStageEnum) value);
                case "scheduler", "gameTypeEnum" -> TestObjects.set(area.slot(), name, value);
                default -> TestObjects.set(area, name, value);
            }
        }
    }

    @Nested
    class Pause {
        @Test
        void refereePauseSurvivesTicksAndReconnectUntilExplicitResume() throws Exception {
            SulfurSoccerMessages.SULFUR_SOCCER_PAUSED = "paused";
            SulfurSoccerMessages.SULFUR_SOCCER_RESUMED = "resumed";
            SulfurSoccerMessages.SULFUR_SOCCER_SCORE = "score";
            var area = InstanceFixture.isolated(SulfurSoccerSession.class);
            var plugin = TestObjects.allocate(ink.ziip.championshipscore.support.TestPlugin.class);
            TestObjects.set(
                    plugin,
                    "gameManager",
                    TestObjects.allocate(
                            ink.ziip.championshipscore.core.game.manager.GameManager.class));
            List<String> announcements = new ArrayList<>();
            TestObjects.set(
                    area,
                    "audience",
                    new ink.ziip.championshipscore.core.game.instance.GameAudience(area.slot()) {
                        @Override
                        public void message(String message) {
                            announcements.add(message);
                        }

                        @Override
                        public void actionBar(String message) {}
                    });
            InstanceFixture.plugin(area, plugin);
            InstanceFixture.configure(area, TestObjects.allocate(SulfurSoccerConfig.class));
            InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
            TestObjects.set(area, "pearls", new HashMap<>());
            Team right = new Team(1), left = new Team(2);
            TestObjects.set(area, "teams", List.of(right, left));
            TestObjects.set(area, "match", new SulfurSoccerMatch(3));
            var tick = SulfurSoccerSession.class.getDeclaredMethod("tick");
            tick.setAccessible(true);
            assertTrue(area.pauseMatch());
            for (int i = 0; i < 10; i++) tick.invoke(area);
            assertTrue(area.isPaused());
            right.online = false;
            tick.invoke(area);
            assertTrue(area.resumeMatch());
            assertTrue(area.isPaused(), "Offline roster still requires a pause");
            assertTrue(area.pauseMatch(), "Referee may retain a pause while players reconnect");
            right.online = true;
            tick.invoke(area);
            assertTrue(area.isPaused());
            assertTrue(area.resumeMatch());
            assertFalse(area.isPaused());
            right.online = false;
            tick.invoke(area);
            assertTrue(area.isPaused());
            right.online = true;
            tick.invoke(area);
            assertEquals(List.of("paused", "resumed", "paused", "resumed"), announcements);
            assertFalse(area.isPaused());
        }

        static final class Team extends ChampionshipTeam {
            boolean online = true;
            final Player player = TestObjects.proxy(Player.class, (p, m, a) -> null);

            Team(int id) {
                super(id, "team", "red", "", Set.of(UUID.randomUUID()), null);
            }

            @Override
            public List<Player> getOnlinePlayers() {
                return online ? List.of(player) : List.of();
            }

            @Override
            public String getColoredName() {
                return "team";
            }
        }
    }

    @Nested
    class SulfurSoccerSpawnsCases {
        @Test
        void redistributesFourMidfieldPointsIntoThreeAndFindsTheIsolatedKeeperQuartz()
                throws Exception {
            var config = SulfurSoccerTestFixtures.config();
            config.setRightSpawnPoints(
                    List.of(
                            new ConfiguredLocation("soccer", 4, 1, -6, 90f, 0f),
                            new ConfiguredLocation("soccer", 4, 1, -2, 90f, 0f),
                            new ConfiguredLocation("soccer", 4, 1, 2, 90f, 0f),
                            new ConfiguredLocation("soccer", 4, 1, 6, 90f, 0f)));
            config.setLeftSpawnPoints(
                    List.of(
                            new ConfiguredLocation("soccer", -4, 1, -6, -90f, 0f),
                            new ConfiguredLocation("soccer", -4, 1, -2, -90f, 0f),
                            new ConfiguredLocation("soccer", -4, 1, 2, -90f, 0f),
                            new ConfiguredLocation("soccer", -4, 1, 6, -90f, 0f)));
            var world =
                    world(
                            Map.of(
                                    "12:0:0",
                                    Material.QUARTZ_BLOCK,
                                    "-12:0:0",
                                    Material.SMOOTH_QUARTZ,
                                    "16:0:0",
                                    Material.QUARTZ_BLOCK,
                                    "16:0:1",
                                    Material.QUARTZ_BLOCK,
                                    "19:0:0",
                                    Material.QUARTZ_BLOCK));
            var layout = SulfurSoccerSpawns.resolve(world, config);
            assertEquals(
                    List.of(
                            new Vector(4, 1, -6),
                            new Vector(4, 1, 0),
                            new Vector(4, 1, 6),
                            new Vector(12.5, 1, 0.5)),
                    layout.right().stream().map(p -> p.toVector()).toList());
            assertEquals(new Vector(-11.5, 1, 0.5), layout.left().get(3).toVector());
            assertEquals(1, layout.floorY());
            assertTrue(
                    layout.right().stream()
                            .allMatch(p -> p.getWorld() == world && p.getYaw() == 90));
            assertEquals(
                    4,
                    config.getRightSpawnPoints().size(),
                    "Resolving a match must not rewrite the published configuration");
        }

        @Test
        void worksWhenThePitchRunsAlongZAndTheFourthReferenceIsAlreadyTheKeeper() throws Exception {
            var config = SulfurSoccerTestFixtures.config();
            config.setAreaPos1(new Vector(-10, 0, -20));
            config.setAreaPos2(new Vector(10, 8, 20));
            config.setRightAreaPos1(new Vector(-10, 0, 0));
            config.setRightAreaPos2(new Vector(10, 8, 20));
            config.setLeftAreaPos1(new Vector(-10, 0, -20));
            config.setLeftAreaPos2(new Vector(10, 8, -1));
            config.setRightGoalPos1(new Vector(-2, 0, 18));
            config.setRightGoalPos2(new Vector(2, 3, 20));
            config.setLeftGoalPos1(new Vector(-2, 0, -20));
            config.setLeftGoalPos2(new Vector(2, 3, -18));
            config.setRightSpawnPoints(
                    List.of(
                            new ConfiguredLocation("soccer", -6, 1, 4, 180f, 0f),
                            new ConfiguredLocation("soccer", 0, 1, 4, 180f, 0f),
                            new ConfiguredLocation("soccer", 6, 1, 4, 180f, 0f),
                            new ConfiguredLocation("soccer", 0.5, 1, 12.5, 180f, 0f)));
            config.setLeftSpawnPoints(
                    List.of(
                            new ConfiguredLocation("soccer", -6, 1, -4, 0f, 0f),
                            new ConfiguredLocation("soccer", 0, 1, -4, 0f, 0f),
                            new ConfiguredLocation("soccer", 6, 1, -4, 0f, 0f),
                            new ConfiguredLocation("soccer", 0.5, 1, -11.5, 0f, 0f)));
            var layout =
                    SulfurSoccerSpawns.resolve(
                            world(
                                    Map.of(
                                            "0:0:12",
                                            Material.QUARTZ_BLOCK,
                                            "0:0:-12",
                                            Material.QUARTZ_BLOCK)),
                            config);
            assertEquals(
                    List.of(
                            new Vector(-6, 1, 4),
                            new Vector(0, 1, 4),
                            new Vector(6, 1, 4),
                            new Vector(0.5, 1, 12.5)),
                    layout.right().stream().map(p -> p.toVector()).toList());
            assertEquals(180, layout.right().get(3).getYaw());
        }

        @Test
        void doesNotMistakeQuartzLinesOrBlockedMarkersForKeeperSpawns() throws Exception {
            var config = SulfurSoccerTestFixtures.config();
            for (Map<String, Material> blocks :
                    List.of(
                            Map.<String, Material>of(),
                            Map.of(
                                    "12:0:0",
                                    Material.QUARTZ_BLOCK,
                                    "13:0:0",
                                    Material.QUARTZ_BLOCK),
                            Map.of("12:0:0", Material.QUARTZ_BLOCK, "12:2:0", Material.STONE))) {
                var error =
                        assertThrows(
                                IllegalArgumentException.class,
                                () -> SulfurSoccerSpawns.resolve(world(blocks), config));
                assertTrue(error.getMessage().contains("独立石英"));
            }
        }

        @Test
        void usesTheConfiguredKeeperMarkerWhenMoreThanOneIsolatedQuartzExists() throws Exception {
            var config = SulfurSoccerTestFixtures.config();
            var world =
                    world(
                            Map.of(
                                    "12:0:0",
                                    Material.QUARTZ_BLOCK,
                                    "16:0:0",
                                    Material.QUARTZ_BLOCK,
                                    "-12:0:0",
                                    Material.QUARTZ_BLOCK));
            var error =
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> SulfurSoccerSpawns.resolve(world, config));
            assertTrue(error.getMessage().contains("第 4 个出生点"));
            config.setRightSpawnPoints(
                    List.of(
                            new ConfiguredLocation("soccer", 4, 1, -6, 90f, 0f),
                            new ConfiguredLocation("soccer", 4, 1, 0, 90f, 0f),
                            new ConfiguredLocation("soccer", 4, 1, 6, 90f, 0f),
                            new ConfiguredLocation("soccer", 12.5, 1, 0.5, 90f, 0f)));
            var layout = SulfurSoccerSpawns.resolve(world, config);
            assertEquals(new Vector(12.5, 1, 0.5), layout.right().get(3).toVector());
        }

        @Test
        void acceptsThePublishedStadiumsWhiteConcreteMarkerAndIgnoresConnectedWhiteLines()
                throws Exception {
            var config = SulfurSoccerTestFixtures.config();
            var world =
                    world(
                            Map.of(
                                    "12:0:0",
                                    Material.WHITE_CONCRETE,
                                    "-12:0:0",
                                    Material.WHITE_CONCRETE,
                                    "16:0:0",
                                    Material.WHITE_CONCRETE,
                                    "16:0:1",
                                    Material.WHITE_CONCRETE));
            var layout = SulfurSoccerSpawns.resolve(world, config);
            assertEquals(new Vector(12.5, 1, 0.5), layout.right().get(3).toVector());
            assertEquals(new Vector(-11.5, 1, 0.5), layout.left().get(3).toVector());
        }

        private static World world(Map<String, Material> blocks) {
            return (World)
                    Proxy.newProxyInstance(
                            World.class.getClassLoader(),
                            new Class<?>[] {World.class},
                            (proxy, method, args) -> {
                                if (!method.getName().equals("getBlockAt"))
                                    throw new AssertionError(method.getName());
                                Material material =
                                        blocks.getOrDefault(
                                                args[0] + ":" + args[1] + ":" + args[2],
                                                Material.AIR);
                                return Proxy.newProxyInstance(
                                        Block.class.getClassLoader(),
                                        new Class<?>[] {Block.class},
                                        (p, m, a) ->
                                                switch (m.getName()) {
                                                    case "getType" -> material;
                                                    case "isPassable" -> material == Material.AIR;
                                                    default ->
                                                            throw new AssertionError(m.getName());
                                                });
                            });
        }
    }
}
