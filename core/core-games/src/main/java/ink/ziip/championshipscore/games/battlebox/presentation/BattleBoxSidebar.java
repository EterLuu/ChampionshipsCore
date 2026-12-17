package ink.ziip.championshipscore.games.battlebox.presentation;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.battlebox.runtime.BattleBoxSession;

public final class BattleBoxSidebar {
    private BattleBoxSidebar() {}

    public static void contribute(BattleBoxSession session, SidebarContribution sidebar) {
        var kit = session.getPlayerCurrentWeaponKit(sidebar.subjectPlayer());
        if (kit == null && sidebar.spectator()) sidebar.omit("battlebox.kit");
        else
            sidebar.put(
                    "battlebox.kit", kit == null ? ScoreMessages.PLACEHOLDER_NONE : kit.toString());
        var match = session.currentMatch();
        if (match == null) sidebar.omit("battlebox.wool");
        else {
            var wool = match.countWool();
            sidebar.put(
                    "battlebox.wool",
                    match.getRight().getColorCode()
                            + "■".repeat(wool.right())
                            + match.getLeft().getColorCode()
                            + "■".repeat(wool.left())
                            + ink.ziip.championshipscore.platform.bukkit.text.LegacyText
                                    .translateColorCodes(
                                            "<subtle>"
                                                    + "□"
                                                            .repeat(
                                                                    Math.max(
                                                                            0,
                                                                            9
                                                                                    - wool.left()
                                                                                    - wool
                                                                                            .right()))));
        }
        sidebar.matchup(
                match == null ? null : match.getRight(), match == null ? null : match.getLeft());
    }
}
