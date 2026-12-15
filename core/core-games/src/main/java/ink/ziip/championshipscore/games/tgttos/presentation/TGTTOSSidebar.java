package ink.ziip.championshipscore.games.tgttos.presentation;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.tgttos.runtime.TGTTOSSession;

public final class TGTTOSSidebar {
    private TGTTOSSidebar() {}

    public static void contribute(TGTTOSSession session, SidebarContribution sidebar) {
        sidebar.put(
                "tgttos.team-remaining",
                session.slot().notAreaPlayer(sidebar.player())
                        ? ScoreMessages.PLACEHOLDER_NONE
                        : Integer.toString(session.getPlayerTeamNotArrived(sidebar.player())));
        sidebar.put("tgttos.arrived", Integer.toString(session.getArrivedPlayerNums()));
    }
}
