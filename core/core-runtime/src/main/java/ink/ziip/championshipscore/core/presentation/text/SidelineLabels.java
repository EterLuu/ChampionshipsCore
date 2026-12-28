package ink.ziip.championshipscore.core.presentation.text;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;

/** The one wording of a sideline reason for Tab, the sidebar, the teleport menu and queries. */
public final class SidelineLabels {
    private SidelineLabels() {}

    public static String badge(SidelineReason reason) {
        return MessageConfig.codeText("spectator.sideline-badge", of(reason));
    }

    public static String tabSuffix(SidelineReason reason) {
        return MessageConfig.legacyText("spectator.tab-status", of(reason));
    }

    public static String sidebarStatus(String role) {
        return role.isBlank() ? "" : " " + MessageConfig.legacyText("spectator.status-tag", role);
    }

    public static String of(SidelineReason reason) {
        return MessageConfig.codeText(
                switch (reason) {
                    case RESPAWNING -> "spectator.sideline.respawning";
                    case ELIMINATED -> "spectator.sideline.eliminated";
                    case FINISHED -> "spectator.sideline.finished";
                    case WAITING -> "spectator.sideline.waiting";
                });
    }
}
