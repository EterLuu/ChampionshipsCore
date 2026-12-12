package ink.ziip.championshipscore.api.game.riptiderush.runtime;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.riptiderush.course.RiptideCourseGeometry;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideMathQuestion;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideMathRun;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import java.util.List;

class RiptideMathSessionTest {
    private final World world =
            ink.ziip.championshipscore.support.TestObjects.proxy(
                    World.class,
                    (p, m, a) ->
                            switch (m.getName()) {
                                case "getName" -> "raft";
                                case "equals" -> p == a[0];
                                case "hashCode" -> System.identityHashCode(p);
                                default -> throw new AssertionError(m.getName());
                            });

    private Location at(int step) {
        return new Location(world, -1.5, 80, -110.5 + step);
    }

    private RiptideMathSession.Track track() {
        var g =
                RiptideCourseGeometry.resolve(
                        new Location(world, .5, 80, -110.5),
                        new Location(world, .5, 80, 389.5),
                        7,
                        9);
        var gate = new RiptideMathRun.Gate(2, 30, new RiptideMathQuestion(20, 22, 42, 52, true));
        return new RiptideMathSession.Track(new RiptideMathRun(g, List.of(gate), at(29)));
    }

    @Test
    void movementAndFinalSampleCountTheSameCrossingOnce() {
        var t = track();
        t.record(at(29), at(31));
        t.record(at(31), at(32));
        assertEquals(
                List.of(RiptideMathRun.Result.WRONG),
                t.drain(at(32)).stream().map(RiptideMathRun.Answer::result).toList());
        assertTrue(t.drain(at(32)).isEmpty());
    }

    @Test
    void shieldRecoveryDiscardsQueuedAnswers() {
        var t = track();
        t.record(at(29), at(31));
        t.recover(at(33));
        assertTrue(t.drain(at(33)).isEmpty());
    }
}
