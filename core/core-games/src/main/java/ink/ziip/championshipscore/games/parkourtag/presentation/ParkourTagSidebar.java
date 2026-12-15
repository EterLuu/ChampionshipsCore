package ink.ziip.championshipscore.games.parkourtag.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagSession;

public final class ParkourTagSidebar {
    private ParkourTagSidebar() {}

    public static void contribute(ParkourTagSession session, SidebarContribution sidebar) {
        var match = session.currentMatch();
        sidebar.matchup(
                match == null ? null : match.getRight(), match == null ? null : match.getLeft());
    }
}
