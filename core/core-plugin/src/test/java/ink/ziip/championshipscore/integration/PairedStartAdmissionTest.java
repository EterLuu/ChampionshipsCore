package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.games.parkourtag.ParkourTagManager;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagSession;
import ink.ziip.championshipscore.games.prepare.PrepareFixture;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.scheduler.*;
import org.junit.jupiter.api.Test;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

class PairedStartAdmissionTest {
    @Test
    void sixTeamsFillThreeCopiesAndRetainUnrelatedRunningMatch() throws Exception {
        withFixture(
                f -> {
                    set(f.slots.getFirst(), "gameStageEnum", GameStageEnum.PROGRESS);
                    var unrelated = new TestTeam(99);
                    f.registry.claim(
                            f.slots.getFirst(), List.of(unrelated), unrelated.getMembers());
                    var result = start(f, f.pairs, ArenaSelection.all());
                    assertEquals(f.slots.subList(1, 4), result);
                    assertSame(f.slots.getFirst(), f.manager.getTeamCurrentArea(unrelated));
                    for (int i = 0; i < 3; i++) {
                        var pair = f.pairs.get(i);
                        var slot = f.slots.get(i + 1);
                        assertNotNull(slot.getExecutionContext().ownerSessionId());
                        assertEquals(
                                f.slots.get(1).getExecutionContext().ownerSessionId(),
                                slot.getExecutionContext().ownerSessionId());
                        assertSame(slot, f.manager.getTeamCurrentArea(pair.getTeamOne()));
                        assertSame(slot, f.manager.getTeamCurrentArea(pair.getTeamTwo()));
                    }
                });
    }

    @Test
    void replacedAdmissionIsNeverClaimedOrAbortedByAnOldBatch() throws Exception {
        withFixture(
                f -> {
                    var replacement = f.slots.get(1);
                    replacement.duringStart = () -> replacement.prepareRunMode(GameRunMode.GAME);
                    assertNull(start(f, f.pairs, ArenaSelection.all()));
                    assertEquals(1, f.slots.getFirst().aborts);
                    assertEquals(0, replacement.aborts);
                    assertEquals(GameRunMode.GAME, replacement.getRunMode());
                    assertReleased(f);
                });
    }

    @Test
    void scoringRunChangeBetweenCopiesRollsBackTheBatch() throws Exception {
        withFixture(
                f -> {
                    f.slots.get(1).duringStart =
                            () -> {
                                try {
                                    ParticipantFixture.registerEvent(
                                            f.plugin, GameTypeEnum.ParkourTag);
                                } catch (ReflectiveOperationException failure) {
                                    throw new AssertionError(failure);
                                }
                            };
                    var failure =
                            assertThrows(
                                    IllegalStateException.class,
                                    () -> start(f, f.pairs, ArenaSelection.all()));
                    assertEquals("Formal schedule changed during admission", failure.getMessage());
                    assertEquals(1, f.slots.getFirst().aborts);
                    assertEquals(1, f.slots.get(1).aborts);
                    assertEquals(0, f.slots.get(2).attempts);
                    assertReleased(f);
                });
    }

    @Test
    void refusalAndExceptionReleaseEveryAttemptedSlotButKeepUnrelatedOwnership() throws Exception {
        for (boolean throwing : List.of(false, true))
            withFixture(
                    f -> {
                        var unrelated = new TestTeam(99);
                        var busy = f.slots.getLast();
                        set(busy, "gameStageEnum", GameStageEnum.PROGRESS);
                        f.registry.claim(busy, List.of(unrelated), unrelated.getMembers());
                        f.slots.get(1).reject = true;
                        f.slots.get(1).throwing = throwing;
                        if (throwing)
                            assertThrows(
                                    IllegalStateException.class,
                                    () -> start(f, f.pairs, ArenaSelection.all()));
                        else assertNull(start(f, f.pairs, ArenaSelection.all()));
                        assertEquals(1, f.slots.get(0).aborts);
                        assertEquals(1, f.slots.get(1).aborts);
                        assertEquals(0, f.slots.get(2).attempts);
                        assertEquals(0, busy.aborts);
                        assertSame(busy, f.manager.getTeamCurrentArea(unrelated));
                        assertSame(
                                busy,
                                f.manager.getBasePlayerArea(
                                        unrelated.getMembers().iterator().next()));
                        assertReleased(f);
                        for (var slot : f.slots)
                            assertNull(
                                    field(slot.preload().getClass(), "gate").get(slot.preload()));
                    });
    }

