package ink.ziip.championshipscore.games.iamnotarobot.model;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.iamnotarobot.geometry.SliderHall;

import org.junit.jupiter.api.Test;

import java.util.*;

class SliderMapIdsTest {
    @Test
    void allTilesRetainTheirIdsOnReuseAndRestart() {
        var ids = new HashSet<Integer>();
        for (var hall : SliderHall.values())
            for (int round = 1; round <= 2; round++)
                for (int i = 0; i < 128; i++) {
                    int slot = SliderMapIds.index(hall, round, i);
                    assertTrue(ids.add(SliderMapIds.id(slot)));
                }
        assertEquals(1024, ids.size());
        assertTrue(ids.contains(1_100_000));
        assertTrue(ids.contains(1_101_023));
    }

    @Test
    void filledProfileMatchesItsContourAtBothEndsOfTravel() {
        var fills = new HashSet<List<SliderShape.Rect>>();
        for (var shape : SliderShape.STYLES) {
            assertTrue(fills.add(shape.fill));
            for (var edge : shape.outline) {
                double x = edge.x() + edge.w() / 2, y = edge.y() + edge.h() / 2;
                double dx = edge.w() < edge.h() ? SliderHall.OUTLINE : 0;
                double dy = edge.h() < edge.w() ? SliderHall.OUTLINE : 0;
                assertNotEquals(
                        inside(shape, x - dx, y - dy),
                        inside(shape, x + dx, y + dy),
                        "Only the exterior of the fill should be stroked");
            }
            for (int col : new int[] {0, 22})
                for (int row : new int[] {1, 7})
                    for (var r : shape.outline) {
                        assertTrue(
                                SliderHall.coreLeft(col) + r.x() >= 0
                                        && SliderHall.coreLeft(col) + r.x() + r.w() <= 16);
                        assertTrue(
                                SliderHall.coreTop(row) + r.y() >= 0
                                        && SliderHall.coreTop(row) + r.y() + r.h() <= 8);
                    }
        }
    }

    private static boolean inside(SliderShape shape, double x, double y) {
        return shape.fill.stream()
                .anyMatch(r -> r.x() <= x && x < r.x() + r.w() && r.y() <= y && y < r.y() + r.h());
    }
}
