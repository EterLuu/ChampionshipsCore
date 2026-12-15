package ink.ziip.championshipscore.games.lasershowdown.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

class LaserShowdownKillFeedbackTest {
    @Test
    void decisiveKillMelodyCanFinishDuringSettlement() throws Exception {
        var area = area();
        UUID id = UUID.randomUUID();
        InstanceFixture.roster(area, List.of(id));
        InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
        assertTrue(area.isKillFeedbackCurrent(7, id));
        InstanceFixture.stage(area.slot(), GameStageEnum.END);
        assertTrue(area.isKillFeedbackCurrent(7, id), "a 40th kill must finish all four notes");
    }

    @Test
    void resetNewRunDisposeAndLeavingInvalidateOldNotes() throws Exception {
        var area = area();
        UUID id = UUID.randomUUID();
        InstanceFixture.roster(area, List.of(id));
        for (GameStageEnum stage :
                List.of(
                        GameStageEnum.WAITING,
                        GameStageEnum.PREPARATION,
                        GameStageEnum.COUNTDOWN)) {
            InstanceFixture.stage(area.slot(), stage);
            assertFalse(area.isKillFeedbackCurrent(7, id));
        }
        InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
        set(area.slot(), "startGeneration", 8L);
        assertFalse(area.isKillFeedbackCurrent(7, id));
        set(area.slot(), "startGeneration", 7L);
        set(area.slot(), "disposed", true);
        assertFalse(area.isKillFeedbackCurrent(7, id));
        set(area.slot(), "disposed", false);
        InstanceFixture.roster(area, List.of());
        assertFalse(area.isKillFeedbackCurrent(7, id));
    }

    private static LaserShowdownSession area() throws Exception {

        var area = InstanceFixture.isolated(LaserShowdownSession.class);
        set(area.slot(), "startGeneration", 7L);
        return area;
    }
}
