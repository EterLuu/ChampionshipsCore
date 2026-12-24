package ink.ziip.championshipscore.platform.bukkit.anticheat;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * Authoritative session-scoped Vulcan exemption for server-verified Bot accounts.
 *
 * <p>Uses dynamic event binding so modules carry no compile-time Vulcan dependency, and leaves
 * human player anticheat checks completely untouched.
 */
public final class VulcanBotExemptionBridge implements Listener, AutoCloseable {
    public static final String BYPASS_PERMISSION = "vulcan.bypass";
    private static final List<String> VULCAN_CANCELLABLE_EVENTS =
            List.of(
                    "me.frep.vulcan.api.event.VulcanRegisterPlayerEvent",
                    "me.frep.vulcan.api.event.VulcanFlagEvent",
                    "me.frep.vulcan.api.event.VulcanSetbackEvent",
                    "me.frep.vulcan.api.event.VulcanGhostBlockEvent",
                    "me.frep.vulcan.api.event.VulcanPunishEvent",
                    "me.frep.vulcan.api.event.VulcanDiscordWebhookPunishEvent");

    private final Plugin plugin;
    private final Predicate<Player> exemptBotPredicate;
    private final Map<UUID, PermissionAttachment> attachments = new ConcurrentHashMap<>();
    private final Listener vulcanHook = new Listener() {};

    public VulcanBotExemptionBridge(Plugin plugin, Predicate<Player> exemptBotPredicate) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.exemptBotPredicate = Objects.requireNonNull(exemptBotPredicate, "exemptBotPredicate");
    }

    public void register() {
        var manager = plugin.getServer().getPluginManager();
        manager.registerEvents(this, plugin);
        for (String eventClassName : VULCAN_CANCELLABLE_EVENTS) {
            registerVulcanEvent(eventClassName);
        }
    }

    private void registerVulcanEvent(String className) {
        try {
            Class<?> rawClass = Class.forName(className);
            if (!Event.class.isAssignableFrom(rawClass)
                    || !Cancellable.class.isAssignableFrom(rawClass)) {
                return;
            }
            @SuppressWarnings("unchecked")
            Class<? extends Event> eventClass = (Class<? extends Event>) rawClass;
            Method playerGetter = eventClass.getMethod("getPlayer");
            plugin.getServer()
                    .getPluginManager()
                    .registerEvent(
                            eventClass,
                            vulcanHook,
                            EventPriority.LOWEST,
                            (listener, event) -> {
                                if (!eventClass.isInstance(event)
                                        || !(event instanceof Cancellable cancellable)) return;
                                try {
                                    Object candidate = playerGetter.invoke(event);
                                    if (candidate instanceof Player player && isExempt(player)) {
                                        cancellable.setCancelled(true);
                                    }
                                } catch (ReflectiveOperationException failure) {
                                    plugin.getLogger()
                                            .log(
                                                    Level.FINE,
                                                    "Unable to inspect Vulcan event player",
                                                    failure);
                                }
                            },
                            plugin,
                            true);
        } catch (ClassNotFoundException | NoSuchMethodException | LinkageError ignored) {
            // Vulcan is not installed on this server; skip cleanly.
        }
    }

    public boolean isExempt(Player player) {
        return player != null && exemptBotPredicate.test(player);
    }

    public void refresh(Player player) {
        if (player == null || !plugin.isEnabled() || !player.isOnline()) return;
        if (isExempt(player)) {
            attachments.computeIfAbsent(
                    player.getUniqueId(),
                    ignored -> {
                        PermissionAttachment attachment = player.addAttachment(plugin);
                        attachment.setPermission(BYPASS_PERMISSION, true);
                        return attachment;
                    });
        } else {
            revoke(player);
        }
    }

    public void revoke(Player player) {
        if (player == null) return;
        PermissionAttachment existing = attachments.remove(player.getUniqueId());
        if (existing != null) {
            try {
                player.removeAttachment(existing);
            } catch (RuntimeException ignored) {
                // Player connection may already be tearing down.
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        refresh(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        revoke(event.getPlayer());
    }

    @Override
    public void close() {
        HandlerList.unregisterAll(this);
        HandlerList.unregisterAll(vulcanHook);
        if (!plugin.isEnabled()) {
            attachments.clear();
            return;
        }
        for (Map.Entry<UUID, PermissionAttachment> entry : List.copyOf(attachments.entrySet())) {
            attachments.remove(entry.getKey(), entry.getValue());
            Player online = plugin.getServer().getPlayer(entry.getKey());
            if (online != null) {
                try {
                    online.getScheduler()
                            .run(
                                    plugin,
                                    ignored -> {
                                        try {
                                            online.removeAttachment(entry.getValue());
                                        } catch (RuntimeException ignoredRemoval) {
                                        }
                                    },
                                    null);
                } catch (RuntimeException ignored) {
                }
            }
        }
    }
}
