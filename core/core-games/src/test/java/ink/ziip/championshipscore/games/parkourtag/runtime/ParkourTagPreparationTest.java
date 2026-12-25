package ink.ziip.championshipscore.games.parkourtag.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourtag.geometry.ParkourTagGeometry;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.SpawnTestWorld;
import ink.ziip.championshipscore.support.TestObjects;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

@ExtendWith(ConfigurationStateExtension.class)
class ParkourTagPreparationTest {
    @Test
    void selectionRemindersShowTheAvailableQuotaOnceWithoutSpendingIt() throws Exception {
        loadMessages();
        for (int used : new int[] {0, 3, 4}) {
            checkRemaining(used);
        }
    }

    private void loadMessages() throws Exception {
        CCConfig.PARKOUR_TAG_MAX_CHASER_TIMES = 4;
        try (var reader =
                new InputStreamReader(
                        getClass().getResourceAsStream("/message.yml"), StandardCharsets.UTF_8)) {
            new MessageConfig(allocate(TestPlugin.class))
                    .loadFromConfiguration(YamlConfiguration.loadConfiguration(reader));
        }
    }

    private void checkRemaining(int used) throws Exception {
        Fixture fixture = fixture();
        UUID uuid = new UUID(1, 1);
        for (int i = 0; i < used; i++) fixture.match.getRotation().record(uuid);
        List<String> messages = new ArrayList<>();
        Player player =
                (Player)
                        Proxy.newProxyInstance(
                                Player.class.getClassLoader(),
                                new Class<?>[] {Player.class},
                                (proxy, method, arguments) ->
                                        switch (method.getName()) {
                                            case "getUniqueId" -> uuid;
                                            case "teleport" -> true;
                                            case "sendMessage" -> {
                                                messages.add((String) arguments[0]);
                                                yield null;
                                            }
                                            default -> throw new AssertionError(method.getName());
                                        });
        fixture.right.onlinePlayers = List.of(player);
        fixture.area.startGamePreparation();
        assertEquals(1, messages.size());
        String expected = used == 0 ? "4次" : used == 3 ? "最后一次" : "你已无追击次数，请其他队友担任";
        assertTrue(messages.getFirst().contains(expected), messages.toString());
        assertFalse(messages.getFirst().contains("%times%"));
        fixture.tick.get().run();
        assertEquals(1, messages.size());
        assertEquals(4 - used, fixture.match.getRotation().remaining(uuid));
        assertNull(fixture.match.getRightAreaChaser());
    }

