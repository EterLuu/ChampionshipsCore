package ink.ziip.championshipscore.spi.game;

import ink.ziip.championshipscore.spi.CorePlugin;

import java.util.List;

@FunctionalInterface
public interface PlaceholderContributor<P extends CorePlugin, E> {
    List<E> create(P plugin);
}