    @Test
    void explicitBusyCopyAndOverlappingRostersAreRejectedBeforeMutation() throws Exception {
        withFixture(
                f -> {
                    set(f.slots.get(1), "gameStageEnum", GameStageEnum.PROGRESS);
                    assertNull(start(f, f.pairs.subList(0, 2), ArenaSelection.parse("1,2")));
                    var samePlayer = new TestTeam(91, f.pairs.getFirst().getTeamOne().getMembers());
                    assertNull(
                            start(
                                    f,
                                    List.of(
                                            f.pairs.getFirst(),
                                            new TwoVTwoVector(samePlayer, new TestTeam(92))),
                                    ArenaSelection.all()));
                    assertNull(
                            start(
                                    f,
                                    List.of(f.pairs.getFirst(), f.pairs.getFirst()),
                                    ArenaSelection.all()));
                    assertTrue(f.slots.stream().allMatch(s -> s.attempts == 0));
                    assertReleased(f);
                });
    }

    @Test
    void editingAnotherMapBlocksTheWholeBatchBeforeMutation() throws Exception {
        withFixture(
                f -> {
                    var editor = f.plugin.getPrepareSessionManager();
                    UUID player = f.pairs.getLast().getTeamOne().getMembers().iterator().next();
                    f.manager.presence().enterEditor(player, allocate(PrepareSession.class));
                    assertNull(start(f, f.pairs, ArenaSelection.all()));
                    assertTrue(f.slots.stream().noneMatch(slot -> slot.attempts > 0));
                    assertReleased(f);
                });
    }

    @Test
    void editingBetweenPreflightAndClaimRollsBackOnlyTheCurrentBatch() throws Exception {
        withFixture(
                f -> {
                    var editor = f.plugin.getPrepareSessionManager();
                    UUID player = f.pairs.get(1).getTeamOne().getMembers().iterator().next();

                    var session = allocate(PrepareSession.class);
                    f.slots.get(1).duringStart =
                            () -> f.manager.presence().enterEditor(player, session);
                    assertThrows(
                            IllegalStateException.class,
                            () -> start(f, f.pairs, ArenaSelection.all()));
                    assertReleased(f);
                    assertTrue(editor.isEditing(player));
                });
    }

    private static Object start(Fixture f, List<TwoVTwoVector> pairs, ArenaSelection selection) {
        return f.manager
                .admission()
                .startPaired(
                        GameTypeEnum.ParkourTag, "map", pairs, selection, true, GameRunMode.EVENT);
    }

    private record Fixture(
            ChampionshipsCore plugin,
            GameManager manager,
            ParticipantFixture registry,
            List<Slot> slots,
            List<TwoVTwoVector> pairs) {}

    private interface Action {
        void run(Fixture f) throws Exception;
    }

