package ink.ziip.championshipscore.spi.game;

import org.bukkit.entity.Player;

import java.util.List;

public interface EditorSession<T> {
    T getTarget();

    GameTypeEnum getGameType();

    String getAreaName();

    int configDone();

    int configTotal();

    List<String> validationErrors();

    boolean correctWorld(Player player);
}
