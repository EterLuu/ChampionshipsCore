package ink.ziip.championshipscore.games.lasershowdown.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.games.lasershowdown.LaserShowdownManager;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

class LaserShowdownArenaSelectionTest {
    @Test
    void equalSpawnValuesInDifferentPhysicalSlotsMustNotMergeTheAssignments() throws Exception {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var one = new Location(null, 5, 64, 5);
        var retired = UUID.randomUUID();
        var rival1 = UUID.randomUUID();
        var rival2 = UUID.randomUUID();
        var another = new Location(null, 6, 64, 5);
        var assignments =
                LaserArenaAssignments.assign(
                        List.of(List.of(one, another), List.of(one.clone(), another.clone())),
                        List.of(0, 1),
                        List.of(
                                new SpawnTeam(1, Set.of(first, second, retired)),
                                new SpawnTeam(2, Set.of(rival1, rival2))),
                        Set.of(first, second, rival1, rival2));
        assertFalse(assignments.together(first, second));
        assertNotEquals(assignments.seat(first).arena(), assignments.seat(second).arena());
        assertNull(assignments.seat(retired));
        assertFalse(assignments.together(retired, retired));
        assignments.remove(first);
        assertNull(assignments.seat(first));
        assertNotNull(assignments.seat(second));
    }

