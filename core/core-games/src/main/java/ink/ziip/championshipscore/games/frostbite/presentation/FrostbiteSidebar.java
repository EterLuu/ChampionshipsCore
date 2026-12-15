package ink.ziip.championshipscore.games.frostbite.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.frostbite.runtime.FrostbiteSession;

public final class FrostbiteSidebar {
    private FrostbiteSidebar() {}

    public static void contribute(FrostbiteSession session, SidebarContribution sidebar) {
        var viewer = sidebar.viewer();
        boolean spectator = sidebar.spectator();
        sidebar.put(
                "frostbite.kills",
                spectator ? "-" : Integer.toString(session.getPlayerKills(viewer)));
        String key = spectator ? "spectator" : session.getPlayerStateKey(viewer);
        sidebar.put("frostbite.state", sidebar.value("frostbite.state." + key, "-"));
    }
}
