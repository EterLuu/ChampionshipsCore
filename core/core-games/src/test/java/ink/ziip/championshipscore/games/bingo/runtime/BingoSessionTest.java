package ink.ziip.championshipscore.games.bingo.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.game.instance.GameAudience;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.bingo.game.BingoRound;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlayerProgressChecks;
import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestObjects;
import ink.ziip.championshipscore.support.TestPlugin;

import io.papermc.paper.threadedregions.scheduler.*;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.Map;
import java.util.function.Consumer;

class BingoSessionTest {
    @Test
    void ridingObservationUsesOnlyTheRoutedPlayerMoveHook() throws Exception {
        var move = org.bukkit.event.player.PlayerMoveEvent.class;
        var hook = BingoEvents.class.getMethod("handleRoutedPlayerMoveHigh", move);
        assertEquals(BingoEvents.class, hook.getDeclaringClass());
        for (var method : BingoEvents.class.getDeclaredMethods())
            if (Arrays.asList(method.getParameterTypes()).contains(move))
                assertFalse(method.isAnnotationPresent(org.bukkit.event.EventHandler.class));
    }

    @Test
    void preparationOwnsTheConfiguredWaitAndRetiredTicksCannotScatterTheNextRun() throws Exception {
        var slot = allocate(TeachingSlot.class);
        var area = InstanceFixture.isolated(Preparing.class, slot);
        var config = new BingoConfig(allocate(TestPlugin.class), "bingo");

        BundledYaml.settings(config, Map.of("Bingo.rules.prepare-time", 3));

        InstanceFixture.configure(area, config);
        InstanceFixture.plugin(area, allocate(TestPlugin.class));
        InstanceFixture.stage(area.slot(), GameStageEnum.PREPARATION);
        var ticks = new ArrayList<Runnable>();
        set(
                area.slot(),
                "scheduler",
                proxy(
                        BukkitScheduler.class,
                        (p, method, args) -> {
                            assertEquals("runTaskTimer", method.getName());
                            assertEquals(20L, args[2]);
                            assertEquals(20L, args[3]);
                            ticks.add((Runnable) args[1]);
                            return proxy(BukkitTask.class, (task, action, params) -> null);
                        }));
        var shown = new ArrayList<Integer>();
        set(area, "recovery", InstanceFixture.recordingRecovery(slot, () -> {}, () -> {}));
        set(
                area,
                "audience",
                new GameAudience(slot) {
                    @Override
                    public void preparation(String message, String title, String subtitle) {}

                    @Override
                    public void preparationCountdown(int seconds) {
                        shown.add(seconds);
                    }
                });

        assertEquals(45, slot.introductionSeconds());
        area.prepareBout(0);
        assertEquals(List.of(3), shown);
        var stale = ticks.getFirst();
        stale.run();
        stale.run();
        assertEquals(List.of(3, 2, 1), shown);
        assertNull(area.getRound());
        InstanceFixture.stage(area.slot(), GameStageEnum.WAITING);
        slot.prepareRunMode(GameRunMode.GAME);
        var next = InstanceFixture.isolated(Preparing.class, slot);
        set(next, "recovery", InstanceFixture.recordingRecovery(slot, () -> {}, () -> {}));
        set(next, "audience", field(area.getClass(), "audience").get(area));
        InstanceFixture.stage(slot, GameStageEnum.PREPARATION);
        BundledYaml.settings(config, Map.of("Bingo.rules.prepare-time", 8));
        next.prepareBout(0);
        stale.run();
        ticks.getLast().run();
        assertEquals(List.of(3, 2, 1, 8, 7), shown);
        assertNull(next.getRound());
        assertNull(area.getRound());
    }

    private static final class TeachingSlot extends BingoSlot {
        TeachingSlot() {
            super(null, null);
        }

        @Override
        public void teleportAllPlayers(Location location) {}
    }

    private static final class Preparing extends BingoSession {
        Preparing() {
            super(null);
        }

        @Override
        public Location spectatorSpawn() {
            return null;
        }
    }

    private static BingoRound newRound() throws Exception {
        var round = allocate(BingoRound.class);
        set(round, "layoutProgress", new BingoRound.LayoutProgress());
        return round;
    }

    @Test
    void preparationSuppressesOnlyOurOwnAdvancementMessages() throws Exception {
        try (var f = new Fixture()) {
            var handler = new BingoEvents(f.area);
            InstanceFixture.stage(f.area.slot(), GameStageEnum.PREPARATION);
            var advancement = proxy(org.bukkit.advancement.Advancement.class, (p, m, a) -> null);
            var message = net.kyori.adventure.text.Component.text("other arena");
            var id = UUID.randomUUID();
            var outsider = proxy(Player.class, (p, m, a) -> id);
            var other =
                    new org.bukkit.event.player.PlayerAdvancementDoneEvent(
                            outsider, advancement, message);
            handler.onAdvancement(other);
            assertSame(message, other.message());
            var ours =
                    new org.bukkit.event.player.PlayerAdvancementDoneEvent(
                            f.player, advancement, message);
            handler.onAdvancement(ours);
            assertNull(ours.message());
        }
    }

