package ink.ziip.championshipscore.games.frostbiteconquest.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.frostbiteconquest.runtime.ConquestSession;

public final class ConquestSidebar {
    private ConquestSidebar() {}

    public static void contribute(ConquestSession session, SidebarContribution sidebar) {
        var viewer = sidebar.viewer();
        sidebar.put("conquest.score", session.teamScore(viewer));
        sidebar.put("conquest.state", session.playerState(viewer));
        sidebar.put("conquest.round", Integer.toString(session.roundNumber()));
        sidebar.put("conquest.rounds", session.slot().isFormalEventRun() ? "3" : "1");
        sidebar.put("conquest.next", session.nextEventLine());
        if (sidebar.hasSlot("{ranking}")) sidebar.ranking(session.rankedTeams(), session::scoreOf);
    }
}
