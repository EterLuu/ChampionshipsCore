package ink.ziip.championshipscore.core.game.start;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPairedArena;

import org.junit.jupiter.api.Test;

import java.util.List;

class StartTargetsTest {
    private final StartTargets targets = new StartTargets(slot -> true);

    @Test
    void automaticPairAllocationSkipsBusyCopiesAndUsesStablePhysicalIds() throws Exception {
        var first = slot(0, GameStageEnum.PROGRESS);
        var second = slot(1, GameStageEnum.WAITING);
        var third = slot(2, GameStageEnum.WAITING);
        var fourth = slot(3, GameStageEnum.WAITING);
        assertEquals(
                List.of(second, third, fourth),
                targets.copies(List.of(fourth, third, first, second), ArenaSelection.all(), 3));
        assertEquals(
                List.of(fourth, second),
                targets.copies(
                        List.of(first, second, third, fourth), ArenaSelection.parse("4,2"), 2));
        assertEquals(GameStageEnum.PROGRESS, first.getGameStageEnum());
    }

    @Test
    void reservedHighestIndexRemainsAddressableAndCannotBeReplaced() throws Exception {
        var first = slot(0, GameStageEnum.WAITING);
        var last = slot(1, GameStageEnum.WAITING);
        var slots = List.of(first, last);
        var restricted = new StartTargets(area -> area != last);
        assertEquals(List.of(first), restricted.copies(slots, ArenaSelection.all(), 1));
        var reserved =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> restricted.copies(slots, ArenaSelection.parse("2"), 1));
        assertEquals("正式赛已预留副本：2", reserved.getMessage());
        var unknown =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> restricted.copies(slots, ArenaSelection.parse("3"), 1));
        assertNotEquals(reserved.getMessage(), unknown.getMessage());
        assertThrows(
                IllegalArgumentException.class,
                () -> restricted.copies(slots, ArenaSelection.parse("1,2"), 2));
    }

    @Test
    void anUnavailableExplicitCopyDoesNotFallBackOrYieldAPartialBatch() throws Exception {
        var first = slot(0, GameStageEnum.PROGRESS);
        var second = slot(1, GameStageEnum.WAITING);
        assertThrows(
                IllegalArgumentException.class,
                () -> targets.copies(List.of(first, second), ArenaSelection.parse("1,2"), 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> targets.copies(List.of(first, second), ArenaSelection.all(), 2));
        assertThrows(
                IllegalArgumentException.class,
                () -> targets.copies(List.of(first, second), ArenaSelection.parse("3"), 1));
    }

    @Test
    void aSingleMatchReplicaCannotSilentlyIgnoreExtraSelectedIndices() throws Exception {
        var first = slot(0, GameStageEnum.WAITING);
        var second = slot(1, GameStageEnum.WAITING);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        targets.forGame(
                                GameTypeEnum.AceRace,
                                List.of(first, second),
                                4,
                                ArenaSelection.parse("1,2")));
        assertEquals(
                List.of(second),
                targets.forGame(
                        GameTypeEnum.AceRace,
                        List.of(first, second),
                        4,
                        ArenaSelection.parse("2")));
    }

    private static Slot slot(int index, GameStageEnum stage) throws Exception {

        var result = allocate(Slot.class);
        result.index = index;
        result.stage = stage;
        return result;
    }

    private static final class Slot extends TestPairedArena {
        private int index;
        private GameStageEnum stage;

        private Slot() {
            super(null, null);
        }

        @Override
        public int getCopyIndex() {
            return index;
        }

        @Override
        public GameStageEnum getGameStageEnum() {
            return stage;
        }
    }

    @Test
    void formalFiveRequireThreeCopiesWhileManualRejectsOddTeams() throws Exception {
        var pool = List.of(slot(0, GameStageEnum.WAITING), slot(1, GameStageEnum.WAITING));
        for (var game :
                List.of(GameTypeEnum.BattleBox, GameTypeEnum.ParkourTag, GameTypeEnum.LaserBox)) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> targets.forGame(game, pool, 5, ArenaSelection.auto()));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> targets.forEvent(game, pool, 5, ArenaSelection.auto()));
            var adequate = List.of(pool.getFirst(), pool.getLast(), slot(2, GameStageEnum.WAITING));
            assertEquals(adequate, targets.forEvent(game, adequate, 5, ArenaSelection.auto()));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> targets.forEvent(game, pool, 7, ArenaSelection.auto()));
        }
    }
}
