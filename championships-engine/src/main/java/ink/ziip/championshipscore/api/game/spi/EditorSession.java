package ink.ziip.championshipscore.api.game.spi;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.setup.SetupTarget;

import org.bukkit.entity.Player;

import java.util.List;

public interface EditorSession {
    SetupTarget getTarget();

    GameTypeEnum getGameType();

    String getAreaName();

    int configDone();

    int configTotal();

    List<String> validationErrors();

    boolean correctWorld(Player player);
}
