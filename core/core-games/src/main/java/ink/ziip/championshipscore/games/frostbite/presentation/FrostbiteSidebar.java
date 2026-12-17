package ink.ziip.championshipscore.games.frostbite.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.frostbite.runtime.FrostbiteSession;

public final class FrostbiteSidebar {
    private FrostbiteSidebar() {}

    public static void contribute(FrostbiteSession session, SidebarContribution sidebar) {
        var viewer = sidebar.subject();
        boolean spectator = sidebar.overview();
        if (spectator) {
            sidebar.omit("frostbite.kills", "frostbite.state");
            return;
        }
        sidebar.put("frostbite.kills", Integer.toString(session.getPlayerKills(viewer)));
        String key = session.getPlayerStateKey(viewer);
        sidebar.put("frostbite.state", sidebar.value("frostbite.state." + key, "-"));
    }
}