    @Test
    void spendsTwentySecondsAtTheTeamPreparationSpotsBeforeEnteringTheCages() throws Exception {
        Fixture fixture = fixture();
        loadMessages();
        var arrivals = new java.util.HashMap<UUID, Location>();
        var spectators = fixture.spectators;
        doAnswer(
                        call -> {
                            Player p = call.getArgument(0);
                            assertTrue(
                                    call.<java.util.function.BooleanSupplier>getArgument(3)
                                            .getAsBoolean());
                            assertTrue(arrivals.containsKey(p.getUniqueId()));
                            p.setGameMode(call.getArgument(4));
                            call.<Runnable>getArgument(5).run();
                            return null;
                        })
                .when(spectators)
                .respawnParticipant(
                        any(), eq(fixture.area), anyLong(), any(), eq(GameMode.ADVENTURE), any());
        for (TestTeam team : List.of(fixture.right, fixture.left)) {
            team.onlinePlayers =
                    team.getMembers().stream()
                            .map(
                                    id ->
                                            TestObjects.proxy(
                                                    Player.class,
                                                    (p, m, a) ->
                                                            switch (m.getName()) {
                                                                case "getUniqueId" -> id;
                                                                case "sendMessage", "setGameMode" ->
                                                                        null;
                                                                case "teleport" -> {
                                                                    arrivals.put(
                                                                            id, (Location) a[0]);
                                                                    yield true;
                                                                }
                                                                default ->
                                                                        throw new AssertionError(m);
                                                            }))
                            .toList();
        }
        fixture.area.startGamePreparation();
        assertEquals(4, new java.util.HashSet<>(arrivals.values()).size());
        for (var entry : arrivals.entrySet()) {
            var anchor =
                    fixture.right.getMembers().contains(entry.getKey())
                            ? fixture.match.getRightPrepareSpot()
                            : fixture.match.getLeftPrepareSpot();
            assertTrue(entry.getValue().distance(anchor) < 1);
        }
        var returning = fixture.right.onlinePlayers.getFirst();
        var original = arrivals.remove(returning.getUniqueId());
        fixture.area.handlePlayerJoin(returning);
        assertEquals(original, arrivals.get(returning.getUniqueId()));
        assertEquals(GameStageEnum.PREPARATION, fixture.area.getGameStageEnum());
        assertEquals(0, fixture.area.starts);
        fixture.match.setRightAreaChaser(new UUID(1, 1));
        fixture.match.setLeftAreaChaser(new UUID(2, 1));
        assertEquals(List.of(20), fixture.area.countdowns);
        for (int second = 1; second < 20; second++) {
            fixture.tick.get().run();
            assertEquals(20 - second, fixture.area.getTimer());
            assertEquals(20 - second, fixture.area.countdowns.getLast());
            assertEquals(0, fixture.area.starts);
        }
        fixture.tick.get().run();
        assertEquals(0, fixture.area.getTimer());
        assertEquals(1, fixture.area.starts);
        assertEquals(GameStageEnum.COUNTDOWN, fixture.area.getGameStageEnum());
        assertTrue(fixture.cancelled.get());
        assertEquals(new UUID(1, 1), fixture.area.rightChoice);
        assertEquals(new UUID(2, 1), fixture.area.leftChoice);
        assertEquals(20, fixture.area.countdowns.getFirst());
        assertEquals(0, fixture.area.countdowns.getLast());
    }

    @Test
    void displacedCompetitorsReturnToTheirAssignedCage() throws Exception {
        var match = fixture().match;
        var right = new UUID(1, 1);
        var left = new UUID(2, 1);
        match.setRightAreaChaser(right);
        match.setLeftAreaChaser(left);
        assertEquals(match.getRightAreaChaserSpawn(), match.cageSpawn(right));
        assertEquals(match.getLeftAreaChaserSpawn(), match.cageSpawn(left));
        assertEquals(10, match.cageSpawn(new UUID(1, 2)).getBlockX());
        assertEquals(110, match.cageSpawn(new UUID(2, 2)).getBlockX());
        assertNull(match.cageSpawn(new UUID(3, 1)));
    }

    @Test
    void locatorFollowsTheOpposingRunnerHalfOnlyDuringPlay() throws Exception {
        var f = fixture();
        var slot = f.area;
        var rightChaser = new UUID(1, 1);
        var leftChaser = new UUID(2, 1);
        var rightRunner = new UUID(1, 2);
        var leftRunner = new UUID(2, 2);
        f.match.setRightAreaChaser(rightChaser);
        f.match.setLeftAreaChaser(leftChaser);
        assertFalse(slot.providesLocatorBar());
        InstanceFixture.stage(slot, GameStageEnum.PROGRESS);
        assertTrue(slot.providesLocatorBar());
        assertEquals(1, slot.locatorArenaOf(rightChaser));
        assertEquals(1, slot.locatorArenaOf(leftRunner));
        assertEquals(0, slot.locatorArenaOf(leftChaser));
        assertEquals(0, slot.locatorArenaOf(rightRunner));
        assertEquals(-1, slot.locatorArenaOf(UUID.randomUUID()));
        InstanceFixture.stage(slot, GameStageEnum.END);
        assertFalse(slot.providesLocatorBar());
    }

