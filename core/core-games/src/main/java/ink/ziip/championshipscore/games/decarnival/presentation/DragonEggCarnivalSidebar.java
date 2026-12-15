package ink.ziip.championshipscore.games.decarnival.presentation;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.decarnival.runtime.DragonEggCarnivalSession;

public final class DragonEggCarnivalSidebar {
    private DragonEggCarnivalSidebar() {}

    public static void contribute(DragonEggCarnivalSession session, SidebarContribution sidebar) {
        var right = session.rightTeam();
        var left = session.leftTeam();
        // The two rows follow the viewer's finalist team even when viewing as a spectator.
        var own = session.teamOf(sidebar.player());
        boolean ownRight = own != null && own.equals(right);
        var team = ownRight ? right : left;
        var rival = ownRight ? left : right;
        int rightPoints = right == null ? 0 : session.getRightTeamPoints();
        int leftPoints = left == null ? 0 : session.getLeftTeamPoints();
        sidebar.put(
                "decarnival.team",
                team == null ? ScoreMessages.PLACEHOLDER_NONE : team.getColoredName());
        sidebar.put(
                "decarnival.rival",
                rival == null ? ScoreMessages.PLACEHOLDER_NONE : rival.getColoredName());
        sidebar.put("decarnival.team-wins", Integer.toString(ownRight ? rightPoints : leftPoints));
        sidebar.put("decarnival.rival-wins", Integer.toString(ownRight ? leftPoints : rightPoints));
        sidebar.matchup(right, left);
        sidebar.put("decarnival.right-points", Integer.toString(rightPoints));
        sidebar.put("decarnival.left-points", Integer.toString(leftPoints));
    }
}
