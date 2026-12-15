package ink.ziip.championshipscore.games.craftingfeast.presentation;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.craftingfeast.runtime.CraftingFeastSession;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

public final class CraftingFeastSidebar {
    private CraftingFeastSidebar() {}

    public static void contribute(CraftingFeastSession session, SidebarContribution sidebar) {
        var id = sidebar.viewer();
        if (sidebar.spectator() || !session.contains(id)) {
            for (String metric :
                    java.util.List.of(
                            "completed", "missed", "rating", "streak", "delivered", "score"))
                sidebar.put("craftingfeast." + metric, ScoreMessages.PLACEHOLDER_NONE);
            return;
        }
        sidebar.put("craftingfeast.score", LegacyText.formatPoints(session.score(id)));
        sidebar.put("craftingfeast.completed", Integer.toString(session.completed(id)));
        sidebar.put("craftingfeast.missed", Integer.toString(session.missed(id)));
        sidebar.put("craftingfeast.rating", LegacyText.translateColorCodes(session.rating(id)));
        sidebar.put("craftingfeast.streak", Integer.toString(session.streak(id)));
        sidebar.put("craftingfeast.delivered", Integer.toString(session.delivered(id)));
    }
}
