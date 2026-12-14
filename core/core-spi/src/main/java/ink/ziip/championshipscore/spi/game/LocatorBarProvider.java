package ink.ziip.championshipscore.spi.game;

import java.util.UUID;

public interface LocatorBarProvider {
    default boolean providesLocatorBar() {
        return false;
    }

    default int locatorArenaOf(UUID id) {
        return -1;
    }
}
