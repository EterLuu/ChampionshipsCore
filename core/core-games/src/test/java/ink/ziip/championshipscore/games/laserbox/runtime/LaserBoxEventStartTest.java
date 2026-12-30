package ink.ziip.championshipscore.games.laserbox.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.manager.ScopedEventRouter;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.venue.PairedCopyVenue;
import ink.ziip.championshipscore.core.schedule.FormalPairingScheduler;
import ink.ziip.championshipscore.core.schedule.FormalRoundFixture;
import ink.ziip.championshipscore.core.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.runtime.LaserChoices;
import ink.ziip.championshipscore.games.laserbox.LaserBoxManager;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxLesson;
import ink.ziip.championshipscore.games.prepare.PrepareFixture;
import ink.ziip.championshipscore.games.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

@ExtendWith(ConfigurationStateExtension.class)
class LaserBoxEventStartTest {
    private static LaserChoices choices(LaserBoxSession area) throws Exception {
        return (LaserChoices) field(LaserBoxLoadout.class, "choices").get(area.loadout());
    }

    private static LaserBoxIntroductionSession lesson(Fixture fixture) {
        var lanes = new ArrayList<LaserBoxLesson.Lane>();
        for (int lane = 0; lane < 4; lane++) {
            var pads = new ArrayList<ConfiguredLocation>();
            int z = lane * 50;
            for (int pad = 0; pad < 16; pad++)
                pads.add(new ConfiguredLocation(null, pad * 6, 2, z, 0, 0));
            lanes.add(
                    new LaserBoxLesson.Lane(
                            pads,
                            new BlockBox(new Vector(-8, -6, z - 8), new Vector(97, 21, z + 7))));
        }
        var lesson = new LaserBoxLesson(new ConfiguredLocation(null, 3, 2, -50, 0, 0), lanes);
        return new LaserBoxIntroductionSession(fixture.plugin, Bukkit.getWorld("laserbox"), lesson);
    }

    @Test
    void phaseExitAndReleaseAffectOnlyTheOwningPair() throws Exception {
        withFixture(
                fixture -> {
                    var lesson = lesson(fixture);
                    var first =
                            session(fixture.copies.getFirst(), new TestTeam(1), new TestTeam(2));
                    var second =
                            session(fixture.copies.getLast(), new TestTeam(3), new TestTeam(4));
                    InstanceFixture.bind(first, GameStageEnum.PREPARATION);
                    InstanceFixture.bind(second, GameStageEnum.PREPARATION);
                    var run = lesson.begin(first, new LaserBoxEvents(first));
                    var next = lesson.begin(second, new LaserBoxEvents(second));
                    assertSame(next, lesson.begin(second, new LaserBoxEvents(second)));
                    assertNotEquals(run.lane(), next.lane());
                    assertTrue(lesson.ownedBy(first));
                    assertTrue(lesson.ownedBy(second));
                    InstanceFixture.stage(first.slot(), GameStageEnum.PROGRESS);
                    assertFalse(lesson.ownedBy(first));
                    assertTrue(first.events().active());
                    lesson.release(first);
                    run.close();
                    assertTrue(lesson.ownedBy(second));
                    assertTrue(lesson.busy());
                    next.close();
                    assertFalse(lesson.busy());
                });
    }

