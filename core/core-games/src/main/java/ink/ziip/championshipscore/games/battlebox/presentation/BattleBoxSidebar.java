package ink.ziip.championshipscore.games.battlebox.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.battlebox.runtime.BattleBoxSession;

public final class BattleBoxSidebar {
    private BattleBoxSidebar() {}

    public static void contribute(BattleBoxSession session, SidebarContribution sidebar) {
        var match = session.currentMatch();
        sidebar.matchup(
                match == null ? null : match.getRight(), match == null ? null : match.getLeft());
    }
}