    @Test
    void anInterruptedPreparationCannotStartTheGameLater() throws Exception {
        Fixture fixture = fixture();
        fixture.area.startGamePreparation();
        ink.ziip.championshipscore.support.TestObjects.set(
                fixture.area, "gameStageEnum", GameStageEnum.END);
        fixture.tick.get().run();
        assertTrue(fixture.cancelled.get());
        assertEquals(0, fixture.area.starts);
    }

    @Test
    void aReconnectDuringSelectionReturnsToTheTeamPreparationSpot() throws Exception {
        loadMessages();
        Fixture fixture = fixture();
        List<Location> teleports = new ArrayList<>();
        List<GameMode> modes = new ArrayList<>();
        Player player =
                (Player)
                        Proxy.newProxyInstance(
                                Player.class.getClassLoader(),
                                new Class<?>[] {Player.class},
                                (proxy, method, arguments) ->
                                        switch (method.getName()) {
                                            case "getUniqueId" -> new UUID(1, 1);
                                            case "sendMessage" -> null;
                                            case "teleport" -> {
                                                teleports.add((Location) arguments[0]);
                                                yield true;
                                            }
                                            case "setGameMode" -> {
                                                modes.add((GameMode) arguments[0]);
                                                yield null;
                                            }
                                            default -> throw new AssertionError(method.getName());
                                        });
        fixture.area.handlePlayerJoin(player);
        assertEquals(List.of(fixture.match.getRightPrepareSpot()), teleports);
        assertEquals(List.of(GameMode.ADVENTURE), modes);
        fixture.match.setRightAreaChaser(player.getUniqueId());
        InstanceFixture.stage(fixture.area, GameStageEnum.COUNTDOWN);
        fixture.area.handlePlayerJoin(player);
        assertEquals(fixture.match.getRightAreaChaserSpawn(), teleports.getLast());
        assertSame(player, fixture.area.equipped);
    }

    private record Fixture(
            TestArea area,
            ink.ziip.championshipscore.core.game.spectate.SpectatorManager spectators,
            TestTeam right,
            TestTeam left,
            ParkourTagMatch match,
            AtomicReference<Runnable> tick,
            AtomicBoolean cancelled) {}

    private static Fixture fixture() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var gameManager = allocate(GameManager.class);
        set(plugin, "gameManager", gameManager);
        var area = allocate(TestArea.class);
        set(area, "plugin", plugin);
        set(area, "gameTypeEnum", GameTypeEnum.ParkourTag);
        set(area, "gameStageEnum", GameStageEnum.PREPARATION);
        set(area, "countdowns", new ArrayList<>());

