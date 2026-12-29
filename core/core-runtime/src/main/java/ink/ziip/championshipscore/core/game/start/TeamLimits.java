package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

public final class TeamLimits {
    private TeamLimits() {}

    public static String teamCountFailure(GameTypeEnum game, int count) {
        if (count >= 2 && count <= 16) return null;
        return switch (game) {
            case FrostHunter -> MessageConfig.codeText("games.FrostHunter.team-count");
            case FrostbiteConquest -> MessageConfig.codeText("games.FrostbiteConquest.team-count");
            case FrostbiteShowdown ->
                    MessageConfig.codeText("games.common.start.rules.frostbite-team-count");
            default -> null;
        };
    }

    public static String teamSizeFailure(GameTypeEnum game, String name, int size) {
        return switch (game) {
            case FrostHunter ->
                    size > 4 ? MessageConfig.codeText("games.FrostHunter.team-size", name) : null;
            case FrostbiteConquest ->
                    size > 4
                            ? MessageConfig.codeText("games.FrostbiteConquest.team-size", name)
                            : null;
            case FrostbiteShowdown ->
                    size > 4
                            ? MessageConfig.codeText("games.FrostbiteShowdown.team-size", name)
                            : null;
            case SulfurSoccer ->
                    size > 4 ? MessageConfig.codeText("games.SulfurSoccer.team-size", name) : null;
            case IAmNotARobot ->
                    size > GameTypeEnum.ROBOT_TRACKS
                            ? MessageConfig.codeText("games.IAmNotARobot.team-size", name, size)
                            : null;
            default -> null;
        };
    }
}
