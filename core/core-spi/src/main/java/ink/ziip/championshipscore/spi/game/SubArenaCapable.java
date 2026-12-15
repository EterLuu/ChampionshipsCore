package ink.ziip.championshipscore.spi.game;

import java.util.List;

public interface SubArenaCapable {

    default int subArenaCount() {
        return 1;
    }

    default List<Integer> playableSubArenaIndices() {
        return java.util.stream.IntStream.range(0, Math.max(0, subArenaCount())).boxed().toList();
    }

    default SubArenaPolicy subArenaPolicy() {
        return SubArenaPolicy.NONE;
    }

    default void validateSubArenas(List<Integer> selected, int teams) {}
}
