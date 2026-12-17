package ink.ziip.championshipscore.games.parkourwarrior.presentation;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.parkourwarrior.runtime.ParkourWarriorSession;

public final class ParkourWarriorSidebar {
    private ParkourWarriorSidebar() {}

    public static void contribute(ParkourWarriorSession session, SidebarContribution sidebar) {
        if (sidebar.overview()) {
            sidebar.omit(
                    "parkourwarrior.main-total", "parkourwarrior.star2", "parkourwarrior.sub1");
            return;
        }
        var tally = session.getPlayerProgress(sidebar.subject());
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
