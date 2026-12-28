package ink.ziip.championshipscore.games.skyisland.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.game.framework.RespawnAndSpectateTrait;
import ink.ziip.championshipscore.core.game.instance.GameAudience;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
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
    private TestPlugin plugin;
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
        plugin = allocate(TestPlugin.class);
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
        var slot = allocate(CountdownSlot.class);
        arena = InstanceFixture.isolated(Arena.class, slot);
        set(arena, "recovery", InstanceFixture.recordingRecovery(slot, () -> {}, () -> {}));
        set(
                arena,
                "audience",
                new GameAudience(slot) {
                    @Override
                    public void message(String message) {}
                });
        set(
                arena,
                "flow",
                new ink.ziip.championshipscore.core.game.flow.SingleBoutFlow() {
                    @Override
                    public void finishBout(
                            ink.ziip.championshipscore.core.game.session.MatchSession<?> session) {
                        arena.calculatePoints();
                    }
                });

        arena.cages = new ArrayList<>();
        InstanceFixture.plugin(arena, plugin);
        set(plugin, "playerManager", players);
        InstanceFixture.roster(arena, List.of(red, blue));
        set(arena, "teams", List.of(redTeam, blueTeam));
        set(arena, "initialSeats", new HashMap<>());
        set(arena, "teamSpawnLocations", Map.of(redTeam, redSpawn, blueTeam, blueSpawn));
        set(arena, "mounts", new SkyBlockleMounts(arena));
        set(arena, "eliminatedPlayers", new LinkedHashSet<>());
        set(
                arena.slot(),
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

    private final org.bukkit.inventory.PlayerInventory inventory =
            org.mockito.Mockito.mock(org.bukkit.inventory.PlayerInventory.class);

    private Player connect(UUID id) {
        var player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> id;
                                    case "getGameMode" -> GameMode.SURVIVAL;
                                    case "getInventory" -> inventory;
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
        set(arena.slot(), "gameTypeEnum", game);
        InstanceFixture.configure(arena, config);
        InstanceFixture.stage(arena.slot(), GameStageEnum.PREPARATION);
        arena.startGameProgress();
        InstanceFixture.stage(arena.slot(), GameStageEnum.COUNTDOWN);
    }

    private void start() throws Exception {
        InstanceFixture.stage(arena.slot(), GameStageEnum.PROGRESS);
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
    void happyGhastRejectsOtherTeamsAndRosterSpectators(GameTypeEnum game) throws Exception {
        countdown(game);
        start();
        var games = plugin.getGameManager();
        var registry = new ParticipantFixture(games);
        registry.claim(arena.slot(), red, blue);
        var spectators = new SpectatorManager(plugin, games);
        set(spectators, "loaded", true);
        set(games, "spectatorManager", spectators);
        var mount =
                proxy(
                        HappyGhast.class,
                        (p, m, a) -> {
                            if (m.getName().equals("equals")) return p == a[0];
                            throw new AssertionError(m);
                        });
        set(
                arena.mounts(),
                "teamHappyGhasts",
                Map.of(plugin.getTeamManager().getTeamByPlayer(red), mount));
        assertTrue(arena.canRideTeamHappyGhast(online.get(red), mount));
        assertFalse(arena.canRideTeamHappyGhast(online.get(blue), mount));
        registry.spectating(red, arena.slot(), true);
        assertFalse(arena.canRideTeamHappyGhast(online.get(red), mount));
        registry.spectating(red, arena.slot(), false);
        assertTrue(arena.canRideTeamHappyGhast(online.get(red), mount));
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
        assertTrue(arena.slot().getPlayerPointsSnapshot().isEmpty());
        start();
        assertTrue(arena.eliminated(red));
        assertEquals(1, arena.countSurvivingTeams());
        assertEquals(1, arena.getSurvivedPlayerNums());
        assertEquals(Map.of(blue, 8D), arena.slot().getPlayerPointsSnapshot());
        set(plugin, "loaded", true);
        new ParticipantFixture(plugin.getGameManager()).claim(arena.slot(), red, blue);
        var spectators = org.mockito.Mockito.mock(SpectatorManager.class);
        set(plugin.getGameManager(), "spectatorManager", spectators);
        set(arena, "respawns", new RespawnAndSpectateTrait(arena.slot(), plugin));
        var returned = connect(red);
        arena.handlePlayerJoin(returned);
        org.mockito.Mockito.verify(inventory).clear();
        org.mockito.Mockito.verify(spectators)
                .sideline(
                        org.mockito.ArgumentMatchers.eq(returned),
                        org.mockito.ArgumentMatchers.eq(arena.slot()),
                        org.mockito.ArgumentMatchers.eq(SidelineReason.ELIMINATED),
                        org.mockito.ArgumentMatchers.any(Location.class));
        assertTrue(teleports.isEmpty());
        assertEquals(1, arena.spectatorRequests);
        arena.atZero.run();
        assertEquals(1, nextTick.size());
        nextTick.getFirst().run();
        assertEquals(Map.of(blue, 58D), arena.slot().getPlayerPointsSnapshot());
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
        arena.handlePlayerJoin(connect(red));
        assertEquals(List.of(redSpawn), teleports);
        start();
        assertTrue(arena.live);
        assertTrue(nextTick.isEmpty());
        assertEquals(2, arena.countSurvivingTeams());
        assertTrue(arena.slot().getPlayerPointsSnapshot().isEmpty());
        arena.addDeathPlayer(online.get(red));
        arena.addDeathPlayer(online.get(red));
        assertEquals(1, nextTick.size());
        nextTick.getFirst().run();
        assertEquals(Map.of(blue, 62D), arena.slot().getPlayerPointsSnapshot());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"SkyWars", "SkyBlockle"})
    void initialAbsenceIsNotFinalUntilTheCountdownEnds(GameTypeEnum game) throws Exception {
        online.remove(red);
        countdown(game);
        assertTrue(arena.slot().getPlayerPointsSnapshot().isEmpty());
        arena.handlePlayerJoin(connect(red));
        start();
        assertEquals(List.of(redSpawn), teleports);
        assertTrue(arena.live);
        assertEquals(2, arena.getSurvivedPlayerNums());
        assertTrue(arena.slot().getPlayerPointsSnapshot().isEmpty());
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
        assertTrue(arena.slot().getPlayerPointsSnapshot().isEmpty());
    }

    private static class CountdownSlot extends ArenaSlot<SkyIslandConfig> {
        CountdownSlot() {
            super(null, null, null, null);
        }

        @Override
        protected void startFinalCountdown(
                int seconds, String title, String start, String subtitle, Runnable onStart) {
            assertEquals(5, seconds);
            ((Arena) activeSession()).atZero = onStart;
        }

        @Override
        public void addPlayerPoints(UUID id, double points) {
            InstanceFixture.award(this, id, points);
        }

        @Override
        protected void logGame(Level level, String event, String message) {}
    }

    private static class Arena extends SkyIslandSession {
        Arena() {
            super(null);
        }

        List<Location> cages;
        int spectatorRequests;
        boolean live;
        Runnable atZero;

        @Override
        boolean clearGlassCage(Location spawn) {
            cages.add(spawn);
            return true;
        }

        @Override
        void startLiveRound() {
            live = true;
        }

        @Override
        public Location spectatorSpawn() {
            spectatorRequests++;
            return new Location(null, 0, 128, 0);
        }

        @Override
        String message(String text) {
            return "";
        }
    }
}
