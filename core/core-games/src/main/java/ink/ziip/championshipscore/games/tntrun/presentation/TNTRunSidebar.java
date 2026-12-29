package ink.ziip.championshipscore.games.tntrun.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.tntrun.runtime.TNTRunSession;

public final class TNTRunSidebar {
    private TNTRunSidebar() {}

    public static void contribute(TNTRunSession session, SidebarContribution sidebar) {
        sidebar.put("tntrun.alive", Integer.toString(session.getSurvivedPlayerNums()));
        int rain = session.secondsUntilRain();
        if (rain < 0) sidebar.omit("tntrun.rain-countdown");
        else sidebar.put("tntrun.rain-countdown", Integer.toString(rain));
    }

    static int rainCountdown(TNTRunSession session) {
        return Math.max(0, session.secondsUntilRain());
    }
}