    @Test
    void eightPairsShareFourLanesWithOpponentsTogetherAndNoDuplicatePads() throws Exception {
        withFixture(
                8,
                fixture -> {
                    var lesson = lesson(fixture);
                    var sessions = new ArrayList<LaserBoxSession>();
                    var counts = new int[4];
                    var occupied = new HashSet<Location>();
                    for (int i = 0; i < 8; i++) {
                        var session =
                                session(
                                        fixture.copies.get(i),
                                        new TestTeam(2 * i + 1, 4),
                                        new TestTeam(2 * i + 2, 4));
                        set(session, "lesson", lesson);
                        sessions.add(session);
                        InstanceFixture.bind(session, GameStageEnum.PREPARATION);
                        assertTrue(session.interactiveIntroduction());
                        var run = lesson.begin(session, new LaserBoxEvents(session));
                        assertTrue(lesson.ownedBy(session));
                        assertEquals(i % 4, run.lane());
                        for (var id : session.participants()) {
                            var pad = run.respawn(id);
                            for (var other : sessions)
                                assertEquals(session == other, other.contains(id));
                            assertTrue(occupied.add(pad), "Two players spawned on the same pad");
                            assertTrue(lesson.contains(run.lane(), pad));
                            counts[run.lane()]++;
                            fixture.online.put(
                                    id,
                                    proxy(
                                            Player.class,
                                            (p, m, a) ->
                                                    switch (m.getName()) {
                                                        case "getUniqueId" -> id;
                                                        case "getLocation" -> pad.clone();
                                                        default ->
                                                                throw new AssertionError(
                                                                        m.getName());
                                                    }));
                        }
                        if (i == 3) assertArrayEquals(new int[] {8, 8, 8, 8}, counts);
                    }
                    assertEquals(64, occupied.size());
                    assertArrayEquals(new int[] {16, 16, 16, 16}, counts);
                    lesson.close();
                    assertFalse(lesson.busy());
                    for (var session : sessions) {
                        assertFalse(lesson.ownedBy(session));
                        assertFalse(lesson.availableTo(session));
                        assertNull(lesson.begin(session, new LaserBoxEvents(session)));
                    }
                });
    }

    @Test
    void fourTeamsKeepTheirLatestChoicesAcrossCopiesOnlyForThisEvent() throws Exception {
        withFixture(
                fixture -> {
                    var plugin = fixture.plugin;
                    var series = new FormalRoundFixture(plugin, GameTypeEnum.LaserBox);
                    List<ChampionshipTeam> teams =
                            List.of(
                                    new TestTeam(1),
                                    new TestTeam(2),
                                    new TestTeam(3),
                                    new TestTeam(4));
                    var rounds = FormalPairingScheduler.roundRobin(teams, 3);
                    assertEquals(3, rounds.size());
                    var choices = new HashMap<UUID, LaserGun>();
                    var visits = new ArrayList<Integer>();
                    for (int index = 0; index < rounds.size(); index++) {
                        var context = series.round(index + 1);
                        for (int copy = 0; copy < 2; copy++) {
                            var slot = fixture.copies.get(copy);
                            var pair = rounds.get(index).get(copy);
                            slot.prepareRunMode(GameRunMode.EVENT);
                            slot.applyExecutionContext(context);
                            var area = session(slot, pair.getTeamOne(), pair.getTeamTwo());
                            area.prepareArena();
                            assertEquals(
                                    index == 0,
                                    field(LaserBoxSession.class, "firstRoundGunSelectionWindow")
                                            .getBoolean(area));
                            var shared = choices(area);
                            for (var team : List.of(pair.getTeamOne(), pair.getTeamTwo())) {
                                if (team == teams.get(2)) visits.add(copy);
                                UUID id = team.getMembers().iterator().next();
                                assertEquals(
                                        choices.getOrDefault(id, LaserGun.RIFLE),
                                        shared.selected(id));
                                var choice = index == 0 ? LaserGun.SMG : LaserGun.SNIPER;
                                shared.select(id, choice);
                                choices.put(id, choice);
                            }
                            area.loadout().endRound();
                            assertNull(field(LaserBoxLoadout.class, "choices").get(area.loadout()));
                        }
                    }
                    assertEquals(List.of(1, 0, 1), visits);
                    UUID id = teams.get(2).getMembers().iterator().next();
                    var slot = fixture.copies.getFirst();
                    for (var mode :
                            List.of(GameRunMode.GAME, GameRunMode.TEST_EVENT, GameRunMode.DAILY)) {
                        slot.prepareRunMode(mode);
                        var localSession = session(slot, teams.get(0), teams.get(1));
                        localSession.prepareArena();
                        var local = choices(localSession);
                        assertEquals(LaserGun.RIFLE, local.selected(id));
                        local.select(id, LaserGun.MACHINE);
                        localSession.loadout().endRound();
                    }
                    var previous = series.round(3);
                    var reopened = series.reopen();
                    slot.prepareRunMode(GameRunMode.EVENT);
                    slot.applyExecutionContext(previous);
                    assertThrows(
                            IllegalStateException.class,
                            session(slot, teams.get(0), teams.get(1))::prepareArena);
                    slot.applyExecutionContext(reopened);
                    var fresh = session(slot, teams.get(0), teams.get(1));
                    fresh.prepareArena();
                    assertEquals(LaserGun.RIFLE, choices(fresh).selected(id));
                    assertEquals(previous.scoringRunId(), reopened.scoringRunId());
                    assertNotEquals(previous.ownerSessionId(), reopened.ownerSessionId());
                });
    }

