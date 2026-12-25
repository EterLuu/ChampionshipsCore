package ink.ziip.championshipscore.platform.bukkit.anticheat;

import org.bukkit.Bukkit;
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

    /** Hosts that temporarily trust a pre-login must also verify the joined connection. */
    public interface BotSessionPolicy {
        boolean ownsBotSession(Player player);

        long authenticationWindowTicks();
    }

    private record Grant(Player player, PermissionAttachment attachment) {
        void detach() {
            try {
                player.removeAttachment(attachment);
            } catch (RuntimeException ignored) {
                // A retired connection may already have dropped its attachments.
            }
        }
    }

    private final Plugin plugin;
    private final Predicate<Player> exemptBotPredicate;
    private final Map<UUID, Grant> attachments = new ConcurrentHashMap<>();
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
        return player != null
                && (!(plugin instanceof BotSessionPolicy policy) || policy.ownsBotSession(player))
                && exemptBotPredicate.test(player);
    }

    public void refresh(Player player) {
        if (player == null || !plugin.isEnabled() || !player.isOnline()) return;
        if (!isExempt(player)) {
            revoke(player);
            return;
        }
        attachments.compute(
                player.getUniqueId(),
                (id, previous) -> {
                    if (previous != null && previous.player() == player) return previous;
                    if (previous != null) retire(previous);
                    PermissionAttachment attachment = player.addAttachment(plugin);
                    attachment.setPermission(BYPASS_PERMISSION, true);
                    return new Grant(player, attachment);
                });
    }

    private void retire(Grant grant) {
        try {
            var owner = grant.player();
            if (Bukkit.getServer() == null || Bukkit.isOwnedByCurrentRegion(owner)) grant.detach();
            else owner.getScheduler().run(plugin, ignored -> grant.detach(), null);
        } catch (RuntimeException ignored) {
            // The old entity may already be retired.
        }
    }

    public void revoke(Player player) {
        if (player == null) return;
        UUID id = player.getUniqueId();
        Grant grant = attachments.get(id);
        if (grant != null && grant.player() == player && attachments.remove(id, grant))
            grant.detach();
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Grant previous = attachments.get(player.getUniqueId());
        if (previous != null
                && previous.player() != player
                && attachments.remove(player.getUniqueId(), previous)) retire(previous);
        refresh(player);
        if (plugin instanceof BotSessionPolicy policy && policy.ownsBotSession(player)) {
            try {
                var check =
                        player.getScheduler()
                                .runDelayed(
                                        plugin,
                                        ignored -> {
                                            if (!policy.ownsBotSession(player)) revoke(player);
                                        },
                                        null,
                                        policy.authenticationWindowTicks() + 1);
                if (check == null) revoke(player);
            } catch (RuntimeException rejected) {
                revoke(player);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        revoke(event.getPlayer());
    }

    @Override
    public void close() {
        HandlerList.unregisterAll(this);
        HandlerList.unregisterAll(vulcanHook);
        for (var entry : List.copyOf(attachments.entrySet())) {
            if (attachments.remove(entry.getKey(), entry.getValue())) retire(entry.getValue());
        }
    }
}
