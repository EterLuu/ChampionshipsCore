package ink.ziip.championshipscore.core.game.venue;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.spi.game.SubArenaPolicy;

import java.util.List;
import java.util.stream.IntStream;

/** Pure admission policy. Physical numbering and explicit ordering survive sparse grids. */
public final class SubArenaScalingPolicy {
    public static final int STANDARD_MAX_TEAMS = 16;

    private SubArenaScalingPolicy() {}

    public static List<Integer> resolve(
            SubArenaPolicy policy, ArenaSelection selection, int totalCount, int teams) {
        return resolve(
                policy,
                selection,
                totalCount,
                selection.isAuto() ? selection.resolve(totalCount) : List.of(),
                teams);
    }

    public static List<Integer> resolve(
            SubArenaPolicy policy,
            ArenaSelection selection,
            int totalCount,
            List<Integer> playableIndices,
            int teams) {
        if (policy == SubArenaPolicy.NONE) return selection.resolve(1);
        if (!selection.isAuto() || totalCount < 1) return selection.resolve(totalCount);
        if (policy == SubArenaPolicy.TEAM_LANE) {
            if (teams > totalCount)
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "games.common.start.copies.insufficient", teams, totalCount));
            return IntStream.range(0, Math.max(teams, 1)).boxed().toList();
        }
        int playable = playableIndices.size();
        if (playable == 0)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.arena-selection.none-available"));
        int count =
                Math.clamp(Math.ceilDiv((long) teams * playable, STANDARD_MAX_TEAMS), 1, playable);
        return ArenaSelection.explicit(playableIndices.subList(0, count)).resolve(totalCount);
    }
}