    @Nested
    class ProgressChecks {
        @Test
        void aReplacedPlayerCannotReserveAnInventoryCheckForTheCurrentConnection()
                throws Exception {
            try (var f = new Fixture()) {
                var stale = proxy(Player.class, (p, m, a) -> f.id);
                f.area.requestProgressCheck(stale);
                assertTrue(f.tasks.isEmpty());
            }
        }

        @Test
        void inventoryEventsCoalesceAndObsoleteRunsDoNotConsumeTheNewCheck() throws Exception {
            try (var f = new Fixture()) {
                f.area.requestProgressCheck(f.player);
                f.area.requestProgressCheck(f.player);
                assertEquals(1, f.tasks.size());
                set(f.area, "round", newRound());
                f.area.requestProgressCheck(f.player);
                f.tasks.getFirst().run();
                assertEquals(0, f.area.scans);
                f.area.requestProgressCheck(f.player);
                assertEquals(2, f.tasks.size());
                f.tasks.getLast().run();
                assertEquals(1, f.area.scans);
            }
        }

        @Test
        void oldLayoutCannotClaimAReplacementOrConsumeItsCheck() throws Exception {
            try (var f = new Fixture()) {
                var round = newRound();
                set(f.area, "round", round);
                f.area.requestProgressCheck(f.player);
                set(round, "layoutProgress", new BingoRound.LayoutProgress());
                f.area.requestProgressCheck(f.player);
                assertEquals(2, f.tasks.size());
                f.tasks.getFirst().run();
                assertEquals(0, f.area.scans);
                f.tasks.getLast().run();
                assertEquals(1, f.area.scans);
            }
        }

        @Test
        void queuedChecksRevalidateRoleConnectionGenerationAndArenaLifecycle() throws Exception {
            for (String change :
                    List.of(
                            "spectator",
                            "disconnect",
                            "new-generation",
                            "reset",
                            "disposed",
                            "end")) {
                try (var f = new Fixture()) {
                    f.area.requestProgressCheck(f.player);
                    switch (change) {
                        case "spectator" -> f.mode = GameMode.SPECTATOR;
                        case "disconnect" -> f.connected = false;
                        case "new-generation" -> set(f.area.slot(), "startGeneration", 1L);
                        case "reset" -> f.area.resetArena();
                        case "disposed" -> set(f.area.slot(), "disposed", true);
                        case "end" -> InstanceFixture.stage(f.area.slot(), GameStageEnum.END);
                    }
                    f.tasks.getFirst().run();
                    assertEquals(0, f.area.scans, change);
                }
            }
        }
    }

    @Nested
    class TeammateCompass {
        private WorldTriad worlds(long generation) {
            var names = WorldTriad.names("bingo", generation);
            var dimensions = new World[3];
            for (int i = 0; i < dimensions.length; i++) {
                var name = names.get(i);
                var environment = WorldTriad.ENVIRONMENTS.get(i);
                var id = UUID.randomUUID();
                dimensions[i] =
                        proxy(
                                World.class,
                                (p, m, a) ->
                                        switch (m.getName()) {
                                            case "getName" -> name;
                                            case "getEnvironment" -> environment;
                                            case "getSeed" -> 42L;
                                            case "getUID" -> id;
                                            default -> throw new AssertionError(m.getName());
                                        });
            }
            return new WorldTriad(
                    "bingo", generation, 42L, dimensions[0], dimensions[1], dimensions[2]);
        }

