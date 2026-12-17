package ink.ziip.championshipscore.games.hotycodydusky.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.hotycodydusky.runtime.HotyCodyDuskySession;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

public final class HotyCodyDuskySidebar {
    private HotyCodyDuskySidebar() {}

    public static void contribute(HotyCodyDuskySession session, SidebarContribution sidebar) {
        var plugin = session.slot().plugin();
        var viewer = sidebar.subject();
        boolean spectator = sidebar.overview();
        if (spectator) sidebar.omit("hoty.state", "hoty.skill");
        var holders =
                sidebar.spectator() && sidebar.arena() >= 0
                        ? session.holdersIn(sidebar.arena())
                        : session.getCodyHolders(viewer);
        String phaseKey = session.getSidebarPhaseKey();
        sidebar.put(
                "hoty.phase",
                sidebar.value("hoty.phase." + phaseKey, "-")
                        .replace("{wave}", Integer.toString(session.getWaveNumber())));
        String stateKey = session.getSidebarStateKey(viewer, spectator);
        sidebar.put("hoty.state", sidebar.value("hoty.state." + stateKey, "-"));
        var skill = session.getSidebarSkillDisplay(viewer, spectator);
        if (sidebar.spectator() && LegacyText.plainText(skill).equals("-"))
            sidebar.omit("hoty.skill");
        else sidebar.put("hoty.skill", LegacyText.translateColorCodes(skill));
        sidebar.put("hoty.holder-count", Integer.toString(holders.size()));
        int arena = sidebar.arena();
        sidebar.put("hoty.alive-players", Integer.toString(session.survivors(arena)));
        sidebar.put("hoty.alive-teams", Integer.toString(session.survivingTeams(arena)));
        if (!sidebar.hasSlot("{hoty.holders}")) return;
        sidebar.holders(
                holders,
                id -> {
                    var team = plugin.getTeamManager().getTeamByPlayer(id);
                    return "  "
                            + (team == null ? "<primary>" : team.getColorCode())
                            + plugin.getPlayerManager().getPlayerName(id);
                });
    }
}
