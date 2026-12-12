package ink.ziip.championshipscore.api.game.acerace.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.api.game.acerace.mechanics.AceRaceLaunchPads;
import ink.ziip.championshipscore.api.game.acerace.model.AceRaceProgress;
import ink.ziip.championshipscore.api.visibility.PlayerVisibilityManager;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class AceRaceAreaTest {

    @Test
    void eachCopyPreloadsTheEditedCourseWithoutMutatingAnAdmittedCopy() throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        World world =
                proxy(
                        World.class,
                        (self, method, args) ->
                                switch (method.getName()) {
                                    case "getName" -> "course";
                                    case "getMinHeight" -> -64;
                                    case "equals" -> self == args[0];
                                    case "hashCode" -> System.identityHashCode(self);
                                    default -> throw new AssertionError(method.getName());
                                });
        set(plugin, "server", proxy(Server.class, (self, method, args) -> world));
        var config = new AceRaceConfig(plugin, "race");
        set(config, "configuration", new YamlConfiguration());
        config.bindConfiguredWorld("course");
        config.setStartSpawnPoint(new Location(world, 0, 65, 0));
        var gates = new YamlConfiguration();
        gates.set("one.pos1", new Vector(-1, 65, 10));
        gates.set("one.pos2", new Vector(1, 66, 10));
        config.setProgressPoints(gates);
        config.setRespawnPoints(List.of("course:0:65:12:0:0"));
        var first = allocate(AceRaceArea.class);
        var second = allocate(AceRaceArea.class);
        for (var area : List.of(first, second)) {
            set(area, "plugin", plugin);
            set(area, "gameConfig", config);
        }
        assertEquals(
                List.of(0, 12),
                first.getStartPreloadLocations().stream().map(Location::getBlockZ).toList());
        gates.set("one.pos1", new Vector(-1, 65, 20));
        gates.set("one.pos2", new Vector(1, 66, 20));
        config.setRespawnPoints(List.of("course:0:65:22:0:0"));
        assertEquals(
                List.of(0, 22),
                second.getStartPreloadLocations().stream().map(Location::getBlockZ).toList());
        assertEquals(10, first.getProgressPoints().getFirst().pos1().getBlockZ());
        assertEquals(20, second.getProgressPoints().getFirst().pos1().getBlockZ());
    }

    @Test
    void permanentLeaveDropsRacerVisibilityAndPersonalLapClockButHoldsRecordedPlaces()
            throws Exception {
        var server = field(Bukkit.class, "server");
        Object old = server.get(null);
        try {
            server.set(
                    null,
                    proxy(
                            Server.class,
                            (self, method, args) -> {
                                if (method.getName().equals("getPlayer")) return null;
                                throw new AssertionError(method.getName());
                            }));
            var area = allocate(AceRaceArea.class);
            var plugin = allocate(ChampionshipsCore.class);
            var visibility = new PlayerVisibilityManager(plugin);
            set(plugin, "visibilityManager", visibility);
            set(area, "plugin", plugin);
            var departed = UUID.randomUUID();
            var first = UUID.randomUUID();
            var remaining = UUID.randomUUID();
            var players = new ArrayList<>(List.of(first, departed, remaining));
            var race = new AceRaceProgress();
            race.finish(first);
            race.startLap(departed, 100);
            race.startLap(remaining, 200);
            var presentation = new AceRacePresentation(plugin, area, players, race);
            String owner =
                    field(AceRacePresentation.class, "visibilityOwner")
                            .get(presentation)
                            .toString();
            var defaultState = visibility.getState(departed);
            visibility.seeSelf(departed, owner, "race");
            visibility.seeSelf(first, "new run", "test");
            set(area, "gamePlayers", players);
            set(area, "raceProgress", race);
            set(area, "presentation", presentation);
            set(area, "launchPads", new AceRaceLaunchPads(plugin, p -> false, id -> {}));
            set(area, "tracks", new HashMap<>());
            area.removeRuntimePlayers(Set.of(first, departed));
            assertAll(
                    () -> assertEquals(defaultState, visibility.getState(departed)),
                    () -> assertFalse(race.lapRunning(departed)),
                    () -> assertTrue(race.lapRunning(remaining)),
                    () -> assertEquals("new run", visibility.getState(first).owner()),
                    () -> assertEquals(2, race.finish(remaining)));
        } finally {
            server.set(null, old);
        }
    }

    @Test
    void resettingALapDropsAllOldRespawnsAndUsesTheNewMovementBaseline() {
        var start = new org.bukkit.Location(null, 2, 3, 4);
        var track = new AceRaceTrackState(start, 1);
        var previous = track.move(new org.bukkit.Location(null, 4, 5, 6));
        assertEquals(start, previous);
        track.captured.add(10);
        track.fallY = -40;
        track.respawn = previous;
        var baseline = new org.bukkit.Location(null, 9, 10, 11);
        track.reset(start, 2, baseline);
        assertTrue(track.captured.isEmpty());
        assertEquals(start, track.respawn);
        assertNotSame(start, track.respawn);
        assertEquals(2, track.fallY);
        assertEquals(baseline, track.move(start));
    }
}
