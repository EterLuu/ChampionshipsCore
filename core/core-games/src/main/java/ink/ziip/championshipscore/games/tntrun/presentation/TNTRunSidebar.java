package ink.ziip.championshipscore.games.tntrun.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.tntrun.runtime.TNTRunSession;

public final class TNTRunSidebar {
    private TNTRunSidebar() {}

    public static void contribute(TNTRunSession session, SidebarContribution sidebar) {
        sidebar.put("tntrun.alive", Integer.toString(session.getSurvivedPlayerNums()));
        if (session.remainingSeconds() < 20
                || session.stage() != ink.ziip.championshipscore.spi.game.GameStageEnum.PROGRESS)
            sidebar.omit("tntrun.rain-countdown");
        else sidebar.put("tntrun.rain-countdown", Integer.toString(rainCountdown(session)));
    }

    static int rainCountdown(TNTRunSession session) {
        if (session.stage() != ink.ziip.championshipscore.spi.game.GameStageEnum.PROGRESS) return 0;
        int timer = session.remainingSeconds();
        if (timer >= 120) return timer - 120;
        if (timer >= 60) return timer - 60;
        return Math.max(0, timer - 20);
    }
}
