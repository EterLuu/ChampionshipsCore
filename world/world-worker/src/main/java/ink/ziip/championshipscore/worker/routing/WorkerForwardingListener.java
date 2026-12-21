package ink.ziip.championshipscore.worker.routing;

import ink.ziip.championshipscore.auth.ProxyForwardingTicket.Verifier;

import net.kyori.adventure.text.Component;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

public final class WorkerForwardingListener implements Listener {
    private final Verifier verifier;
    private final Component rejected;

    public WorkerForwardingListener(Verifier verifier, String message) {
        this.verifier = verifier;
        rejected = Component.text(message);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        if (!verifier.verify(
                event.getHostname(), event.getName(), event.getUniqueId(), event.getAddress()))
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, rejected);
    }
}
