package ink.ziip.championshipscore.platform.bukkit.movement;

import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority.ExemptionKind;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Vulcan 2.9.7.30 exposes cancellable events but no native timed exemption API. */
final class VulcanExemptionBridge implements Listener {
    private final MovementAuthority authority;
    private final Logger logger;
    private final AtomicBoolean warned = new AtomicBoolean();

    VulcanExemptionBridge(MovementAuthority authority, Logger logger) {
        this.authority = authority;
        this.logger = logger;
    }

    void register(PluginManager manager, Plugin owner) {
        try {
            Plugin vulcan = manager.getPlugin("Vulcan");
            if (vulcan == null || !vulcan.isEnabled()) return;
            ClassLoader loader = vulcan.getClass().getClassLoader();
            var hooks =
                    List.of(
                            resolve(loader, "VulcanFlagEvent"),
                            resolve(loader, "VulcanSetbackEvent"),
                            resolve(loader, "VulcanPunishEvent"));
            for (Hook hook : hooks) {
                manager.registerEvent(
                        hook.type(), this, EventPriority.HIGHEST, hook.executor(), owner, true);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            HandlerList.unregisterAll(this);
            warn(failure);
        }
    }

    private record Hook(Class<? extends Event> type, EventExecutor executor) {}

    private Hook resolve(ClassLoader loader, String name) throws ReflectiveOperationException {
        Class<? extends Event> type =
                loader.loadClass("me.frep.vulcan.api.event." + name)
                        .asSubclass(Cancellable.class)
                        .asSubclass(Event.class);
        var player = type.getMethod("getPlayer");
        var check = type.getMethod("getCheck");
        var checkName = check.getReturnType().getMethod("getName");
        return new Hook(
                type,
                (listener, event) -> {
                    if (!type.isInstance(event)) return;
                    try {
                        var kind = kindFor((String) checkName.invoke(check.invoke(event)));
                        if (kind != null
                                && authority.isExempt(
                                        ((Player) player.invoke(event)).getUniqueId(), kind)) {
                            ((Cancellable) event).setCancelled(true);
                        }
                    } catch (ReflectiveOperationException
                            | RuntimeException
                            | LinkageError failure) {
                        warn(failure);
                    }
                });
    }

    // Match individual check names, never the broad Vulcan category or a substring.
    private static ExemptionKind kindFor(String name) {
        return switch (name.toLowerCase(Locale.ROOT)
                .replace(" ", "")
                .replace("-", "")
                .replace("_", "")) {
            case "movement", "motion", "speed" -> ExemptionKind.MOVEMENT;
            case "velocity", "knockback" -> ExemptionKind.VELOCITY;
            case "flight", "fly" -> ExemptionKind.FLIGHT;
            case "jump" -> ExemptionKind.JUMP;
            case "step" -> ExemptionKind.STEP;
            case "elytra" -> ExemptionKind.ELYTRA;
            case "timer" -> ExemptionKind.TIMER;
            case "invalid", "badpackets" -> ExemptionKind.INVALID;
            case "teleport" -> ExemptionKind.TELEPORT;
            case "riptide" -> ExemptionKind.RIPTIDE;
            default -> null;
        };
    }

    private void warn(Throwable failure) {
        if (warned.compareAndSet(false, true)) {
            logger.log(
                    Level.WARNING,
                    "Vulcan movement exemption hook failed. Gameplay will continue.",
                    failure);
        }
    }
}
