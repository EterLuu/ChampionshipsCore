package ink.ziip.championshipscore.games.battlebox.presentation;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.battlebox.runtime.BattleBoxSession;

public final class BattleBoxSidebar {
    private BattleBoxSidebar() {}

    public static void contribute(BattleBoxSession session, SidebarContribution sidebar) {
        var kit = session.getPlayerCurrentWeaponKit(sidebar.player());
        sidebar.put("battlebox.kit", kit == null ? ScoreMessages.PLACEHOLDER_NONE : kit.toString());
        var match = session.currentMatch();
        sidebar.matchup(
                match == null ? null : match.getRight(), match == null ? null : match.getLeft());
    }
}
