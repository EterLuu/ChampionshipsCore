package ink.ziip.championshipscore.api.game.spi;

import org.bukkit.entity.Player;

public interface InteractiveArenaListener {
    default boolean managesRecipeBook(Player player) {
        return false;
    }
}