    @Test
    void allPairingsStartInEventModeBehindOnePreloadGateEvenWithOfflineMembers() throws Exception {
        withFixture(
                fixture -> {
                    var instances =
                            fixture.manager
                                    .admission()
                                    .startPaired(
                                            GameTypeEnum.LaserBox,
                                            "laserbox",
                                            fixture.pairs,
                                            ink.ziip.championshipscore.core.game.start
                                                    .ArenaSelection.all(),
                                            true,
                                            GameRunMode.EVENT);
                    assertEquals(fixture.copies, instances);
                    Object gate =
                            field(instances.getFirst().preload().getClass(), "gate")
                                    .get(instances.getFirst().preload());
                    assertSame(
                            gate,
                            field(instances.getLast().preload().getClass(), "gate")
                                    .get(instances.getLast().preload()));
                    assertFalse(((CompletableFuture<?>) gate).isDone());
                    for (int i = 0; i < instances.size(); i++) {
                        var area = instances.get(i);
                        assertEquals(GameStageEnum.LOADING, area.getGameStageEnum());
                        assertTrue(area.isEventRun());
                        var session =
                                assertInstanceOf(
                                        LaserBoxSession.class,
                                        fixture.copies.get(i).activeSession());
                        var venue = assertInstanceOf(PairedCopyVenue.class, session.venue());
                        assertEquals(i, venue.copyIndex());
                        assertTrue(session.events().active());
                        assertEquals(
                                fixture.config
                                        .getSpectatorSpawnPoint()
                                        .clone()
                                        .add(fixture.config.getCopyGrid().delta(i)),
                                session.spectatorSpawn());
                        assertTrue(
                                ink.ziip.championshipscore.core.game.instance.InstanceFixture
                                        .introductionEnabled(area));
                        assertSame(
                                fixture.pairs.get(i).getTeamOne(), area.getRightChampionshipTeam());
                        assertSame(
                                fixture.pairs.get(i).getTeamTwo(), area.getLeftChampionshipTeam());
                        for (UUID id : area.getParticipantUniqueIds())
                            assertSame(area, fixture.manager.getBasePlayerArea(id));
                    }
                    Chunk chunk =
                            proxy(
                                    Chunk.class,
                                    (p, m, a) -> {
                                        if (m.getName().equals("addPluginChunkTicket")) return true;
                                        throw new AssertionError(m.getName());
                                    });
                    fixture.preloads
                            .subList(0, fixture.preloads.size() - 1)
                            .forEach(future -> future.complete(chunk));
                    assertFalse(((CompletableFuture<?>) gate).isDone());
                    fixture.preloads.getLast().complete(chunk);
                    assertFalse(((CompletableFuture<?>) gate).isDone());
                    // Main-thread callbacks are queued, including the final release of the shared
                    // gate.
                    assertFalse(fixture.queued.isEmpty());
                    fixture.queued.getLast().run();
                    assertTrue(((CompletableFuture<?>) gate).isDone());
                });
    }

