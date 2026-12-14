package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

public final class TeamLimits {
    private TeamLimits() {}

    public static String teamCountFailure(GameTypeEnum game, int count) {
        if (count >= 2 && count <= 16) return null;
        return switch (game) {
            case FrostbiteConquest -> MessageConfig.codeText("conquest.team-count");
            case FrostbiteFrenzy ->
                    MessageConfig.codeText("game-start-rules.validate-team-count-4");
            default -> null;
        };
    }

    public static String teamSizeFailure(GameTypeEnum game, String name, int size) {
        return switch (game) {
            case FrostbiteConquest ->
                    size > 4 ? MessageConfig.codeText("conquest.team-size", name) : null;
            case FrostbiteFrenzy ->
                    size > 4 ? MessageConfig.codeText("frostbite.team-size", name) : null;
            case SulfurSoccer ->
                    size > 4 ? MessageConfig.codeText("sulfur-soccer.team-size", name) : null;
            case IAmNotARobot ->
                    size > GameTypeEnum.ROBOT_TRACKS
                            ? MessageConfig.codeText("robot.team-size", name, size)
                            : null;
            default -> null;
        };
    }
}
