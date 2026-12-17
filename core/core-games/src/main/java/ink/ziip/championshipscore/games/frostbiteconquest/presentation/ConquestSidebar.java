package ink.ziip.championshipscore.games.frostbiteconquest.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.frostbiteconquest.runtime.ConquestSession;

public final class ConquestSidebar {
    private ConquestSidebar() {}

    public static void contribute(ConquestSession session, SidebarContribution sidebar) {
        var viewer = sidebar.subject();
        if (sidebar.spectator() && sidebar.viewerTeam() == null) sidebar.omit("conquest.score");
        if (!sidebar.spectator() && !session.hasSeat(viewer)) sidebar.omit("conquest.score");
        sidebar.put(
                "conquest.score",
                sidebar.spectator()
                        ? Integer.toString(session.scoreOf(sidebar.viewerTeam()))
                        : session.teamScore(viewer));
        sidebar.put("conquest.state", session.playerState(viewer));
        sidebar.put("conquest.round", Integer.toString(session.roundNumber()));
        sidebar.put("conquest.rounds", session.slot().isFormalEventRun() ? "3" : "1");
        if (session.stage() == ink.ziip.championshipscore.spi.game.GameStageEnum.PROGRESS)
            sidebar.put("conquest.next", session.nextEventLine());
        else sidebar.omit("conquest.next");
        if (sidebar.hasSlot("{ranking}")) sidebar.ranking(session.rankedTeams(), session::scoreOf);
    }
}
