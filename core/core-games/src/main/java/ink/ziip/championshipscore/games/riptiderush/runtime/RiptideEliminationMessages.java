package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.config.message.RiptideRushMessages;

import java.util.List;
import java.util.Random;

/** Chooses a configured, category-specific elimination announcement for each player. */
final class RiptideEliminationMessages {
    private RiptideEliminationMessages() {}

    static String choose(EliminationCause reason, Random random) {
        String configured = configured(reason);
        List<String> variants = lines(configured);
        if (variants.isEmpty()) return RiptideRushMessages.RIPTIDE_RUSH_ELIMINATED;
        return variants.get(random.nextInt(variants.size()));
    }

    private static String configured(EliminationCause cause) {
        return switch (cause) {
            case FELL_IN_WATER, LEFT_BEHIND -> RiptideRushMessages.RIPTIDE_RUSH_ELIMINATED_FALL;
            case WRONG_FLOOR -> RiptideRushMessages.RIPTIDE_RUSH_ELIMINATED_FLOOR;
            case WRONG_ANSWER, MISSED_GATE -> RiptideRushMessages.RIPTIDE_RUSH_ELIMINATED_MATH;
            case DISCONNECTED -> RiptideRushMessages.RIPTIDE_RUSH_ELIMINATED_DISCONNECTED;
            case DODGE -> null;
        };
    }

    private static List<String> lines(String configured) {
        if (configured == null || configured.isBlank()) return List.of();
        return configured.lines().map(String::trim).filter(line -> !line.isBlank()).toList();
    }
}
