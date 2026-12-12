package ink.ziip.championshipscore.api.game.laserbox.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.api.game.laser.model.LaserGun;
import ink.ziip.championshipscore.api.game.laserbox.LaserBoxManager;
import ink.ziip.championshipscore.api.game.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.start.GameExecutionContext;
import ink.ziip.championshipscore.api.schedule.FormalPairingScheduler;
import ink.ziip.championshipscore.api.schedule.ScheduleManager;
import ink.ziip.championshipscore.api.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.api.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.configuration.ConfigurationStateExtension;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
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
    @Test
    void fourTeamsKeepTheirLatestChoicesAcrossCopiesOnlyForThisEvent() throws Exception {
        withFixture(
                fixture -> {
                    var plugin = fixture.plugin;
                    var manager = fixture.manager.manager(GameModule.LASER_BOX);
                    var owner = UUID.randomUUID();
                    var scoring = UUID.randomUUID();
                    var active =
                            new java.util.concurrent.atomic.AtomicReference<GameExecutionContext>();
                    set(
                            plugin,
                            "scheduleManager",
                            new ScheduleManager(plugin) {
                                @Override
                                public GameExecutionContext formalRound(GameTypeEnum game) {
                                    assertEquals(GameTypeEnum.LaserBox, game);
                                    return active.get();
                                }
                            });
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
                        var context = GameExecutionContext.formalRun(owner, scoring, index + 1);
                        active.set(context);
                        for (int copy = 0; copy < 2; copy++) {
                            var area = fixture.copies.get(copy);
                            var pair = rounds.get(index).get(copy);
                            area.prepareRunMode(GameRunMode.EVENT);
                            area.applyExecutionContext(context);
                            area.prepareArena();
                            assertEquals(
                                    index == 0,
                                    field(LaserBoxArea.class, "firstRoundGunSelectionWindow")
                                            .getBoolean(area));
                            var shared =
                                    (LaserBoxChoices)
                                            field(LaserBoxLoadout.class, "choices")
                                                    .get(area.loadout());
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
                    for (var mode :
                            List.of(GameRunMode.GAME, GameRunMode.TEST_EVENT, GameRunMode.DAILY)) {
                        var context = GameExecutionContext.forRunMode(mode);
                        assertEquals(LaserGun.RIFLE, manager.choicesFor(context).selected(id));
                        manager.choicesFor(context).select(id, LaserGun.MACHINE);
                        assertEquals(LaserGun.RIFLE, manager.choicesFor(context).selected(id));
                    }
                    var previous = active.get();
                    manager.releaseChoices(owner);
                    assertNull(field(LaserBoxManager.class, "event").get(manager));
                    active.set(GameExecutionContext.formalRun(UUID.randomUUID(), scoring, 1));
                    var current = manager.choicesFor(active.get());
                    assertEquals(LaserGun.RIFLE, current.selected(id));
                    current.select(id, LaserGun.SHOTGUN);
                    manager.releaseChoices(owner);
                    assertThrows(IllegalStateException.class, () -> manager.choicesFor(previous));
                    assertEquals(LaserGun.SHOTGUN, manager.choicesFor(active.get()).selected(id));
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
                                            ink.ziip.championshipscore.api.game.start.ArenaSelection
                                                    .all(),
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
                        assertTrue(
                                ink.ziip.championshipscore.api.game.instance.InstanceFixture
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
                                            ink.ziip.championshipscore.api.game.start.ArenaSelection
                                                    .all(),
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
                                            ink.ziip.championshipscore.api.game.start.ArenaSelection
                                                    .all(),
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
                                            ink.ziip.championshipscore.api.game.start.ArenaSelection
                                                    .all(),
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
            ChampionshipsCore plugin,
            GameManager manager,
            LaserBoxConfig config,
            List<LaserBoxArea> copies,
            List<TwoVTwoVector> pairs,
            List<CompletableFuture<Chunk>> preloads,
            List<Runnable> queued) {}

    private static void withFixture(CheckedConsumer action) throws Exception {
        Field serverField = field(Bukkit.class, "server");
        Object previousServer = serverField.get(null);
        try {
            var plugin = allocate(ChampionshipsCore.class);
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
                                        case "getPlayer" -> null;
                                        case "isPrimaryThread" -> false;
                                        case "getScheduler" -> scheduler;
                                        default -> throw new AssertionError(m.getName());
                                    });
            serverField.set(null, server);
            set(plugin, "server", server);
            GameManager manager = allocate(GameManager.class);
            set(manager, "plugin", plugin);
            set(manager, "enabledGames", Set.of(GameTypeEnum.LaserBox));
            new ParticipantFixture(manager);
            set(plugin, "gameManager", manager);
            ParticipantFixture.registerEvent(plugin, GameTypeEnum.LaserBox);
            set(plugin, "visibilityManager", new PlayerVisibilityManager(plugin));
            TeamManager teams = allocate(TeamManager.class);
            set(teams, "cachedTeams", new ConcurrentHashMap<>());
            set(plugin, "teamManager", teams);
            PrepareSessionManager prepare = allocate(PrepareSessionManager.class);
            set(prepare, "plugin", plugin);
            set(prepare, "mapLocks", Map.of());
            set(plugin, "prepareSessionManager", prepare);
            LaserBoxConfig config = new LaserBoxConfig(plugin, "laserbox");
            set(config, "configuration", new YamlConfiguration());
            config.bindConfiguredWorld("laserbox");
            config.setAreaName("laserbox");
            config.setCopyCount(2);
            config.setAreaPos1(new Vector(0, 0, 0));
            config.setAreaPos2(new Vector(31, 20, 31));
            config.setRightSpawnPoint(new Location(world, 1, 2, 1));
            config.setLeftSpawnPoint(new Location(world, 2, 2, 2));
            config.setSpectatorSpawnPoint(new Location(world, 3, 2, 3));
            config.setSupplyPoints(List.of("laserbox:4:2:4:0:0"));
            set(config, "preparePublished", true);
            set(config, "prepareDirty", false);
            List<LaserBoxArea> copies = new ArrayList<>();
            for (int index = 0; index < 2; index++) {
                var area = allocate(LaserBoxArea.class);
                set(area, "plugin", plugin);
                set(area, "loadout", new LaserBoxLoadout(area, plugin, null));
                set(area, "scheduler", scheduler);
                set(area, "gameConfig", config);
                set(area, "gameTypeEnum", GameTypeEnum.LaserBox);
                set(area, "gameStageEnum", GameStageEnum.WAITING);
                set(area, "copyIndex", index);
                copies.add(area);
            }
            LaserBoxManager maps = new LaserBoxManager(plugin);
            set(maps, "areas", new ConcurrentHashMap<>(Map.of("laserbox", copies.getFirst())));
            set(
                    maps,
                    "instancesByMap",
                    new ConcurrentHashMap<>(Map.of("laserbox", new ArrayList<>(copies))));
            set(manager, "areaManagers", Map.of(GameTypeEnum.LaserBox, maps));
            GameMessages.GAME_LASER_BOX = "LaserBox";
            var pairs =
                    List.of(
                            new TwoVTwoVector(new TestTeam(1), new TestTeam(2)),
                            new TwoVTwoVector(new TestTeam(3), new TestTeam(4)));
            action.accept(new Fixture(plugin, manager, config, copies, pairs, preloads, queued));
        } finally {
            serverField.set(null, previousServer);
        }
    }

    private interface CheckedConsumer {
        void accept(Fixture fixture) throws Exception;
    }

    private static final class TestTeam extends ChampionshipTeam {
        TestTeam(int id) {
            super(id, "team-" + id, "red", "#FFFFFF", Set.of(new UUID(id, 1)), null);
        }
    }
}
