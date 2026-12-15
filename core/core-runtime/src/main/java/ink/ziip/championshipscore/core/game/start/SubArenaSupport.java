package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.venue.SubArenaScalingPolicy;

import java.util.List;

/**
 * Counts the physical arenas owned by one round; replicas are selected by their manager instead.
 */
public final class SubArenaSupport {
    private SubArenaSupport() {}

    /** Use the same physical slots for command preflight and actual admission, including DAILY. */
    public static void validate(ArenaSlot<?> instance, List<Integer> selected, int teams) {
        instance.validateSubArenas(selected, teams);
    }

    public static List<Integer> resolve(ArenaSlot<?> slot, ArenaSelection selection, int teams) {
        return SubArenaScalingPolicy.resolve(
                slot.subArenaPolicy(),
                selection,
                slot.subArenaCount(),
                slot.playableSubArenaIndices(),
                teams);
    }

    public static int count(ArenaSlot<?> instance) {
        return instance.subArenaCount();
    }
}
