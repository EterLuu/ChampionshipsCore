package ink.ziip.championshipscore.spi.game;

import ink.ziip.championshipscore.spi.CorePlugin;

@FunctionalInterface
public interface CommandContributor<P extends CorePlugin, C> {
    C create(P plugin);
}
