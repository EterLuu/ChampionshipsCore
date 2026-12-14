package ink.ziip.championshipscore.core.listener;

import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.chat.MuteDuration;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import io.papermc.paper.event.player.AsyncChatEvent;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;

/** Public chat only: the /teammsg command path remains available to muted players. */
public final class PublicChatMuteListener extends BaseListener {
    PublicChatMuteListener(RuntimePlugin plugin) {
        super(plugin);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPublicChat(AsyncChatEvent event) {
        var mute = plugin.getPublicChatMuteManager().activeMute(event.getPlayer().getUniqueId());
        if (mute == null) return;
        event.setCancelled(true);
        String notice =
                (mute.permanent()
                                ? AdminMessages.CHAT_MUTED_PERMANENT
                                : AdminMessages.CHAT_MUTED_TEMPORARY)
                        .replace("%reason%", mute.reason())
                        .replace(
                                "%remaining%",
                                MuteDuration.formatMillis(
                                        Math.max(
                                                0, mute.expiresAt() - System.currentTimeMillis())));
        plugin.getServer()
                .getScheduler()
                .runTask(plugin, () -> event.getPlayer().sendMessage(LegacyText.component(notice)));
    }
}
