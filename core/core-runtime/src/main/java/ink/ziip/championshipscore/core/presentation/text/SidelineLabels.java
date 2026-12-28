package ink.ziip.championshipscore.core.presentation.text;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;

/** The one wording of a sideline reason for Tab, the sidebar, the teleport menu and queries. */
public final class SidelineLabels {
    private SidelineLabels() {}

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
