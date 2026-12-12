package ink.ziip.championshipscore.api.game.lasershowdown.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.api.game.start.ArenaSelection;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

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
        var assignments =
                LaserArenaAssignments.assign(
                        List.of(List.of(one), List.of(one.clone())),
                        List.of(0, 1),
                        List.of(new SpawnTeam(1, Set.of(first, second, retired))),
                        Set.of(first, second));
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
            var plugin = allocate(ChampionshipsCore.class);
            set(plugin, "loaded", true);
            var game = allocate(GameManager.class);
            set(game, "plugin", plugin);
            set(plugin, "gameManager", game);
            new ParticipantFixture(game);
            set(game, "spectatorManager", new SpectatorManager(plugin, game));
            var area = allocate(LaserShowdownTeamArea.class);
            set(area, "plugin", plugin);
            set(area, "gameStageEnum", GameStageEnum.WAITING);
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
            set(area, "gamePlayers", new ArrayList<>(List.of(id)));
            set(area, "assignments", new LaserArenaAssignments());
            new ParticipantFixture(game).claim(area, id);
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
                area.prepareArenaSelection(ArenaSelection.parse(selection));
                for (int i = 0; i < 100; i++) area.teleportPlayerToSpawnLocation(player);
                Set<Integer> expected = selection.equals("3") ? Set.of(2) : Set.of(1, 3);
                assertTrue(
                        teleports.stream().allMatch(l -> expected.contains(l.getBlockX() / 100)));
                teleports.clear();
            }
            ink.ziip.championshipscore.support.TestObjects.gameMode(area, GameRunMode.GAME);
            area.prepareRunMode(GameRunMode.DAILY);
            List<Integer> dailyArena = area.getSelectedArenaIndices(4);
            assertEquals(1, dailyArena.size());
            for (int i = 0; i < 100; i++) area.teleportPlayerToSpawnLocation(player);
            assertTrue(
                    teleports.stream().allMatch(l -> dailyArena.contains(l.getBlockX() / 100)),
                    "unassigned/reconnecting DAILY players stay in the same arena");
            teleports.clear();
            set(area, "gameTeams", List.of(new SpawnTeam(1, Set.of(id))));
            area.assignSpawnLocations();
            for (int i = 0; i < 50; i++) area.teleportPlayerToSpawnLocation(player);
            assertTrue(
                    teleports.stream().allMatch(l -> dailyArena.contains(l.getBlockX() / 100)),
                    "assigned DAILY respawns use only the match arena");
            teleports.clear();
            area.prepareRunMode(GameRunMode.GAME);
            assertEquals(
                    List.of(0, 1, 2, 3),
                    area.getSelectedArenaIndices(4),
                    "failed DAILY starts must restore normal arena selection");
            area.prepareArenaSelection(ArenaSelection.parse("2,4"));
            area.prepareRunMode(GameRunMode.EVENT);
            assertEquals(
                    List.of(1, 3),
                    area.getSelectedArenaIndices(4),
                    "formal events retain their explicit arena choice");
            set(area, "assignments", new LaserArenaAssignments());
            spectator.set(true);
            area.teleportPlayerToSpawnLocation(player);
            set(area, "gameStageEnum", GameStageEnum.PROGRESS);
            area.respawnPlayer(player);
            assertTrue(teleports.isEmpty(), "direct calls must not teleport or equip a spectator");
            spectator.set(false);
            set(area, "disposed", true);
            area.respawnPlayer(player);
            assertTrue(teleports.isEmpty(), "disposed callbacks must not act on the former roster");
            assertEquals(
                    4,
                    area.getArenaCount(),
                    "selection must not shuffle or shrink the configured physical list");
        } finally {
            sf.set(null, previous);
        }
    }

    @Test
    void dailySkipsEmptyArenasAndRejectsMapsWithNoSpawnPoints() throws Exception {
        var area = allocate(LaserShowdownTeamArea.class);
        set(area, "gameStageEnum", GameStageEnum.WAITING);
        ink.ziip.championshipscore.support.TestObjects.gameMode(area, GameRunMode.GAME);
        set(
                area,
                "areaLocations",
                List.of(List.of(), List.of(new Location(null, 100, 64, 0)), List.of()));
        for (int attempt = 0; attempt < 20; attempt++) {
            area.prepareRunMode(GameRunMode.DAILY);
            assertEquals(List.of(1), area.getSelectedArenaIndices(3));
            assertEquals(100, area.getSpectatorSpawnLocation().getBlockX());
            area.prepareRunMode(GameRunMode.GAME);
        }
        set(area, "areaLocations", List.of(List.of()));
        assertThrows(IllegalStateException.class, () -> area.prepareRunMode(GameRunMode.DAILY));
        assertEquals(GameRunMode.GAME, area.getRunMode());
    }

    @Test
    void everyInitialSpawnUsesTheSingleDailyArenaEvenWhenSpawnPointsAreReused() throws Exception {
        var area = allocate(LaserShowdownTeamArea.class);
        set(area, "gameStageEnum", GameStageEnum.WAITING);
        ink.ziip.championshipscore.support.TestObjects.gameMode(area, GameRunMode.GAME);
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
        set(area, "gameTeams", teams);
        set(area, "gamePlayers", roster);
        area.prepareRunMode(GameRunMode.DAILY);
        int arena = area.getSelectedArenaIndices(4).getFirst();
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
        for (int i = 0; i < 20; i++)
            assertEquals(arena, area.getSpectatorSpawnLocation().getBlockX() / 100);
        // A later formal event must preserve its own explicit subset, including after an abort.
        area.prepareArenaSelection(ArenaSelection.parse("2,4"));
        area.prepareRunMode(GameRunMode.EVENT);
        assertEquals(List.of(1, 3), area.getSelectedArenaIndices(4));
    }

    @Test
    void dailyUsesFifteenMinutesAndAnIndividualFortyKillThreshold() throws Exception {
        var area = allocate(LaserShowdownTeamArea.class);
        var config = allocate(LaserShowdownConfig.class);
        config.setTimer(90);
        set(area, "gameConfig", config);
        ink.ziip.championshipscore.support.TestObjects.gameMode(area, GameRunMode.DAILY);
        assertEquals(900, area.matchDurationSeconds());
        assertFalse(area.reachedKillTarget(39, 100));
        assertTrue(area.reachedKillTarget(40, 40));
        assertTrue(area.reachedKillTarget(41, 0));
        ink.ziip.championshipscore.support.TestObjects.gameMode(area, GameRunMode.EVENT);
        assertEquals(90, area.matchDurationSeconds());
        assertFalse(area.reachedKillTarget(40, 99));
        assertTrue(area.reachedKillTarget(10, 100));
    }

    private static final class SpawnTeam extends ChampionshipTeam {
        SpawnTeam(int id, Set<UUID> members) {
            super(id, "team" + id, "RED", "#ff5555", members, null);
        }
    }
}