    @Test
    void actualChunkFailureCannotReleaseTheSharedGate() throws Exception {
        withFixture(
                fixture -> {
                    var instances =
                            fixture.manager
                                    .admission()
                                    .startPaired(
                                            GameTypeEnum.LaserBox,
                                            "laserbox",
                                            fixture.pairs,
                                            ink.ziip.championshipscore.core.game.start
                                                    .ArenaSelection.all(),
                                            true,
                                            GameRunMode.EVENT);
                    var gate =
                            (CompletableFuture<?>)
                                    field(instances.getFirst().preload().getClass(), "gate")
                                            .get(instances.getFirst().preload());
                    fixture.preloads
                            .getFirst()
                            .completeExceptionally(new IllegalStateException("world closed"));
                    assertTrue(gate.isCompletedExceptionally());
                    assertFalse(fixture.preloads.getLast().isDone());
                    assertTrue(
                            instances.stream()
                                    .allMatch(
                                            instance ->
                                                    instance.getGameStageEnum()
                                                            == GameStageEnum.LOADING));
                });
    }

    @Test
    void insufficientCopiesAndDuplicateTeamsDoNotReserveAnyParticipants() throws Exception {
        withFixture(
                fixture -> {
                    assertNull(
                            fixture.manager
                                    .admission()
                                    .startPaired(
                                            GameTypeEnum.LaserBox,
                                            "laserbox",
                                            List.of(
                                                    fixture.pairs.getFirst(),
                                                    fixture.pairs.getFirst()),
                                            ink.ziip.championshipscore.core.game.start
                                                    .ArenaSelection.all(),
                                            true,
                                            GameRunMode.EVENT));
                    set(fixture.copies.getLast(), "gameStageEnum", GameStageEnum.PROGRESS);
                    assertNull(
                            fixture.manager
                                    .admission()
                                    .startPaired(
                                            GameTypeEnum.LaserBox,
                                            "laserbox",
                                            fixture.pairs,
                                            ink.ziip.championshipscore.core.game.start
                                                    .ArenaSelection.all(),
                                            true,
                                            GameRunMode.EVENT));
                    for (var pair : fixture.pairs)
                        for (var team : List.of(pair.getTeamOne(), pair.getTeamTwo()))
                            for (UUID id : team.getMembers())
                                assertNull(fixture.manager.getBasePlayerArea(id));
                    assertTrue(fixture.preloads.isEmpty());
                });
    }

    private record Fixture(
            TestPlugin plugin,
            GameManager manager,
            LaserBoxConfig config,
            List<ArenaSlot<LaserBoxConfig>> copies,
            List<TwoVTwoVector> pairs,
            List<CompletableFuture<Chunk>> preloads,
            List<Runnable> queued,
            Map<UUID, Player> online) {}

    private static void withFixture(CheckedConsumer action) throws Exception {
        withFixture(2, action);
    }

