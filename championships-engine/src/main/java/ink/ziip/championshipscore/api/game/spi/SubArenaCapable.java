package ink.ziip.championshipscore.api.game.spi;

import java.util.List;

public interface SubArenaCapable {

    default int subArenaCount() {
        return 1;
    }

    default void validateSubArenas(List<Integer> selected, int teams) {}
}
