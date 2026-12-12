package ink.ziip.championshipscore.api.game.bingo.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.bingo.config.BingoConfig;
import ink.ziip.championshipscore.api.game.bingo.game.BingoRound;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlayerProgressChecks;
import ink.ziip.championshipscore.support.TestObjects;

import io.papermc.paper.threadedregions.scheduler.*;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.function.Consumer;

class BingoAreaTest {
    @Test
    void ridingObservationUsesOnlyTheRoutedPlayerMoveHook() throws Exception {
        var move = org.bukkit.event.player.PlayerMoveEvent.class;
        var hook = BingoHandler.class.getMethod("handleRoutedPlayerMoveHigh", move);
        assertEquals(BingoHandler.class, hook.getDeclaringClass());
        for (var method : BingoHandler.class.getDeclaredMethods())
            if (Arrays.asList(method.getParameterTypes()).contains(move))
                assertFalse(method.isAnnotationPresent(org.bukkit.event.EventHandler.class));
    }

    @Test
    void preparationOwnsTheConfiguredWaitAndRetiredTicksCannotScatterTheNextRun() throws Exception {
        var area = allocate(Preparing.class);
        var config = allocate(BingoConfig.class);
        config.setPermanentEffects(List.of());
        config.setPrepareTime(3);
        config.setScatterRadius(6);
        config.setScatterMaxTries(32);
        set(area, "gameConfig", config);
        set(area, "plugin", allocate(ChampionshipsCore.class));
        set(area, "gameStageEnum", GameStageEnum.PREPARATION);
        var ticks = new ArrayList<Runnable>();
        set(
                area,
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
        area.shown = new ArrayList<>();
        assertEquals(45, area.getIntroductionDurationSeconds());
        area.startFormalPreparation();
        assertEquals(List.of(3), area.shown);
        var stale = ticks.getFirst();
        stale.run();
        stale.run();
        assertEquals(List.of(3, 2, 1), area.shown);
        assertNull(area.getRound());
        set(area, "gameStageEnum", GameStageEnum.WAITING);
        area.prepareRunMode(GameRunMode.GAME);
        set(area, "gameStageEnum", GameStageEnum.PREPARATION);
        config.setPrepareTime(8);
        area.startFormalPreparation();
        stale.run();
        ticks.getLast().run();
        assertEquals(List.of(3, 2, 1, 8, 7), area.shown);
        assertNull(area.getRound());
    }

    private static final class Preparing extends BingoArea {
        List<Integer> shown;

        private Preparing() {
            super(null, null);
        }

        @Override
        public Location getSpectatorSpawnLocation() {
            return null;
        }

        @Override
        public void teleportAllPlayers(Location location) {}

        @Override
        protected void setParticipantMode(GameMode mode) {
            assertEquals(GameMode.ADVENTURE, mode);
        }

        @Override
        protected void resetParticipants() {}

        @Override
        protected void announceGamePreparation(String message, String title, String subtitle) {}

        @Override
        protected void showPreparationCountdown(int seconds) {
            shown.add(seconds);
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
            var handler = allocate(BingoHandler.class);
            handler.setBingoArea(f.area);
            set(f.area, "gameStageEnum", GameStageEnum.PREPARATION);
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
                        case "new-generation" -> set(f.area, "startGeneration", 1L);
                        case "reset" -> f.area.resetArea();
                        case "disposed" -> set(f.area, "disposed", true);
                        case "end" -> set(f.area, "gameStageEnum", GameStageEnum.END);
                    }
                    f.tasks.getFirst().run();
                    assertEquals(0, f.area.scans, change);
                }
            }
        }
    }

    @Nested
    class TeammateCompass {
        @Test
        void compassRequiresOriginalRoundTeamConnectionAndUnifiedGameplayAdmission()
                throws Exception {
            Object previous = TestObjects.field(Bukkit.class, "server").get(null);
            try {
                UUID id = UUID.randomUUID();
                var area = TestObjects.allocate(BingoArea.class);
                var round = TestObjects.allocate(BingoRound.class);
                var team = TestObjects.allocate(ChampionshipTeam.class);
                var members = new HashSet<>(Set.of(id));
                TestObjects.set(team, "members", members);
                var mode = new GameMode[] {GameMode.SURVIVAL};
                var worldName = new String[] {"bingo"};
                boolean[] alive = {true}, connected = {true};
                World world =
                        proxy(
                                World.class,
                                (p, m, a) -> {
                                    assertEquals("getName", m.getName());
                                    return worldName[0];
                                });
                Player player =
                        proxy(
                                Player.class,
                                (p, m, a) ->
                                        switch (m.getName()) {
                                            case "getUniqueId" -> id;
                                            case "getGameMode" -> mode[0];
                                            case "isOnline" -> true;
                                            case "isDead" -> !alive[0];
                                            case "getWorld" -> world;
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
                var plugin = TestObjects.allocate(ChampionshipsCore.class);
                TestObjects.set(plugin, "loaded", true);
                var games = TestObjects.allocate(GameManager.class);
                TestObjects.set(plugin, "gameManager", games);
                new ParticipantFixture(games).claim(area, id);
                var spectatorManager = new SpectatorManager(plugin, games);
                var spectators =
                        new ink.ziip.championshipscore.api.game.spectate.SpectatorFixture(
                                spectatorManager);
                TestObjects.set(spectatorManager, "loaded", true);
                TestObjects.set(games, "spectatorManager", spectatorManager);
                var teams = TestObjects.allocate(TeamManager.class);
                TestObjects.set(plugin, "teamManager", teams);
                var assigned = new java.util.concurrent.ConcurrentHashMap<>(Map.of(id, team));
                TestObjects.set(teams, "transientTeamByPlayer", assigned);
                TestObjects.set(
                        teams, "cachedTeams", new java.util.concurrent.ConcurrentHashMap<>());
                TestObjects.set(area, "plugin", plugin);
                TestObjects.set(area, "gamePlayers", List.of(id));
                TestObjects.set(area, "gameStageEnum", GameStageEnum.PROGRESS);
                TestObjects.set(area, "round", round);
                long generation = area.captureGameGeneration();
                assertTrue(area.canUseTeammateCompass(player, team, round, generation));
                mode[0] = GameMode.SPECTATOR;
                assertFalse(area.canUseTeammateCompass(player, team, round, generation));
                mode[0] = GameMode.SURVIVAL;
                spectators.put(id, area);
                assertFalse(area.canUseTeammateCompass(player, team, round, generation));
                spectators.clear();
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
                                TestObjects.set(area, "startGeneration", generation + 1);
                        case "team" -> assigned.remove(id);
                        case "membership" -> members.remove(id);
                        case "dead" -> alive[0] = false;
                        case "reconnect" -> connected[0] = false;
                        case "world" -> worldName[0] = "lobby";
                        case "end" -> TestObjects.set(area, "gameStageEnum", GameStageEnum.END);
                        case "disposed" -> TestObjects.set(area, "disposed", true);
                    }
                    assertFalse(
                            area.canUseTeammateCompass(player, team, round, generation), reason);
                    TestObjects.set(area, "round", round);
                    TestObjects.set(area, "startGeneration", generation);
                    TestObjects.set(area, "gameStageEnum", GameStageEnum.PROGRESS);
                    TestObjects.set(area, "disposed", false);
                    assigned.put(id, team);
                    members.add(id);
                    alive[0] = true;
                    connected[0] = true;
                    worldName[0] = "bingo";
                }
            } finally {
                TestObjects.field(Bukkit.class, "server").set(null, previous);
            }
        }
    }

    private static final class Area extends BingoArea {
        int scans;

        private Area() {
            super(null, null);
        }

        @Override
        public void checkPlayerProgress(Player player) {
            scans++;
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Object oldServer = field(Bukkit.class, "server").get(null);
        final Area area = allocate(Area.class);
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
            var plugin = allocate(ChampionshipsCore.class);
            var manager = allocate(GameManager.class);
            set(plugin, "loaded", true);
            set(plugin, "gameManager", manager);
            new ParticipantFixture(manager).claim(area, id);
            set(manager, "spectatorManager", new SpectatorManager(plugin, manager));
            set(area, "plugin", plugin);
            set(area, "gamePlayers", List.of(id));
            set(area, "gameStageEnum", GameStageEnum.PROGRESS);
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
