package ink.ziip.championshipscore.core.game.studio;

import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.spi.game.EditorSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;

import java.util.*;

public record StudioSession(UUID editor, StudioWorldSandbox sandbox, GameMode originalMode)
        implements EditorSession<SetupTarget> {
    public StudioWorldSandbox getTarget() {
        return sandbox;
    }

    public String getAreaName() {
        return sandbox.name();
    }

    public GameTypeEnum getGameType() {
        return sandbox.gameType();
    }

    public boolean correctWorld(Player player) {
        return player.getWorld().getName().equals(sandbox.worldName());
    }

    public int configDone() {
        return 0;
    }

    public int configTotal() {
        return 0;
    }

    public List<String> validationErrors() {
        return List.of();
    }
}
