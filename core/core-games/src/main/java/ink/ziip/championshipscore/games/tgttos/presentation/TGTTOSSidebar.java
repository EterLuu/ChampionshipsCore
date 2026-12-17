package ink.ziip.championshipscore.games.tgttos.presentation;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.tgttos.runtime.TGTTOSSession;

public final class TGTTOSSidebar {
    private TGTTOSSidebar() {}

    public static void contribute(TGTTOSSession session, SidebarContribution sidebar) {
        if (sidebar.overview()) sidebar.omit("tgttos.team-remaining");
        else
            sidebar.put(
                    "tgttos.team-remaining",
                    session.slot().notAreaPlayer(sidebar.subjectPlayer())
                            ? ScoreMessages.PLACEHOLDER_NONE
                            : Integer.toString(
                                    session.getPlayerTeamNotArrived(sidebar.subjectPlayer())));
        sidebar.put("tgttos.arrived", Integer.toString(session.getArrivedPlayerNums()));
    }
}
