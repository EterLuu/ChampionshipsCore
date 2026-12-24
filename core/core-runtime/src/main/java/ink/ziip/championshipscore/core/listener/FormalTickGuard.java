package ink.ziip.championshipscore.core.listener;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.spi.game.GameRunMode;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;

import java.util.regex.Pattern;

public final class FormalTickGuard implements Listener {
    private final RuntimePlugin plugin;

    private static final Pattern TICK =
            Pattern.compile(
                    "^/?(?:minecraft:)?tick\\s+(?:sprint|rate)(?:\\s|$)", Pattern.CASE_INSENSITIVE);

    public FormalTickGuard(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    static boolean changesClock(String command) {
        return TICK.matcher(command.strip()).find();
    }

    private boolean blocked(String command) {
        return changesClock(command)
                && (plugin.hasOnlineFormalBots()
                        || plugin.getVoteManager() != null
                                && plugin.getVoteManager().isVotingOrRevealing()
                        || plugin.getScheduleManager() != null
                                && plugin.getScheduleManager().hasRunningFormalEvent()
                        || plugin.getGameManager() != null
                                && plugin.getGameManager().getStoppableInstances().stream()
                                        .anyMatch(slot -> slot.getRunMode() == GameRunMode.EVENT));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void player(PlayerCommandPreprocessEvent event) {
        if (blocked(event.getMessage())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(MessageConfig.codeText("admin.match.tick-blocked"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void server(ServerCommandEvent event) {
        if (blocked(event.getCommand())) {
            event.setCancelled(true);
            event.getSender().sendMessage(MessageConfig.codeText("admin.match.tick-blocked"));
        }
    }
}
