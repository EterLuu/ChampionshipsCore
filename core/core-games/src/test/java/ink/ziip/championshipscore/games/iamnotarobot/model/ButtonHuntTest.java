package ink.ziip.championshipscore.games.iamnotarobot.model;

import static org.bukkit.block.BlockFace.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.games.iamnotarobot.CourseFixture;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.Cell;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkSurvey;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkSurvey.Shape;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkSurvey.Spot;
import ink.ziip.championshipscore.games.iamnotarobot.model.ButtonHunt.Button;

import org.bukkit.block.BlockFace;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class ButtonHuntTest {
    private static final List<ConfiguredLocation> SPAWNS =
            List.of(new ConfiguredLocation(null, .5, 1, .5, 0, 0));

    private static Spot spot(int x, BlockFace face) {
        return new Spot(new Cell(x, 1, 0), face, EAST);
    }

    private static List<Button> finish(ButtonHunt hunt) {
        for (int i = 0; i < 20000; i++) {
            var draw = hunt.advance();
            if (draw != null) return draw;
        }
        return fail("draw did not terminate");
    }

    @Test
    void sharedSeedDrawsThreeDistinctColorsAndSpotsWithRandomFloorFacings() {
        var course = CourseFixture.course();
        var floor = new Shape(false, Set.of(UP), List.of(new BoundingBox(0, 0, 0, 1, 1, 1)));
        var survey =
                new ParkSurvey(
                        course.park(),
                        course.joint().exit(),
                        new ParkSurvey.Scene() {
                            public Shape read(int x, int y, int z) {
                                return y == 0 ? floor : Shape.AIR;
                            }

                            public boolean clear(Vector eye, Vector target) {
                                return true;
                            }
                        });
        while (!survey.scan()) {}
        var spawns = course.park().spawns();
        var draw = finish(new ButtonHunt(survey, spawns, new Random(5), b -> true));
        assertEquals(draw, finish(new ButtonHunt(survey, spawns, new Random(5), b -> true)));
        assertNotEquals(draw, finish(new ButtonHunt(survey, spawns, new Random(6), b -> true)));
        assertEquals(3, draw.stream().map(Button::color).distinct().count());
        for (var button : draw) {
            var c = button.spot().cell();
            for (var other : draw) {
                if (other == button) continue;
                var d = other.spot().cell();
                assertTrue(Math.hypot(c.x() - d.x(), c.z() - d.z()) >= 14);
            }
            for (var spawn : spawns)
                assertTrue(Math.hypot(c.x() + .5 - spawn.x(), c.z() + .5 - spawn.z()) >= 10);
        }
    }

    private final ParkSurvey survey = mock(ParkSurvey.class);
    private final Spot first = spot(10, UP), second = spot(24, DOWN), third = spot(38, EAST);

    private ButtonHunt hunt(Spot... spots) {
        when(survey.candidates(any())).thenReturn(List.of(spots));
        when(survey.pressable(any())).thenReturn(true);
        when(survey.hidden(any())).thenReturn(true);
        return new ButtonHunt(survey, SPAWNS, new Random(3), b -> b.spot().cell().x() != 52);
    }

    private List<Spot> chosen(ButtonHunt hunt) {
        return finish(hunt).stream().map(Button::spot).toList();
    }

    @Test
    void skipsNearSpawnsBacktracksAndStopsTestingAtFirstStrictTriple() {
        var unused = spot(90, EAST);
        var hunt = hunt(spot(9, WEST), spot(17, EAST), first, second, third, unused);
        assertEquals(List.of(first, second, third), chosen(hunt));
        verify(survey, never()).pressable(unused);
        verify(survey, never()).pressable(spot(9, WEST));
    }

    @Test
    void relaxesExposureBeforeAttachmentsThenDistances() {
        var floor = spot(38, UP);
        var hunt = hunt(first, second, floor, third);
        when(survey.hidden(third)).thenReturn(false);
        assertEquals(List.of(first, second, third), chosen(hunt));
        assertEquals(
                List.of(first, second, floor), chosen(hunt(first, second, spot(25, EAST), floor)));
        var near = spot(5, DOWN);
        assertEquals(List.of(near, first, second), chosen(hunt(near, first, second)));
    }

    @Test
    void supportReachabilityAndDistinctCellsAreMandatoryEvenAfterRelaxation() {
        var invalid = spot(52, EAST);
        assertEquals(List.of(first, second, third), chosen(hunt(invalid, first, second, third)));
        assertThrows(IllegalStateException.class, () -> finish(hunt(first, second, invalid)));
        assertThrows(
                IllegalStateException.class, () -> finish(hunt(first, second, spot(10, EAST))));
        var hunt = hunt(first, second, third);
        when(survey.pressable(second)).thenReturn(false);
        assertThrows(IllegalStateException.class, () -> finish(hunt));
    }
}
