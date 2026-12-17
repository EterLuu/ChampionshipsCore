package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

/** Start topology belongs to gameplay ownership, independently of the command spelling. */
public final class GameStartRules {
    public enum Topology {
        PAIRED_COPIES,
        PAIRED_FINAL,
        MULTI_TEAM
    }

    private GameStartRules() {}

    public static Topology topology(GameTypeEnum game) {
        if (FinaleGameRegistry.isRegistered(game)) return Topology.PAIRED_FINAL;
        return game.pairedCopies() ? Topology.PAIRED_COPIES : Topology.MULTI_TEAM;
    }

    public static boolean internalArenas(GameTypeEnum game) {
        return game.internalArenas();
    }

    public static void validateTeamCount(GameTypeEnum game, int count) {
        if (count < 1)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.rules.validate-team-count-1"));
        switch (topology(game)) {
            case PAIRED_FINAL -> {
                if (count != 2)
                    throw new IllegalArgumentException(
                            MessageConfig.codeText(
                                    "games.common.start.rules.validate-team-count-2"));
            }
            case PAIRED_COPIES -> {
                if (count < 2 || count % 2 != 0) {
                    throw new IllegalArgumentException(
                            MessageConfig.codeText(
                                    "games.common.start.rules.validate-team-count-3"));
                }
            }
            case MULTI_TEAM -> {
                String error = TeamLimits.teamCountFailure(game, count);
                if (error != null) throw new IllegalArgumentException(error);
            }
        }
    }
}
