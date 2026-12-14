package ink.ziip.championshipscore.spi.game;

import java.util.List;

public interface SubArenaCapable {

    default int subArenaCount() {
        return 1;
    }

    default void validateSubArenas(List<Integer> selected, int teams) {}
}
