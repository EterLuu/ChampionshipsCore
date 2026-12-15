package ink.ziip.championshipscore.core;

import org.bukkit.Bukkit;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.IllegalPluginAccessException;

import java.util.logging.Level;

public abstract class BaseListener implements Listener {
    protected final RuntimePlugin plugin;
    private boolean registered;

    protected BaseListener(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    public synchronized void register() {
        if (registered) return;
        try {
            Bukkit.getPluginManager().registerEvents(this, plugin);
            registered = true;
        } catch (IllegalPluginAccessException exception) {
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            "Unable to register listener " + getClass().getName(),
                            exception);
        }
    }

    public synchronized void unRegister() {
        if (!registered) return;
        HandlerList.unregisterAll(this);
        registered = false;
    }
}
