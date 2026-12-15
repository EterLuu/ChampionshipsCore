package ink.ziip.championshipscore.games.parkourtag.presentation;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagSession;

public final class ParkourTagSidebar {
    private ParkourTagSidebar() {}

    public static void contribute(ParkourTagSession session, SidebarContribution sidebar) {
        sidebar.put(
                "parkourtag.role",
                !session.contains(sidebar.viewer())
                        ? ScoreMessages.PLACEHOLDER_PARKOUR_TAG_SPECTATOR
                        : session.isChaser(sidebar.player())
                                ? ScoreMessages.PLACEHOLDER_PARKOUR_TAG_CHASER
                                : ScoreMessages.PLACEHOLDER_PARKOUR_TAG_ESCAPEE);
        var match = session.currentMatch();
        sidebar.matchup(
                match == null ? null : match.getRight(), match == null ? null : match.getLeft());
    }
}