    @Test
    void emptySelectedArenaAndMissingRosterMemberFailBeforeTeleport() {
        var player = UUID.randomUUID();
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        LaserArenaAssignments.assign(
                                List.of(List.of()), List.of(0), List.of(), Set.of()));
        assertThrows(
                IllegalStateException.class,
                () ->
                        LaserArenaAssignments.assign(
                                List.of(List.of(new Location(null, 0, 1, 2))),
                                List.of(0),
                                List.of(),
                                Set.of(player)));
    }

    @Test
    void unassignedRespawnsUseOnlySelectedPhysicalArenasAndSpectatorsCannotRespawn()
            throws Exception {
        var sf = field(Bukkit.class, "server");
        Object previous = sf.get(null);
        try {
            var plugin = allocate(TestPlugin.class);
            set(plugin, "loaded", true);
            var game = allocate(GameManager.class);
            set(game, "plugin", plugin);
            set(plugin, "gameManager", game);
            new ParticipantFixture(game);
            set(game, "spectatorManager", new SpectatorManager(plugin, game));
            var area = InstanceFixture.isolated(LaserShowdownSession.class);
            InstanceFixture.plugin(area, plugin);
            InstanceFixture.stage(area.slot(), GameStageEnum.WAITING);
            UUID id = UUID.randomUUID();
            var spectator = new AtomicBoolean(false);
            List<Location> teleports = new ArrayList<>();
            Player player =
                    proxy(
                            Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> id;
                                        case "getGameMode" ->
                                                spectator.get()
                                                        ? GameMode.SPECTATOR
                                                        : GameMode.ADVENTURE;
                                        case "teleport" -> {
                                            teleports.add(((Location) a[0]).clone());
                                            yield true;
                                        }
                                        default -> throw new AssertionError(m.getName());
                                    });
            World world =
                    proxy(
                            World.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getName" -> "snow";
                                        case "equals" -> p == a[0];
                                        case "hashCode" -> System.identityHashCode(p);
                                        default -> throw new AssertionError(m.getName());
                                    });
            List<List<Location>> arenas = new ArrayList<>();
            for (int i = 0; i < 4; i++)
                arenas.add(
                        new ArrayList<>(
                                List.of(
                                        new Location(world, i * 100, 64, 1),
                                        new Location(world, i * 100 + 1, 64, 1))));
            set(area, "areaLocations", arenas);
            InstanceFixture.roster(area, new ArrayList<>(List.of(id)));
            set(area, "assignments", new LaserArenaAssignments());
            new ParticipantFixture(game).claim(area.slot(), id);
            Server server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getPlayer" -> player;
                                        default -> throw new AssertionError(m.getName());
                                    });
            sf.set(null, server);
            for (String selection : List.of("3", "2,4")) {
                set(area, "activeSubArenas", ArenaSelection.parse(selection).resolve(4));
                for (int i = 0; i < 100; i++) area.teleportPlayerToSpawnLocation(player);
                Set<Integer> expected = selection.equals("3") ? Set.of(2) : Set.of(1, 3);
                assertTrue(
                        teleports.stream().allMatch(l -> expected.contains(l.getBlockX() / 100)));
                teleports.clear();
            }
            ink.ziip.championshipscore.support.TestObjects.gameMode(area.slot(), GameRunMode.GAME);
            var slot = laserSlot(arenas);
            slot.prepareRunMode(GameRunMode.DAILY);
            set(area, "activeSubArenas", slot.getSelectedArenaIndices(4));
            List<Integer> dailyArena = slot.getSelectedArenaIndices(4);
            assertEquals(1, dailyArena.size());
            for (int i = 0; i < 100; i++) area.teleportPlayerToSpawnLocation(player);
            assertTrue(
                    teleports.stream().allMatch(l -> dailyArena.contains(l.getBlockX() / 100)),
                    "unassigned/reconnecting DAILY players stay in the same arena");
            teleports.clear();
            var rival = UUID.randomUUID();
            InstanceFixture.roster(area, List.of(id, rival));
            set(
                    area,
                    "teams",
                    List.of(new SpawnTeam(1, Set.of(id)), new SpawnTeam(2, Set.of(rival))));
            area.assignSpawnLocations();
            for (int i = 0; i < 50; i++) area.teleportPlayerToSpawnLocation(player);
            assertTrue(
                    teleports.stream().allMatch(l -> dailyArena.contains(l.getBlockX() / 100)),
                    "assigned DAILY respawns use only the match arena");
            teleports.clear();
            slot.prepareRunMode(GameRunMode.GAME);
            assertEquals(
                    List.of(0, 1, 2, 3),
                    slot.getSelectedArenaIndices(4),
                    "failed DAILY starts must restore normal arena selection");
            slot.prepareArenaSelection(ArenaSelection.parse("2,4"));
            slot.prepareRunMode(GameRunMode.EVENT);
            assertEquals(
                    List.of(1, 3),
                    slot.getSelectedArenaIndices(4),
                    "formal events retain their explicit arena choice");
            set(area, "assignments", new LaserArenaAssignments());
            spectator.set(true);
            area.teleportPlayerToSpawnLocation(player);
            InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
            area.respawnPlayer(player);
            assertTrue(teleports.isEmpty(), "direct calls must not teleport or equip a spectator");
            spectator.set(false);
            set(area.slot(), "disposed", true);
            area.respawnPlayer(player);
            assertTrue(teleports.isEmpty(), "disposed callbacks must not act on the former roster");
            assertEquals(
                    4,
                    arenas.size(),
                    "selection must not shuffle or shrink the configured physical list");
        } finally {
            sf.set(null, previous);
        }
    }

    @Test
    void dailySkipsEmptyArenasAndRejectsMapsWithNoSpawnPoints() throws Exception {
        var area = InstanceFixture.isolated(LaserShowdownSession.class);
        InstanceFixture.stage(area.slot(), GameStageEnum.WAITING);
        ink.ziip.championshipscore.support.TestObjects.gameMode(area.slot(), GameRunMode.GAME);
        var arenas =
                List.of(
                        List.<Location>of(),
                        List.of(new Location(null, 100, 64, 0)),
                        List.<Location>of());
        var daily = laserSlot(arenas);
        set(area, "areaLocations", arenas);
        for (int attempt = 0; attempt < 20; attempt++) {
            daily.prepareRunMode(GameRunMode.DAILY);
            assertEquals(List.of(1), daily.getSelectedArenaIndices(3));
            set(area, "activeSubArenas", daily.getSelectedArenaIndices(3));
            assertEquals(100, area.spectatorSpawn().getBlockX());
            daily.prepareRunMode(GameRunMode.GAME);
        }
        var slot = laserSlot(List.of(List.of()));
        assertThrows(IllegalStateException.class, () -> slot.prepareRunMode(GameRunMode.DAILY));
        assertEquals(GameRunMode.GAME, slot.getRunMode());
    }

    @Test
    void everyInitialSpawnUsesTheSingleDailyArenaEvenWhenSpawnPointsAreReused() throws Exception {
        var area = InstanceFixture.isolated(LaserShowdownSession.class);
        InstanceFixture.stage(area.slot(), GameStageEnum.WAITING);
        ink.ziip.championshipscore.support.TestObjects.gameMode(area.slot(), GameRunMode.DAILY);
        List<List<Location>> arenas = new ArrayList<>();
        for (int arena = 0; arena < 4; arena++)
            arenas.add(
                    new ArrayList<>(
                            List.of(
                                    new Location(null, arena * 100, 64, 1),
                                    new Location(null, arena * 100 + 1, 64, 1))));
        set(area, "areaLocations", arenas);
        var original = arenas.stream().map(List::copyOf).toList();
        List<ChampionshipTeam> teams = new ArrayList<>();
        var roster = new ArrayList<UUID>();
        for (int team = 0; team < 16; team++) {
            UUID player = UUID.randomUUID();
            roster.add(player);
            teams.add(new SpawnTeam(team, Set.of(player)));
        }
        set(area, "teams", teams);
        InstanceFixture.roster(area, roster);
        var slot = laserSlot(arenas);
        slot.prepareRunMode(GameRunMode.DAILY);
        set(area, "activeSubArenas", slot.getSelectedArenaIndices(4));
        int arena = slot.getSelectedArenaIndices(4).getFirst();
        area.assignSpawnLocations();
        var assignments = (LaserArenaAssignments) field(area.getClass(), "assignments").get(area);
        var expected = new HashSet<>(arenas.get(arena));
        for (int i = 0; i < roster.size(); i++) {
            var seat = assignments.seat(roster.get(i));
            assertEquals(arena, seat.arena());
            assertTrue(expected.contains(seat.initial()));
            assertEquals(expected, new HashSet<>(seat.respawns()));
            if (i % 2 == 1)
                assertNotEquals(assignments.seat(roster.get(i - 1)).initial(), seat.initial());
        }
        assertEquals(original, arenas);
        for (int i = 0; i < 20; i++) assertEquals(arena, area.spectatorSpawn().getBlockX() / 100);
        // A later formal event must preserve its own explicit subset, including after an abort.
        slot.prepareArenaSelection(ArenaSelection.parse("2,4"));
        slot.prepareRunMode(GameRunMode.EVENT);
        assertEquals(List.of(1, 3), slot.getSelectedArenaIndices(4));
    }

    @Test
    void dailyUsesFifteenMinutesAndAnIndividualFortyKillThreshold() throws Exception {
        var area = InstanceFixture.isolated(LaserShowdownSession.class);
        var config = allocate(LaserShowdownConfig.class);
        config.setTimer(90);
        InstanceFixture.configure(area, config);
        ink.ziip.championshipscore.support.TestObjects.gameMode(area.slot(), GameRunMode.DAILY);
        assertEquals(900, area.matchDurationSeconds());
        assertFalse(area.reachedKillTarget(39, 100));
        assertTrue(area.reachedKillTarget(40, 40));
        assertTrue(area.reachedKillTarget(41, 0));
        ink.ziip.championshipscore.support.TestObjects.gameMode(area.slot(), GameRunMode.EVENT);
        assertEquals(90, area.matchDurationSeconds());
        assertFalse(area.reachedKillTarget(40, 99));
        assertTrue(area.reachedKillTarget(10, 100));
    }

    private static final class SpawnTeam extends ChampionshipTeam {
        SpawnTeam(int id, Set<UUID> members) {
            super(id, "team" + id, "RED", "#ff5555", members, null);
        }
    }

    private static ArenaSlot<LaserShowdownConfig> laserSlot(List<List<Location>> arenas)
            throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "server", proxy(Server.class, (p, method, args) -> null));
        return new LaserShowdownManager(plugin)
                .createSlot(
                        new LaserShowdownConfig(plugin, "fixture") {
                            @Override
                            public List<List<Location>> arenaSpawns() {
                                return arenas;
                            }
                        });
    }

    @Test
    void unevenRosterUsesDistinctSpawnsAndContestedArenas() {
        List<ChampionshipTeam> teams = new ArrayList<>();
        List<UUID> roster = new ArrayList<>();
        for (int size : List.of(4, 3, 2, 1, 4)) {
            var members = new HashSet<UUID>();
            for (int i = 0; i < size; i++) members.add(UUID.randomUUID());
            roster.addAll(members);
            teams.add(new SpawnTeam(teams.size() + 1, members));
        }
        var points =
                java.util.stream.IntStream.range(0, 7)
                        .mapToObj(i -> new Location(null, i, 64, 0))
                        .toList();
        var result =
                LaserArenaAssignments.assign(List.of(points, points), List.of(1, 0), teams, roster);
        for (int arena : List.of(0, 1)) {
            var players = roster.stream().filter(id -> result.seat(id).arena() == arena).toList();
            assertEquals(7, players.size());
            assertEquals(
                    7, players.stream().map(id -> result.seat(id).initial()).distinct().count());
            assertTrue(
                    teams.stream()
                                    .filter(t -> !Collections.disjoint(t.getMembers(), players))
                                    .count()
                            >= 2);
        }
        assertThrows(
                IllegalArgumentException.class,
                () -> LaserArenaAssignments.assign(List.of(points), List.of(0), teams, roster));
    }

    @Test
    void skewedShuffleAlwaysLeavesOpponentsAndDistinctPhysicalSeats() {
        var a = Set.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var b = Set.of(UUID.randomUUID());
        var c = Set.of(UUID.randomUUID());
        var teams =
                List.<ChampionshipTeam>of(
                        new SpawnTeam(1, a), new SpawnTeam(2, b), new SpawnTeam(3, c));
        var all = new ArrayList<>(a);
        all.addAll(b);
        all.addAll(c);
        var seats =
                List.of(
                        new Location(null, 1, 0, 0),
                        new Location(null, 1, 0, 0, 90, 0),
                        new Location(null, 2, 0, 0),
                        new Location(null, 3, 0, 0));
        for (int i = 0; i < 100; i++) {
            var assignment =
                    LaserArenaAssignments.assign(List.of(seats, seats), List.of(0, 1), teams, all);
            assertFalse(assignment.together(b.iterator().next(), c.iterator().next()));
            for (var id : all) assertEquals(3, assignment.seat(id).respawns().size());
        }
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        LaserArenaAssignments.assign(
                                List.of(seats), List.of(0), List.of(teams.getFirst()), a, true));
    }
}
