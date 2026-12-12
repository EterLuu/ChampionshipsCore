package ink.ziip.championshipscore.api.game.skyisland.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.instance.GameAudience;
import ink.ziip.championshipscore.api.game.instance.InstanceFixture;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.api.player.PlayerManager;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Path;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

class SkyIslandCountdownTest {
    private final UUID red = UUID.randomUUID(), blue = UUID.randomUUID();
    private final Map<UUID, Player> online = new HashMap<>();
    private final List<Runnable> nextTick = new ArrayList<>();
    private final List<Location> teleports = new ArrayList<>();
    private final Location redSpawn = new Location(null, 0, 96, 0),
            blueSpawn = new Location(null, 70, 96, 70);
    private Object previousServer;
    private Arena arena;
    private ChampionshipsCore plugin;
    @TempDir Path folder;

    @BeforeEach
    void setup() throws Exception {
        previousServer = field(Bukkit.class, "server").get(null);
        var server =
                proxy(
                        Server.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getPlayer" -> online.get(a[0]);
                                    default -> throw new AssertionError(m);
                                });
        field(Bukkit.class, "server").set(null, server);
        plugin = allocate(ChampionshipsCore.class);
        set(plugin, "server", server);
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        set(plugin, "logger", logger);
        set(plugin, "classLoader", getClass().getClassLoader());
        set(plugin, "gameManager", allocate(GameManager.class));
        var teams = allocate(TeamManager.class);
        var redTeam = new ChampionshipTeam(1, "red", "red", "", Set.of(red), null) {};
        var blueTeam = new ChampionshipTeam(2, "blue", "blue", "", Set.of(blue), null) {};
        set(
                teams,
                "transientTeamByPlayer",
                new java.util.concurrent.ConcurrentHashMap<>(Map.of(red, redTeam, blue, blueTeam)));
        set(plugin, "teamManager", teams);
        var players = allocate(PlayerManager.class);
        set(players, "cachedPlayerName", Map.of(red, "red", blue, "blue"));
        arena = allocate(Arena.class);
        arena.cages = new ArrayList<>();
        set(arena, "plugin", plugin);
        set(arena, "playerManager", players);
        set(arena, "gamePlayers", List.of(red, blue));
        set(arena, "gameTeams", List.of(redTeam, blueTeam));
        set(arena, "teamSpawnLocations", Map.of(redTeam, redSpawn, blueTeam, blueSpawn));
        set(arena, "mounts", new SkyBlockleMounts(arena));
        set(arena, "eliminatedPlayers", new LinkedHashSet<>());
        set(
                arena,
                "scheduler",
                proxy(
                        BukkitScheduler.class,
                        (p, m, a) -> {
                            assertEquals("runTaskLater", m.getName());
                            nextTick.add((Runnable) a[1]);
                            return proxy(BukkitTask.class, (task, n, b) -> null);
                        }));
        for (UUID id : List.of(red, blue)) connect(id);
    }

    private Player connect(UUID id) {
        var player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> id;
                                    case "getGameMode" -> GameMode.SURVIVAL;
                                    case "teleport" -> {
                                        teleports.add((Location) a[0]);
                                        yield true;
                                    }
                                    case "setGameMode" -> {
                                        assertEquals(GameMode.SURVIVAL, a[0]);
                                        yield null;
                                    }
                                    default -> throw new AssertionError(m);
                                });
        online.put(id, player);
        return player;
    }

    private void countdown(GameTypeEnum game) throws Exception {
        var config = new SkyIslandConfig(plugin, game, "map");
        assertTrue(config.initializeConfigurationChecked(folder));
        set(arena, "gameTypeEnum", game);
        set(arena, "gameConfig", config);
        set(arena, "gameStageEnum", GameStageEnum.PREPARATION);
        arena.startGameProgress();
        set(arena, "gameStageEnum", GameStageEnum.COUNTDOWN);
    }

    private void start() throws Exception {
        set(arena, "gameStageEnum", GameStageEnum.PROGRESS);
        arena.atZero.run();
        assertEquals(Set.of(redSpawn, blueSpawn), Set.copyOf(arena.cages));
        assertEquals(2, arena.cages.size());
    }

    @AfterEach
    void restore() throws Exception {
        field(Bukkit.class, "server").set(null, previousServer);
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"SkyWars", "SkyBlockle"})
    void disconnectDuringCountdownCostsSurvivalAndReturnsAsSpectator(GameTypeEnum game)
            throws Exception {
        countdown(game);
        arena.handlePlayerQuit(
                new PlayerQuitEvent(
                        online.remove(red),
                        (Component) null,
                        PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertTrue(arena.getPlayerPointsSnapshot().isEmpty());
        start();
        assertTrue(arena.eliminated(red));
        assertEquals(1, arena.countSurvivingTeams());
        assertEquals(1, arena.getSurvivedPlayerNums());
        assertEquals(Map.of(blue, 8D), arena.getPlayerPointsSnapshot());
        arena.handlePlayerJoin(new PlayerJoinEvent(connect(red), (Component) null));
        assertTrue(teleports.isEmpty());
        assertEquals(1, arena.spectatorRequests);
        arena.atZero.run();
        assertEquals(1, nextTick.size());
        nextTick.getFirst().run();
        assertEquals(Map.of(blue, 58D), arena.getPlayerPointsSnapshot());
        assertEquals(2, arena.cages.size());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"SkyWars", "SkyBlockle"})
    void reconnectBeforeZeroRemainsEligibleUntilActualElimination(GameTypeEnum game)
            throws Exception {
        countdown(game);
        arena.handlePlayerQuit(
                new PlayerQuitEvent(
                        online.remove(red),
                        (Component) null,
                        PlayerQuitEvent.QuitReason.DISCONNECTED));
        arena.handlePlayerJoin(new PlayerJoinEvent(connect(red), (Component) null));
        assertEquals(List.of(redSpawn), teleports);
        start();
        assertTrue(arena.live);
        assertTrue(nextTick.isEmpty());
        assertEquals(2, arena.countSurvivingTeams());
        assertTrue(arena.getPlayerPointsSnapshot().isEmpty());
        arena.addDeathPlayer(online.get(red));
        arena.addDeathPlayer(online.get(red));
        assertEquals(1, nextTick.size());
        nextTick.getFirst().run();
        assertEquals(Map.of(blue, 62D), arena.getPlayerPointsSnapshot());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"SkyWars", "SkyBlockle"})
    void initialAbsenceIsNotFinalUntilTheCountdownEnds(GameTypeEnum game) throws Exception {
        online.remove(red);
        countdown(game);
        assertTrue(arena.getPlayerPointsSnapshot().isEmpty());
        arena.handlePlayerJoin(new PlayerJoinEvent(connect(red), (Component) null));
        start();
        assertEquals(List.of(redSpawn), teleports);
        assertTrue(arena.live);
        assertEquals(2, arena.getSurvivedPlayerNums());
        assertTrue(arena.getPlayerPointsSnapshot().isEmpty());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"SkyWars", "SkyBlockle"})
    void absenteesDoNotScoreForOneAnother(GameTypeEnum game) throws Exception {
        online.remove(red);
        countdown(game);
        arena.handlePlayerQuit(
                new PlayerQuitEvent(
                        online.remove(blue),
                        (Component) null,
                        PlayerQuitEvent.QuitReason.DISCONNECTED));
        start();
        assertEquals(0, arena.countSurvivingTeams());
        nextTick.getFirst().run();
        assertTrue(arena.getPlayerPointsSnapshot().isEmpty());
    }

    private static class Arena extends SkyIslandArea {
        Arena() {
            super(null, null, false);
        }

        List<Location> cages;
        int spectatorRequests;
        boolean live;
        Runnable atZero;

        @Override
        protected void setParticipantMode(GameMode mode) {}

        @Override
        protected void startFinalCountdown(
                int seconds, String title, String start, String subtitle, Runnable onStart) {
            assertEquals(5, seconds);
            atZero = onStart;
        }

        @Override
        void clearGlassCage(Location spawn) {
            cages.add(spawn);
        }

        @Override
        void startLiveRound() {
            live = true;
        }

        @Override
        public Location getSpectatorSpawnLocation() {
            spectatorRequests++;
            return new Location(null, 0, 128, 0);
        }

        @Override
        public void addPlayerPoints(UUID id, double points) {
            InstanceFixture.award(this, id, points);
        }

        @Override
        public void endGame() {
            calculatePoints();
        }

        @Override
        public String getTeamPointsRank() {
            return "";
        }

        @Override
        protected void logGame(Level level, String event, String message) {}

        @Override
        String message(String text) {
            return "";
        }

        @Override
        public GameAudience audience() {
            return new GameAudience(this) {
                @Override
                public void message(String message) {}
            };
        }
    }
}
