package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.presentation.text.CoreMessages;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * Dedicated Adventure bar keeps the client-localized block name intact alongside the game timer.
 */
final class RiptideFloorBar implements AutoCloseable {
    private final BossBar bar =
            BossBar.bossBar(Component.empty(), 1, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
    private final Set<UUID> viewers = new HashSet<>();

    void update(RiptidePresentation.Floor cue, Collection<Player> players) {
        bar.name(cue.bossBar()).progress(cue.progress());
        var stale = new HashSet<>(viewers);
        for (Player player : players) {
            var id = player.getUniqueId();
            stale.remove(id);
            if (viewers.add(id)) player.showBossBar(bar);
        }
        stale.forEach(this::remove);
    }

    void remove(UUID id) {
        if (!viewers.remove(id)) return;
        var player = Bukkit.getPlayer(id);
        if (player != null) {
            player.hideBossBar(bar);
            CoreMessages.sendObjectiveCue(player, Component.empty());
        }
    }

    @Override
    public void close() {
        Set.copyOf(viewers).forEach(this::remove);
    }
}
