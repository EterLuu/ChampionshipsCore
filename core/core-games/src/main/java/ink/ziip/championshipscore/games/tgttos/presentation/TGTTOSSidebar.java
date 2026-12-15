package ink.ziip.championshipscore.games.tgttos.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.tgttos.runtime.TGTTOSSession;

public final class TGTTOSSidebar {
    private TGTTOSSidebar() {}

    public static void contribute(TGTTOSSession session, SidebarContribution sidebar) {
        sidebar.put("tgttos.arrived", Integer.toString(session.getArrivedPlayerNums()));
    }
}
