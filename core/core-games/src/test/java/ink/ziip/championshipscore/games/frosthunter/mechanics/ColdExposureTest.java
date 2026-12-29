package ink.ziip.championshipscore.games.frosthunter.mechanics;

import static ink.ziip.championshipscore.games.frosthunter.mechanics.ColdExposure.Action.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.frosthunter.mechanics.ColdExposure.Source;

import org.junit.jupiter.api.Test;

class ColdExposureTest {
    @Test
    void onlyBeingOutsideAccumulatesAndReturningInsideResets() {
        var cold = new ColdExposure(5, 10);
        assertEquals(0, BorderTimeline.distance(14, 2, 4, 1, 20));
        assertEquals(-2, BorderTimeline.distance(4, -11, 4, 1, 20));
        assertEquals(1, BorderTimeline.distance(13, 10, 4, 1, 20));
        assertEquals(Source.NONE, cold.update(8, 0.3, false).source());
        assertEquals(Source.NONE, cold.update(9, 0, false).source());
        assertEquals(Source.BORDER, cold.update(10, -0.01, false).source());
        assertEquals(0.99, cold.update(109, -1, false).progress(), 1e-9);
        assertEquals(Source.NONE, cold.update(110, 0.3, false).source());
        cold.update(111, -0.01, false);
        assertEquals(NONE, cold.update(210, -1, false).action());
        assertEquals(ELIMINATE, cold.update(211, -2, false).action());
    }

    @Test
    void borderTakesPrecedenceAndResetsUpperFloorExposure() {
        var cold = new ColdExposure(5, 10);
        cold.update(0, 3, true);
        assertEquals(NONE, cold.update(199, 1, true).action());
        assertEquals(Source.BORDER, cold.update(200, -1, true).source());
        assertEquals(ELIMINATE, cold.update(300, -1, true).action());
        cold.update(301, 1, true);
        assertEquals(NONE, cold.update(500, 1, true).action());
        assertEquals(FREEZE, cold.update(501, 1, true).action());
        assertEquals(NONE, cold.update(502, 2, true).action());
    }

    @Test
    void frozenTimeClearsBothSourcesAndThawOutsideStartsFiveFreshSeconds() {
        var cold = new ColdExposure(5, 10);
        assertEquals(Source.NONE, cold.update(0, 0.35, false, false).source());
        assertEquals(Source.NONE, cold.update(1, 0, false, false).source());
        assertEquals(Source.BORDER, cold.update(2, -0.001, true, false).source());
        assertEquals(0.99, cold.update(101, -1, true, false).progress(), 1e-9);
        assertEquals(Source.NONE, cold.update(102, -1, true, true).source());
        assertEquals(NONE, cold.update(402, -1, true, true).action());
        assertEquals(0, cold.update(403, -1, true, false).progress());
        assertEquals(NONE, cold.update(502, -1, true, false).action());
        assertEquals(ELIMINATE, cold.update(503, -1, true, false).action());
        cold.update(504, 2, true, false);
        assertEquals(Source.NONE, cold.update(704, 2, true, true).source());
        cold.update(705, 2, true, false);
        cold.reset();
        assertEquals(NONE, cold.update(905, 2, true, false).action());
    }

    @Test
    void heartbeatUsesInclusiveThresholdsAndRoundsWarningDistanceUp() {
        assertEquals(Heartbeat.SILENT, Heartbeat.at(10.001));
        assertEquals(Heartbeat.SILENT, Heartbeat.at(Double.POSITIVE_INFINITY));
        assertEquals(0, Heartbeat.SILENT.warningDistance(100));
        assertEquals(Heartbeat.DISTANT, Heartbeat.at(10));
        assertEquals(24, Heartbeat.at(7.001).periodTicks());
        assertEquals(14, Heartbeat.at(10).warningDistance(10));
        assertEquals(Heartbeat.NEAR, Heartbeat.at(7));
        assertEquals(14, Heartbeat.at(4.001).periodTicks());
        assertEquals(19, Heartbeat.at(7).warningDistance(10));
        assertEquals(Heartbeat.CLOSE, Heartbeat.at(4));
        assertEquals(8, Heartbeat.at(0).periodTicks());
        assertEquals(29, Heartbeat.at(4).warningDistance(10));
        assertEquals(30, Heartbeat.at(4).warningDistance(10.5));
        assertEquals(0, Heartbeat.at(3).warningDistance(-3));
    }
}
