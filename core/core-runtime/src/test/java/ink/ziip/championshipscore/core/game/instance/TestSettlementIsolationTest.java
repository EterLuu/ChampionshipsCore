package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPairedArena;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class TestSettlementIsolationTest {
    @ParameterizedTest
    @EnumSource(GameRunMode.class)
    void normalFinishesCalculateInMemoryAndAbortsSuppressScoring(GameRunMode mode)
            throws Exception {
        var area = allocate(TestArena.class);
        set(area, "gameStageEnum", GameStageEnum.WAITING);
        area.prepareRunMode(mode);
        assertTrue(area.isSettlementAllowed(), mode.name());
        assertEquals(mode == GameRunMode.EVENT, area.isFormalEventRun());

        set(field(area.getClass(), "run").get(area), "stop", GameRun.Stop.ABORT);
        // Applying owner metadata must never cancel an abort's scoring suppression.
        area.applyExecutionContext(GameExecutionContext.forRunMode(mode));
        assertFalse(area.isSettlementAllowed());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameRunMode.class,
            names = {"TEST", "TEST_EVENT"})
    void testRunsUseNormalSettlementContractWithoutBecomingFormalEvents(GameRunMode mode)
            throws Exception {
        var area = allocate(TestArena.class);
        set(area, "gameStageEnum", GameStageEnum.WAITING);
        area.prepareRunMode(mode);
        assertTrue(area.getExecutionContext().test());
        assertTrue(area.getExecutionContext().writesSettlement());
        assertTrue(area.isSettlementAllowed());
        assertFalse(area.isFormalEventRun());

        var paired = allocate(TestPairedArena.class);
        set(paired, "gameStageEnum", GameStageEnum.WAITING);
        paired.prepareRunMode(mode);
        assertTrue(paired.isEventRun() == (mode == GameRunMode.TEST_EVENT));
        assertTrue(paired.getExecutionContext().test());
        assertTrue(paired.getExecutionContext().writesSettlement());
        assertTrue(paired.isSettlementAllowed());
        assertFalse(paired.isFormalEventRun());
    }
}
