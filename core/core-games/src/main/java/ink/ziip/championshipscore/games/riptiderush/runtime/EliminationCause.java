package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.config.message.RiptideRushMessages;

enum EliminationCause {
    FELL_IN_WATER,
    LEFT_BEHIND,
    WRONG_FLOOR,
    WRONG_ANSWER,
    MISSED_GATE,
    DISCONNECTED,
    DODGE;

    boolean shieldable() {
        return this != DISCONNECTED && this != FELL_IN_WATER;
    }

    String reason() {
        return switch (this) {
            case FELL_IN_WATER -> RiptideRushMessages.RIPTIDE_RUSH_REASON_FELL;
            case LEFT_BEHIND -> RiptideRushMessages.RIPTIDE_RUSH_REASON_LEFT_BEHIND;
            case WRONG_FLOOR -> RiptideRushMessages.RIPTIDE_RUSH_REASON_WRONG_FLOOR;
            case WRONG_ANSWER -> RiptideRushMessages.RIPTIDE_RUSH_REASON_WRONG_ANSWER;
            case MISSED_GATE -> RiptideRushMessages.RIPTIDE_RUSH_REASON_MISSED_GATE;
            case DISCONNECTED -> RiptideRushMessages.RIPTIDE_RUSH_REASON_DISCONNECTED;
            case DODGE -> RiptideRushMessages.RIPTIDE_RUSH_REASON_DODGE;
        };
    }
}