        @Test
        void compassRequiresOriginalRoundTeamConnectionAndUnifiedGameplayAdmission()
                throws Exception {
            Object previous = TestObjects.field(Bukkit.class, "server").get(null);
            try {
                UUID id = UUID.randomUUID();
                var area = InstanceFixture.isolated(BingoSession.class);
                var round = TestObjects.allocate(BingoRound.class);
                var team = TestObjects.allocate(ChampionshipTeam.class);
                var members = new HashSet<>(Set.of(id));
                TestObjects.set(team, "members", members);
                var mode = new GameMode[] {GameMode.SURVIVAL};
                var triad = worlds(1);
                TestObjects.set(area, "generation", triad);
                World[] location = {triad.overworld()};
                boolean[] alive = {true}, connected = {true};
                Player player =
                        proxy(
                                Player.class,
                                (p, m, a) ->
                                        switch (m.getName()) {
                                            case "getUniqueId" -> id;
                                            case "getGameMode" -> mode[0];
                                            case "isOnline" -> true;
                                            case "isDead" -> !alive[0];
                                            case "getWorld" -> location[0];
                                            default -> throw new AssertionError(m.getName());
                                        });
                Server server =
                        proxy(
                                Server.class,
                                (p, m, a) -> {
                                    assertEquals("getPlayer", m.getName());
                                    return connected[0] ? player : null;
                                });
                TestObjects.field(Bukkit.class, "server").set(null, server);
                var plugin = TestObjects.allocate(TestPlugin.class);
                TestObjects.set(plugin, "loaded", true);
                var games = TestObjects.allocate(GameManager.class);
                TestObjects.set(plugin, "gameManager", games);
                new ParticipantFixture(games).claim(area.slot(), id);
                var spectatorManager = new SpectatorManager(plugin, games);
                TestObjects.set(spectatorManager, "loaded", true);
                TestObjects.set(games, "spectatorManager", spectatorManager);
                var teams = TestObjects.allocate(TeamManager.class);
                TestObjects.set(plugin, "teamManager", teams);
                var assigned = new java.util.concurrent.ConcurrentHashMap<>(Map.of(id, team));
                TestObjects.set(teams, "transientTeamByPlayer", assigned);
                TestObjects.set(
                        teams, "cachedTeams", new java.util.concurrent.ConcurrentHashMap<>());
                InstanceFixture.plugin(area, plugin);
                InstanceFixture.roster(area, List.of(id));
                InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
                TestObjects.set(area, "round", round);
                long generation = area.slot().captureGameGeneration();
                for (var world : triad.worlds()) {
                    location[0] = world;
                    assertTrue(area.canUseTeammateCompass(player, team, round, generation));
                }
                mode[0] = GameMode.SPECTATOR;
                assertFalse(area.canUseTeammateCompass(player, team, round, generation));
                mode[0] = GameMode.SURVIVAL;
                games.presence().sideline(id, area.slot(), SidelineReason.WAITING);
                assertFalse(area.canUseTeammateCompass(player, team, round, generation));
                games.presence().returnToField(id, area.slot());
                for (String reason :
                        List.of(
                                "round",
                                "generation",
                                "team",
                                "membership",
                                "dead",
                                "reconnect",
                                "world",
                                "end",
                                "disposed")) {
                    switch (reason) {
                        case "round" ->
                                TestObjects.set(
                                        area, "round", TestObjects.allocate(BingoRound.class));
                        case "generation" ->
                                TestObjects.set(area.slot(), "startGeneration", generation + 1);
                        case "team" -> assigned.remove(id);
                        case "membership" -> members.remove(id);
                        case "dead" -> alive[0] = false;
                        case "reconnect" -> connected[0] = false;
                        case "world" -> location[0] = worlds(2).overworld();
                        case "end" -> InstanceFixture.stage(area.slot(), GameStageEnum.END);
                        case "disposed" -> TestObjects.set(area.slot(), "disposed", true);
                    }
                    assertFalse(
                            area.canUseTeammateCompass(player, team, round, generation), reason);
                    TestObjects.set(area, "round", round);
                    TestObjects.set(area.slot(), "startGeneration", generation);
                    InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
                    TestObjects.set(area.slot(), "disposed", false);
                    assigned.put(id, team);
                    members.add(id);
                    alive[0] = true;
                    connected[0] = true;
                    location[0] = triad.overworld();
                }
            } finally {
                TestObjects.field(Bukkit.class, "server").set(null, previous);
            }
        }
    }

    private static final class Area extends BingoSession {
        int scans;

        private Area() {
            super(null);
        }

        @Override
        public void checkPlayerProgress(Player player) {
            scans++;
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Object oldServer = field(Bukkit.class, "server").get(null);
        final Area area = InstanceFixture.isolated(Area.class);
        final List<Runnable> tasks = new ArrayList<>();
        final UUID id = UUID.randomUUID();
        final Player player;
        boolean connected = true;
        GameMode mode = GameMode.SURVIVAL;

        Fixture() throws Exception {
            EntityScheduler scheduler =
                    proxy(
                            EntityScheduler.class,
                            (p, m, a) -> {
                                @SuppressWarnings("unchecked")
                                var callback = (Consumer<ScheduledTask>) a[1];
                                tasks.add(() -> callback.accept(null));
                                return proxy(ScheduledTask.class, (t, method, args) -> null);
                            });
            player =
                    proxy(
                            Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> id;
                                        case "getGameMode" -> mode;
                                        case "isOnline" -> connected;
                                        case "getScheduler" -> scheduler;
                                        default -> throw new AssertionError(m.getName());
                                    });
            Server server =
                    proxy(
                            Server.class,
                            (p, m, a) -> {
                                if (m.getName().equals("getPlayer"))
                                    return connected ? player : null;
                                throw new AssertionError(m.getName());
                            });
            field(Bukkit.class, "server").set(null, server);
            Plugin schedulingPlugin =
                    proxy(
                            Plugin.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "isEnabled" -> true;
                                        case "getServer" -> server;
                                        default -> throw new AssertionError(m.getName());
                                    });
            var plugin = allocate(TestPlugin.class);
            var manager = allocate(GameManager.class);
            set(plugin, "loaded", true);
            set(plugin, "gameManager", manager);
            new ParticipantFixture(manager).claim(area.slot(), id);
            set(manager, "spectatorManager", new SpectatorManager(plugin, manager));
            InstanceFixture.plugin(area, plugin);
            InstanceFixture.roster(area, List.of(id));
            InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
            set(area, "round", newRound());
            set(area, "cardViews", new BingoCardViews());
            set(area, "lastQuitLocations", new HashMap<>());
            set(area, "progressChecks", new PlayerProgressChecks(schedulingPlugin));
        }

        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, oldServer);
        }
    }
}
