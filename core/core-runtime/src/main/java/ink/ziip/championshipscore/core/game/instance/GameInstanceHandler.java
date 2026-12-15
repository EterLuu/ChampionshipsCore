package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.event.MatchProtectionTrait;

import org.bukkit.event.player.PlayerMoveEvent;

/** Legacy moves arrive via GameManagerHandler. Suppress the inherited Bukkit move subscription. */
public class GameInstanceHandler extends MatchProtectionTrait {
    public GameInstanceHandler(RuntimePlugin plugin, BaseGameInstance area) {
        super(plugin, area, null);
    }

    @Override
    public void handleRoutedPlayerMoveLow(PlayerMoveEvent event) {
        super.handleRoutedPlayerMoveLow(event);
    }
}
