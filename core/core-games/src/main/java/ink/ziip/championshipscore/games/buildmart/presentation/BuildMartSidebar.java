package ink.ziip.championshipscore.games.buildmart.presentation;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.buildmart.runtime.BuildMartSession;

public final class BuildMartSidebar {
    private BuildMartSidebar() {}

    public static void contribute(BuildMartSession session, SidebarContribution sidebar) {
        var state =
                sidebar.viewerTeam() == null || !session.contains(sidebar.viewer())
                        ? null
                        : session.teamStateOf(sidebar.viewerTeam());
        sidebar.put(
                "buildmart.completed-builds",
                state == null
                        ? ScoreMessages.PLACEHOLDER_NONE
                        : Integer.toString(state.getCompletedCount()));
        sidebar.put(
                "buildmart.total-stars",
                state == null
                        ? ScoreMessages.PLACEHOLDER_NONE
                        : Integer.toString(state.getTotalStars()));
        var golden = session.getCurrentGolden();
        sidebar.put(
                "buildmart.golden-blueprint",
                golden == null ? ScoreMessages.PLACEHOLDER_NONE : golden.getDisplayName());
        sidebar.put(
                "buildmart.golden-countdown", Integer.toString(session.goldenSecondsRemaining()));
    }
}
