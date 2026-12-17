package ink.ziip.championshipscore.games.buildmart.presentation;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.buildmart.runtime.BuildMartSession;

public final class BuildMartSidebar {
    private BuildMartSidebar() {}

    public static void contribute(BuildMartSession session, SidebarContribution sidebar) {
        var state = sidebar.viewerTeam() == null ? null : session.teamStateOf(sidebar.viewerTeam());
        sidebar.put(
                "buildmart.completed",
                state == null
                        ? ScoreMessages.PLACEHOLDER_NONE
                        : Integer.toString(state.getCompletedCount()));
        sidebar.put(
                "buildmart.stars",
                state == null
                        ? ScoreMessages.PLACEHOLDER_NONE
                        : Integer.toString(state.getTotalStars()));
        if (sidebar.spectator() && state == null)
            sidebar.omit("buildmart.completed", "buildmart.stars");
        var golden = session.getCurrentGolden();
        if (sidebar.spectator() && golden == null) sidebar.omit("buildmart.golden-blueprint");
        sidebar.put(
                "buildmart.golden-blueprint",
                golden == null ? ScoreMessages.PLACEHOLDER_NONE : golden.getDisplayName());
        sidebar.put(
                "buildmart.golden-countdown", Integer.toString(session.goldenSecondsRemaining()));
    }
}
