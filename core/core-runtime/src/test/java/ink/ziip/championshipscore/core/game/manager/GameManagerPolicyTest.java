package ink.ziip.championshipscore.core.game.manager;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.junit.jupiter.api.Test;

import java.util.List;

class GameManagerPolicyTest {
    @Test
    void lifecycleStagesControlStoppingAndSpectatorAccess() {
        record Policy(
                GameStageEnum stage, boolean stoppable, boolean spectator, boolean administrator) {}
        var policies =
                List.of(
                        new Policy(GameStageEnum.WAITING, false, false, true),
                        new Policy(GameStageEnum.LOADING, true, false, true),
                        new Policy(GameStageEnum.PREPARATION, true, true, true),
                        new Policy(GameStageEnum.COUNTDOWN, true, true, true),
                        new Policy(GameStageEnum.PROGRESS, true, true, true),
                        new Policy(GameStageEnum.STOPPING, true, false, false),
                        new Policy(GameStageEnum.END, false, false, false));
        assertEquals(
                List.of(GameStageEnum.values()), policies.stream().map(Policy::stage).toList());
        for (var policy : policies) {
            String stage = policy.stage().name();
            assertEquals(
                    policy.stoppable(),
                    GameManager.isStoppableStage(policy.stage()),
                    stage + " stop");
            assertEquals(
                    policy.spectator(),
                    GameManager.isSpectatingStageAllowed(policy.stage(), false),
                    stage + " spectator");
            assertEquals(
                    policy.administrator(),
                    GameManager.isSpectatingStageAllowed(policy.stage(), true),
                    stage + " admin");
        }
    }

    @Test
    void strictRosterRestrictionOnlyAppliesOutsideDailyMode() {
        assertFalse(GameManager.shouldEnforceStrictSpectatorRule(false, false));
        assertFalse(GameManager.shouldEnforceStrictSpectatorRule(false, true));
        assertTrue(GameManager.shouldEnforceStrictSpectatorRule(true, false));
        assertFalse(GameManager.shouldEnforceStrictSpectatorRule(true, true));
    }
}
