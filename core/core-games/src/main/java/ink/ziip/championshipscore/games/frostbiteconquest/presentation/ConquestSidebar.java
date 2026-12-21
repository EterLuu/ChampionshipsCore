package ink.ziip.championshipscore.games.frostbiteconquest.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.frostbiteconquest.runtime.ConquestSession;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

public final class ConquestSidebar {
    private ConquestSidebar() {}

    public static void contribute(ConquestSession session, SidebarContribution sidebar) {
        var viewer = sidebar.subject();
        boolean omitScore =
                (sidebar.spectator() && sidebar.viewerTeam() == null)
                        || (!sidebar.spectator() && !session.hasSeat(viewer));
        if (omitScore) {
            sidebar.omit("conquest.score");
        } else {
            sidebar.put(
                    "conquest.score",
                    sidebar.spectator()
                            ? Integer.toString(session.scoreOf(sidebar.viewerTeam()))
                            : session.teamScore(viewer));
        }
        sidebar.put("conquest.state", session.playerState(viewer));
        sidebar.put("conquest.round", Integer.toString(session.roundNumber()));
        sidebar.put("conquest.rounds", session.slot().isFormalEventRun() ? "3" : "1");
        if (session.stage() == GameStageEnum.PROGRESS)
            sidebar.put("conquest.next", session.nextEventLine());
        else sidebar.omit("conquest.next");
        if (sidebar.hasSlot("{ranking}")) {
            sidebar.ranking(
                    session.rankedTeamsForViewer(viewer, sidebar.spectator(), sidebar.viewerTeam()),
                    session::scoreOf);
        }
    }
}
