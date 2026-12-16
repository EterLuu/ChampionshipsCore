package ink.ziip.championshipscore.games.acerace.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class AceRaceSessionTest {

    @Test
    void eachCopyPreloadsTheEditedCourseWithoutMutatingAnAdmittedCopy() throws Exception {
        var plugin = allocate(TestPlugin.class);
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
        config.bindActiveRuntimeWorld("course");
        config.setStartSpawnPoint(new Location(world, 0, 65, 0));
        var gates = new YamlConfiguration();
        VectorConfig.write(gates, "one.pos1", new Vector(-1, 65, 10));
        VectorConfig.write(gates, "one.pos2", new Vector(1, 66, 10));
        config.setProgressPoints(gates);
        config.setRespawnPoints(List.of(new ConfiguredLocation("course", 0, 65, 12, 0f, 0f)));
        set(plugin, "gameManager", allocate(GameManager.class));
        var first = session(plugin, config, List.of());
        var second = session(plugin, config, List.of());
        assertEquals(
                List.of(0, 12),
                first.preloadLocations().stream().map(Location::getBlockZ).toList());
        VectorConfig.write(gates, "one.pos1", new Vector(-1, 65, 20));
        VectorConfig.write(gates, "one.pos2", new Vector(1, 66, 20));
        config.setRespawnPoints(List.of(new ConfiguredLocation("course", 0, 65, 22, 0f, 0f)));
        assertEquals(
                List.of(0, 22),
                second.preloadLocations().stream().map(Location::getBlockZ).toList());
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

            var plugin = allocate(TestPlugin.class);
            var visibility = new PlayerVisibilityManager(plugin);
            set(plugin, "visibilityManager", visibility);
            set(plugin, "gameManager", allocate(GameManager.class));
            var departed = UUID.randomUUID();
            var first = UUID.randomUUID();
            var remaining = UUID.randomUUID();
            var players = new ArrayList<>(List.of(first, departed, remaining));
            var area = session(plugin, new AceRaceConfig(plugin, "race"), players);
            var race = area.raceProgress;
            race.finish(first);
            race.startLap(departed, 100);
            race.startLap(remaining, 200);
            var presentation = area.presentation();
            String owner =
                    field(AceRacePresentation.class, "visibilityOwner")
                            .get(presentation)
                            .toString();
            var defaultState = visibility.getState(departed);
            visibility.seeSelf(departed, owner, "race");
            visibility.seeSelf(first, "new run", "test");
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

    private static AceRaceSession session(
            TestPlugin plugin, AceRaceConfig config, List<UUID> roster) throws Exception {
        ArenaSlot<AceRaceConfig> slot = allocate(ArenaSlot.class);
        set(slot, "plugin", plugin);
        set(slot, "gameConfig", config);
        var session = new AceRaceSession(InstanceFixture.request(slot, List.of(), roster));
        InstanceFixture.bind(session, GameStageEnum.LOADING);
        return session;
    }
}
