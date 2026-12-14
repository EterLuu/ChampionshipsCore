package ink.ziip.championshipscore.core.listener;

import net.kyori.adventure.text.Component;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerLoginEvent;

import java.util.function.BooleanSupplier;

/** Installed before async bootstrap. Bukkit removes the listener on plugin disable. */
public final class BootstrapAdmissionGate implements Listener {
    private static final Component STARTING =
            Component.text("The server is starting. Please reconnect in a moment.");
    private final BooleanSupplier ready;

    public BootstrapAdmissionGate(BooleanSupplier ready) {
        this.ready = ready;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (!ready.getAsBoolean())
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, STARTING);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLogin(PlayerLoginEvent event) {
        if (!ready.getAsBoolean()) event.disallow(PlayerLoginEvent.Result.KICK_OTHER, STARTING);
    }
}
