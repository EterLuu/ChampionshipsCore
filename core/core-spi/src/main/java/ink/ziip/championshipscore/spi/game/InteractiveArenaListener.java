package ink.ziip.championshipscore.spi.game;

import org.bukkit.entity.Player;

public interface InteractiveArenaListener {
    default boolean managesRecipeBook(Player player) {
        return false;
    }
}
