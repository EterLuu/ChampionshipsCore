package ink.ziip.championshipscore.games.parkourtag.presentation;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagSession;

public final class ParkourTagSidebar {
    private ParkourTagSidebar() {}

    public static void contribute(ParkourTagSession session, SidebarContribution sidebar) {
        sidebar.put(
                "parkourtag.role",
                sidebar.overview() || !session.contains(sidebar.subject())
                        ? ScoreMessages.PLACEHOLDER_PARKOUR_TAG_SPECTATOR
                        : session.isChaser(sidebar.subjectPlayer())
                                ? ScoreMessages.PLACEHOLDER_PARKOUR_TAG_CHASER
                                : ScoreMessages.PLACEHOLDER_PARKOUR_TAG_ESCAPEE);
        var match = session.currentMatch();
        if (match == null
                || match.getLeftAreaChaser() == null
                || match.getRightAreaChaser() == null) {
            sidebar.omit("parkourtag.runners", "parkourtag.role");
        } else {
            int right =
                    (int)
                            match.getRightTeamEscapees().stream()
                                    .filter(id -> !match.getPlayerSurviveTimes().containsKey(id))
                                    .count();
            int left =
                    (int)
                            match.getLeftTeamEscapees().stream()
                                    .filter(id -> !match.getPlayerSurviveTimes().containsKey(id))
                                    .count();
            boolean inLeft =
                    sidebar.arena() >= 0
                            ? sidebar.arena() == 0
                            : session.focusArena(sidebar.subject()) == 0;
            sidebar.put("parkourtag.runners", Integer.toString(inLeft ? right : left));
            int mirror = inLeft ? left : right;
            sidebar.put(
                    "parkourtag.status",
                    mirror == 0
                            ? sidebar.value("parkourtag.cleared", "✓")
                            : sidebar.value("parkourtag.remaining", "{count}")
                                    .replace("{count}", String.valueOf(mirror)));
        }
        sidebar.matchup(
                match == null ? null : match.getRight(), match == null ? null : match.getLeft());
    }
}
