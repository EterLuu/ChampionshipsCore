package ink.ziip.championshipscore.games.dodgebolt.presentation;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.dodgebolt.model.DodgeboltSide;
import ink.ziip.championshipscore.games.dodgebolt.runtime.DodgeboltSession;

public final class DodgeboltSidebar {
    private DodgeboltSidebar() {}

    public static void contribute(DodgeboltSession session, SidebarContribution sidebar) {
        var right = session.rightTeam();
        var left = session.leftTeam();
        if (sidebar.spectator() && (right == null || left == null))
            sidebar.omit("dodgebolt.right-team", "dodgebolt.left-team");
        sidebar.put(
                "dodgebolt.right-team",
                right == null ? ScoreMessages.PLACEHOLDER_NONE : right.getColoredName());
        sidebar.put(
                "dodgebolt.left-team",
                left == null ? ScoreMessages.PLACEHOLDER_NONE : left.getColoredName());
        sidebar.put(
                "dodgebolt.right-alive",
                Integer.toString(session.getAliveCount(DodgeboltSide.RIGHT)));
        sidebar.put(
                "dodgebolt.left-alive",
                Integer.toString(session.getAliveCount(DodgeboltSide.LEFT)));
        sidebar.matchup(right, left);
        sidebar.put("dodgebolt.round", Integer.toString(session.getRoundNumber()));
        sidebar.put("dodgebolt.shots", Integer.toString(session.getShotsThisRound()));
        sidebar.put("dodgebolt.right-wins", Integer.toString(session.getRightWins()));
        sidebar.put("dodgebolt.left-wins", Integer.toString(session.getLeftWins()));
    }
}