    private static void withFixture(Action action) throws Exception {
        Field serverField = field(Bukkit.class, "server");
        Object previous = serverField.get(null);
        try {
            var plugin = allocate(ChampionshipsCore.class);
            set(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
            BukkitTask task = proxy(BukkitTask.class, (p, m, a) -> null);
            BukkitScheduler scheduler = proxy(BukkitScheduler.class, (p, m, a) -> task);
            Server server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getScheduler" -> scheduler;
                                        case "getPlayer" -> null;
                                        case "isPrimaryThread" -> false;
                                        default -> throw new AssertionError(m.getName());
                                    });
            serverField.set(null, server);
            set(plugin, "server", server);
            var manager = allocate(GameManager.class);
            set(manager, "plugin", plugin);
            set(manager, "enabledGames", Set.of(GameTypeEnum.ParkourTag));
            var registry = new ParticipantFixture(manager);
            set(plugin, "gameManager", manager);
            ParticipantFixture.registerEvent(plugin, GameTypeEnum.ParkourTag);
            set(plugin, "visibilityManager", new PlayerVisibilityManager(plugin));
            var teams = allocate(TeamManager.class);
            set(teams, "cachedTeams", new ConcurrentHashMap<>());
            set(plugin, "teamManager", teams);
            var prepare = PrepareFixture.create();
            set(prepare, "plugin", plugin);
            set(prepare, "mapLocks", Map.of());
            set(plugin, "prepareSessionManager", prepare);
            var config = new ParkourTagConfig(plugin, "map");
            set(config, "preparePublished", true);
            set(config, "prepareDirty", false);
            List<Slot> slots = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                var slot = allocate(Slot.class);
                set(slot, "plugin", plugin);
                set(slot, "scheduler", scheduler);
                set(slot, "gameConfig", config);
                set(slot, "gameTypeEnum", GameTypeEnum.ParkourTag);
                set(slot, "gameStageEnum", GameStageEnum.WAITING);
                set(slot, "copyIndex", i);
                slots.add(slot);
            }
            var maps = new ParkourTagManager(plugin);
            set(maps, "areas", new ConcurrentHashMap<>(Map.of("map", slots.getFirst())));
            set(maps, "instancesByMap", new ConcurrentHashMap<>(Map.of("map", slots)));
            set(manager, "areaManagers", Map.of(GameTypeEnum.ParkourTag, maps));
            List<TwoVTwoVector> pairs =
                    List.of(
                            new TwoVTwoVector(new TestTeam(1), new TestTeam(2)),
                            new TwoVTwoVector(new TestTeam(3), new TestTeam(4)),
                            new TwoVTwoVector(new TestTeam(5), new TestTeam(6)));
            action.run(new Fixture(plugin, manager, registry, slots, pairs));
        } finally {
            serverField.set(null, previous);
        }
    }

    private static final class Slot extends ArenaSlot<ParkourTagConfig> {
        private Runnable duringStart;
        private boolean reject, throwing;
        private int attempts, aborts;
        private ChampionshipTeam rightChampionshipTeam, leftChampionshipTeam;

        @Override
        public List<ChampionshipTeam> getGameTeams() {
            return rightChampionshipTeam == null
                    ? List.of()
                    : List.of(rightChampionshipTeam, leftChampionshipTeam);
        }

        @Override
        public java.util.Collection<UUID> getParticipantUniqueIds() {
            return getGameTeams().stream().flatMap(team -> team.getMembers().stream()).toList();
        }

        private Slot() {
            super(null, GameTypeEnum.ParkourTag, null, ParkourTagSession::new);
        }

        @Override
        public boolean tryStartGame(ChampionshipTeam right, ChampionshipTeam left) {
            attempts++;
            if (duringStart != null) duringStart.run();
            transitionTo(GameStageEnum.LOADING);
            if (throwing) throw new IllegalStateException("test refusal");
            if (reject) return false;
            rightChampionshipTeam = right;
            leftChampionshipTeam = left;
            startGamePreparationAfterPreload();
            return true;
        }

        @Override
        protected java.util.Collection<org.bukkit.Location> getStartPreloadLocations() {
            return List.of();
        }

        @Override
        protected org.bukkit.Location resolveIntroductionSpawnPoint() {
            return null;
        }

        @Override
        public CompletableFuture<Boolean> abortAndReset() {
            aborts++;
            transitionTo(GameStageEnum.WAITING);
            rightChampionshipTeam = null;
            leftChampionshipTeam = null;
            return CompletableFuture.completedFuture(true);
        }
    }

    private static final class TestTeam extends ChampionshipTeam {
        TestTeam(int id) {
            this(id, Set.of(new UUID(id, 1)));
        }

        TestTeam(int id, Set<UUID> roster) {
            super(id, "team-" + id, "red", "#ffffff", roster, null);
        }
    }

    private static void assertReleased(Fixture f) {
        for (var pair : f.pairs)
            for (var team : List.of(pair.getTeamOne(), pair.getTeamTwo())) {
                assertNull(f.manager.getTeamCurrentArea(team));
                for (var id : team.getMembers()) assertNull(f.manager.getBasePlayerArea(id));
            }
    }
}