    private static void withFixture(int count, CheckedConsumer action) throws Exception {
        Map<UUID, Player> online = new HashMap<>();
        Field serverField = field(Bukkit.class, "server");
        Object previousServer = serverField.get(null);
        try {
            var plugin = allocate(TestPlugin.class);
            set(
                    plugin,
                    "pluginMeta",
                    proxy(
                            io.papermc.paper.plugin.configuration.PluginMeta.class,
                            (p, m, a) -> "championshipscore"));
            set(plugin, "logger", Logger.getAnonymousLogger());
            List<CompletableFuture<Chunk>> preloads = new ArrayList<>();
            List<Runnable> queued = new ArrayList<>();
            World world =
                    proxy(
                            World.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getName" -> "laserbox";
                                        case "getChunkAtAsync" -> {
                                            CompletableFuture<Chunk> future =
                                                    new CompletableFuture<>();
                                            preloads.add(future);
                                            yield future;
                                        }
                                        case "equals" -> p == a[0];
                                        case "hashCode" -> System.identityHashCode(p);
                                        default -> throw new AssertionError(m.getName());
                                    });
            BukkitTask task = proxy(BukkitTask.class, (p, m, a) -> null);
            BukkitScheduler scheduler =
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                if (m.getName().equals("runTask")) {
                                    queued.add((Runnable) a[1]);
                                    return task;
                                }
                                throw new AssertionError(m.getName());
                            });
            Server server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getWorld" -> world;
                                        case "getPlayer" -> online.get(a[0]);
                                        case "isPrimaryThread" -> false;
                                        case "getScheduler" -> scheduler;
                                        case "getPluginManager" ->
                                                proxy(
                                                        org.bukkit.plugin.PluginManager.class,
                                                        (x, y, z) -> null);
                                        default -> throw new AssertionError(m.getName());
                                    });
            serverField.set(null, server);
            set(plugin, "server", server);
            GameManager manager = allocate(GameManager.class);
            set(manager, "plugin", plugin);
            set(manager, "enabledGames", Set.of(GameTypeEnum.LaserBox));
            new ParticipantFixture(manager);
            set(manager, "eventRouter", new ScopedEventRouter(plugin, manager.presence()));
            set(plugin, "gameManager", manager);
            ParticipantFixture.registerEvent(plugin, GameTypeEnum.LaserBox);
            set(plugin, "visibilityManager", new PlayerVisibilityManager(plugin));
            TeamManager teams = allocate(TeamManager.class);
            set(teams, "cachedTeams", new ConcurrentHashMap<>());
            set(plugin, "teamManager", teams);
            PrepareSessionManager prepare = PrepareFixture.create();
            set(prepare, "plugin", plugin);
            set(prepare, "mapLocks", Map.of());
            set(plugin, "prepareSessionManager", prepare);
            LaserBoxConfig config = new LaserBoxConfig(plugin, "laserbox");
            set(config, "configuration", new YamlConfiguration());
            config.bindActiveRuntimeWorld("laserbox");
            config.setAreaName("laserbox");
            config.setCopyCount(count);
            config.setAreaPos1(new Vector(0, 0, 0));
            config.setAreaPos2(new Vector(31, 20, 31));
            config.setRightSpawnPoint(new Location(world, 1, 2, 1));
            config.setLeftSpawnPoint(new Location(world, 2, 2, 2));
            config.setSpectatorSpawnPoint(new Location(world, 3, 2, 3));
            config.setSupplyPoints(List.of(new ConfiguredLocation("laserbox", 4, 2, 4, 0f, 0f)));
            set(config, "preparePublished", true);
            set(config, "prepareDirty", false);
            List<ArenaSlot<LaserBoxConfig>> copies = new ArrayList<>();
            for (int index = 0; index < count; index++) {
                int copy = index;
                var area =
                        new ArenaSlot<>(
                                plugin,
                                GameTypeEnum.LaserBox,
                                config,
                                copy,
                                c -> LaserBoxSession.venue(c, copy),
                                LaserBoxSession::new);
                set(area, "mapLifecycle", null);
                copies.add(area);
            }
            LaserBoxManager maps = new LaserBoxManager(plugin);
            set(maps, "areas", new ConcurrentHashMap<>(Map.of("laserbox", copies.getFirst())));
            set(
                    maps,
                    "instancesByMap",
                    new ConcurrentHashMap<>(Map.of("laserbox", new ArrayList<>(copies))));
            set(manager, "areaManagers", Map.of(GameTypeEnum.LaserBox, maps));
            var pairs =
                    List.of(
                            new TwoVTwoVector(new TestTeam(1), new TestTeam(2)),
                            new TwoVTwoVector(new TestTeam(3), new TestTeam(4)));
            action.accept(
                    new Fixture(plugin, manager, config, copies, pairs, preloads, queued, online));
        } finally {
            serverField.set(null, previousServer);
        }
    }

    private interface CheckedConsumer {
        void accept(Fixture fixture) throws Exception;
    }

    private static final class TestTeam extends ChampionshipTeam {
        TestTeam(int id) {
            this(id, 1);
        }

        TestTeam(int id, int size) {
            super(
                    id,
                    "team-" + id,
                    "red",
                    "#FFFFFF",
                    java.util.stream.IntStream.rangeClosed(1, size)
                            .mapToObj(i -> new UUID(id, i))
                            .collect(java.util.stream.Collectors.toSet()),
                    null);
        }
    }

    private static LaserBoxSession session(
            ArenaSlot<LaserBoxConfig> slot, ChampionshipTeam right, ChampionshipTeam left)
            throws Exception {
        var teams = List.of(right, left);
        return new LaserBoxSession(
                InstanceFixture.request(
                        slot,
                        teams,
                        teams.stream().flatMap(team -> team.getMembers().stream()).toList()));
    }
}
