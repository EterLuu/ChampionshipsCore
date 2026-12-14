package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;

import java.util.List;

/**
 * Counts the physical arenas owned by one round; replicas are selected by their manager instead.
 */
public final class SubArenaSupport {
    private SubArenaSupport() {}

    /** Use the same physical slots for command preflight and actual admission, including DAILY. */
    public static void validate(BaseGameInstance instance, List<Integer> selected, int teams) {
        instance.validateSubArenas(selected, teams);
    }

    public static int count(BaseGameInstance instance) {
        return instance.subArenaCount();
    }
}