        var tick = new AtomicReference<Runnable>();
        var cancelled = new AtomicBoolean();
        BukkitTask task =
                (BukkitTask)
                        Proxy.newProxyInstance(
                                BukkitTask.class.getClassLoader(),
                                new Class<?>[] {BukkitTask.class},
                                (proxy, method, arguments) -> {
                                    if (method.getName().equals("cancel")) cancelled.set(true);
                                    return null;
                                });
        BukkitScheduler scheduler =
                (BukkitScheduler)
                        Proxy.newProxyInstance(
                                BukkitScheduler.class.getClassLoader(),
                                new Class<?>[] {BukkitScheduler.class},
                                (proxy, method, arguments) -> {
                                    if (method.getName().equals("runTaskTimer")) {
                                        assertEquals(20L, arguments[2]);
                                        assertEquals(20L, arguments[3]);
                                        tick.set((Runnable) arguments[1]);
                                        return task;
                                    }
                                    if (method.getName().equals("runTaskLater")) return task;
                                    throw new AssertionError(method.getName());
                                });
        set(area, "scheduler", scheduler);
        var world = SpawnTestWorld.flat("arena", 63);
        set(
                gameManager,
                "spectatorManager",
                org.mockito.Mockito.mock(
                        ink.ziip.championshipscore.core.game.spectate.SpectatorManager.class));
        set(
                plugin,
                "server",
                TestObjects.proxy(
                        org.bukkit.Server.class,
                        (s, m, a) ->
                                m.getName().equals("getWorld")
                                        ? world
                                        : TestObjects.proxy(
                                                org.bukkit.plugin.PluginManager.class,
                                                (x, y, z) -> null)));
        var config = new ParkourTagConfig(plugin, "arena");
        config.bindActiveRuntimeWorld("arena");
        config.setRightPrepareSpot(new Location(null, 1, 64, 1));
        config.setLeftPrepareSpot(new Location(null, 101, 64, 1));
        config.setRightAreaChaserSpawnPoint(new Location(null, 10, 64, 10));
        config.setLeftAreaChaserSpawnPoint(new Location(null, 110, 64, 10));
        config.setRightAreaEscapeeSpawnPoints(
                List.of(new ConfiguredLocation(null, 110, 64, 20, 0f, 0f)));
        config.setLeftAreaEscapeeSpawnPoints(
                List.of(new ConfiguredLocation(null, 10, 64, 20, 0f, 0f)));
        config.setAreaPos1(new Vector());
        config.setAreaPos2(new Vector(200, 100, 100));
        config.setLeftAreaAreaPos1(new Vector());
        config.setLeftAreaAreaPos2(new Vector(50, 100, 100));
        config.setRightAreaAreaPos1(new Vector(100, 0, 0));
        config.setRightAreaAreaPos2(new Vector(150, 100, 100));
        set(area, "gameConfig", config);
        var right = new TestTeam(1);
        var left = new TestTeam(2);
        var match =
                new ParkourTagMatch(
                        0, right, left, ParkourTagGeometry.from(config), new ParkourTagRotation(4));
        InstanceFixture.silenceParticipants(area);
        var session =
                new ParkourTagSession(
                        InstanceFixture.request(
                                area,
                                List.of(right, left),
                                java.util.stream.Stream.concat(
                                                right.getMembers().stream(),
                                                left.getMembers().stream())
                                        .toList())) {
                    @Override
                    void giveItemToPlayer(Player player) {
                        area.equipped = player;
                    }

                    @Override
                    protected void startGameProgress() {
                        area.start(currentMatch());
                    }
                };
        session.match = match;
        InstanceFixture.bind(session, GameStageEnum.PREPARATION);
        return new Fixture(
                area, gameManager.getSpectatorManager(), right, left, match, tick, cancelled);
    }

    private static final class TestArea extends ArenaSlot<ParkourTagConfig> {
        Player equipped;
        int starts;
        UUID rightChoice, leftChoice;
        List<Integer> countdowns;

        private TestArea() {
            super(null, GameTypeEnum.ParkourTag, null, ParkourTagSession::new);
        }

        @Override
        protected void startGameIntroduction(Runnable onComplete) {
            onComplete.run();
        }

        @Override
        protected void announceGamePreparation(String message, String title, String subtitle) {}

        @Override
        protected void showPreparationCountdown(int seconds) {
            countdowns.add(seconds);
        }

        @Override
        public boolean notAreaPlayer(Player player) {
            return false;
        }

        void start(ParkourTagMatch match) {
            starts++;
            rightChoice = match.getRightAreaChaser();
            leftChoice = match.getLeftAreaChaser();
            transitionTo(GameStageEnum.COUNTDOWN);
        }
    }

    private static final class TestTeam extends ChampionshipTeam {

        List<Player> onlinePlayers = List.of();

        private TestTeam(int id) {
            super(
                    id,
                    "team-" + id,
                    "red",
                    "#FFFFFF",
                    Set.of(new UUID(id, 1), new UUID(id, 2)),
                    null);
        }

        @Override
        public List<Player> getOnlinePlayers() {
            return onlinePlayers;
        }
    }
}
