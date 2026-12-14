package ink.ziip.championshipscore.api.game.framework;

import ink.ziip.championshipscore.api.game.instance.GameAudience;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;

import java.util.function.BooleanSupplier;

/** Movement is constrained by the move router, never by changing walk speed or player mode. */
public final class RoundCountdownTrait implements MechanicTrait<GameStageEnum> {
    private boolean active;

    @Override
    public void onPhaseEnter(GameStageEnum phase) {
        active = phase == GameStageEnum.COUNTDOWN;
    }

    @Override
    public void onPhaseExit(GameStageEnum phase) {
        active = false;
    }

    public boolean frozen(boolean enabled, boolean participant) {
        return active && enabled && participant;
    }

    public void tick(
            GameAudience audience,
            String title,
            String subtitle,
            String actionBar,
            Runnable sound,
            BooleanSupplier current) {
        if (!active || !current.getAsBoolean()) return;
        if (title != null) audience.title(title, subtitle);
        if (actionBar != null && current.getAsBoolean()) audience.actionBar(actionBar);
        if (sound != null && current.getAsBoolean()) sound.run();
    }
}
