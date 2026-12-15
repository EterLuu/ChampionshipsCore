package ink.ziip.championshipscore.games.parkourwarrior.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.parkourwarrior.runtime.ParkourWarriorSession;

public final class ParkourWarriorSidebar {
    private ParkourWarriorSidebar() {}

    public static void contribute(ParkourWarriorSession session, SidebarContribution sidebar) {
        var tally = session.getPlayerProgress(sidebar.viewer());
        sidebar.put("parkourwarrior.star2", Integer.toString(tally.mainSections()));
        sidebar.put("parkourwarrior.main-total", Integer.toString(tally.completedMain()));
        sidebar.put("parkourwarrior.star3", Integer.toString(tally.threeStar()));
        sidebar.put("parkourwarrior.star4", Integer.toString(tally.fourStar()));
        sidebar.put("parkourwarrior.star5", Integer.toString(tally.fiveStar()));
        for (int branch = 1; branch <= 4; branch++)
            sidebar.put(
                    "parkourwarrior.sub" + branch, Integer.toString(tally.branch("sub" + branch)));
    }
}
