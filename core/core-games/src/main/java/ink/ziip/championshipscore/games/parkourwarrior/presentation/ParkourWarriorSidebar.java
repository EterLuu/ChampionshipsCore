package ink.ziip.championshipscore.games.parkourwarrior.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.parkourwarrior.runtime.ParkourWarriorSession;

public final class ParkourWarriorSidebar {
    private ParkourWarriorSidebar() {}

    public static void contribute(ParkourWarriorSession session, SidebarContribution sidebar) {
        var tally = session.getPlayerProgress(sidebar.viewer());
        sidebar.put("parkourwarrior.main", Integer.toString(tally.mainSections()));
        sidebar.put("parkourwarrior.completed", Integer.toString(tally.completedMain()));
        sidebar.put("parkourwarrior.3rd", Integer.toString(tally.threeStar()));
        sidebar.put("parkourwarrior.4th", Integer.toString(tally.fourStar()));
        sidebar.put("parkourwarrior.5th", Integer.toString(tally.fiveStar()));
        for (int branch = 1; branch <= 4; branch++)
            sidebar.put(
                    "parkourwarrior.sub" + branch, Integer.toString(tally.branch("sub" + branch)));
    }
}
