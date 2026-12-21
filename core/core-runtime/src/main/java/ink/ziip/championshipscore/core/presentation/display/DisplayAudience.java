package ink.ziip.championshipscore.core.presentation.display;

import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;

import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Per-viewer presentation of decorative entities. A player cannot be a display target. */
public final class DisplayAudience {
    private DisplayAudience() {}

    public static void show(Plugin plugin, Player viewer, Display display) {
        SpectatorStateService.setDisplayVisible(plugin, viewer, display, true);
    }

    public static void hide(Plugin plugin, Player viewer, Display display) {
        SpectatorStateService.setDisplayVisible(plugin, viewer, display, false);
    }
}
