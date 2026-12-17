package ink.ziip.championshipscore.games.lasershowdown.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.lasershowdown.runtime.LaserShowdownSession;

public final class LaserShowdownSidebar {
    private LaserShowdownSidebar() {}

    public static void contribute(LaserShowdownSession session, SidebarContribution sidebar) {
        if (sidebar.overview()) sidebar.omit("lasershowdown.kills");
        sidebar.put(
                "lasershowdown.kills",
                Integer.toString(session.getPlayerIndividualKills(sidebar.subject())));
        if (sidebar.hasSlot("{ranking}"))
            sidebar.ranking(session.getRankedTeams(), session::getTeamScore);
    }
}
