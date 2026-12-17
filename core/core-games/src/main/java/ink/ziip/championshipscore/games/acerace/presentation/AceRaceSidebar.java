package ink.ziip.championshipscore.games.acerace.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.acerace.runtime.AceRaceSession;

public final class AceRaceSidebar {
    private AceRaceSidebar() {}

    public static void contribute(AceRaceSession session, SidebarContribution sidebar) {
        var id = sidebar.subject();
        sidebar.put("acerace.finished", Integer.toString(session.getFinishedPlayers().size()));
        if (sidebar.overview() || !session.contains(id)) {
            sidebar.omit(
                    "acerace.position", "acerace.lap", "acerace.checkpoint", "acerace.lap-times");
            return;
        }
        sidebar.put("acerace.position", position(session, id));
        sidebar.put("acerace.lap", lap(session, id));
        sidebar.put("acerace.checkpoint", checkpoint(session, id));
        sidebar.put("acerace.lap-times", session.getLapDurationsDisplay(id));
    }

    static String position(AceRaceSession session, java.util.UUID id) {
        return session.getPlayerPositionDisplay(id) + "/" + session.participants().size();
    }

    static String lap(AceRaceSession session, java.util.UUID id) {
        return session.getCurrentLap(id) + "/" + session.slot().getGameConfig().getLaps();
    }

    static String checkpoint(AceRaceSession session, java.util.UUID id) {
        return session.getReachedProgressPoint(id) + "/" + session.getProgressPoints().size();
    }
}
