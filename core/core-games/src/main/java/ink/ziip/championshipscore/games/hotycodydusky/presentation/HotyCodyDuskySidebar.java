package ink.ziip.championshipscore.games.hotycodydusky.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.hotycodydusky.runtime.HotyCodyDuskySession;

public final class HotyCodyDuskySidebar {
    private HotyCodyDuskySidebar() {}

    public static void contribute(HotyCodyDuskySession session, SidebarContribution sidebar) {
        var plugin = session.slot().plugin();
        var viewer = sidebar.viewer();
        boolean spectator = sidebar.spectator();
        String phaseKey = session.getSidebarPhaseKey();
        sidebar.put(
                "hoty.phase",
                sidebar.value("hoty.phase." + phaseKey, "-")
                        .replace("{wave}", Integer.toString(session.getWaveNumber())));
        String stateKey = session.getSidebarStateKey(viewer, spectator);
        sidebar.put("hoty.state", sidebar.value("hoty.state." + stateKey, "-"));
        sidebar.put("hoty.skill", session.getSidebarSkillDisplay(viewer, spectator));
        sidebar.put("hoty.holder-count", Integer.toString(session.getCodyHolders(viewer).size()));
        sidebar.put("hoty.alive-players", Integer.toString(session.getSurvivedPlayerNums()));
        sidebar.put("hoty.alive-teams", Integer.toString(session.getSurvivedTeamNums()));
        if (!sidebar.hasSlot("{hoty.holders}")) return;
        sidebar.holders(
                session.getCodyHolders(viewer),
                id -> {
                    var team = plugin.getTeamManager().getTeamByPlayer(id);
                    return "  "
                            + (team == null ? "<primary>" : team.getColorCode())
                            + plugin.getPlayerManager().getPlayerName(id);
                });
    }
}
