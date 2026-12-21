package ink.ziip.championshipscore.platform.bukkit.world.portal;

import org.bukkit.PortalType;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityPortalEnterEvent;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.logging.Level;

/** Folia bypasses Bukkit portal travel events. Stable proxy identity preserves the native timer. */
public final class FoliaPortalBackend implements Listener {
    private final MultiWorldPortalRouter router;
    private final Plugin plugin;
    private final Map<PortalType, Object> portals = new EnumMap<>(PortalType.class);
    private final Method enter, transfer, exit, wrapper;
    private final Constructor<?> position;

    FoliaPortalBackend(MultiWorldPortalRouter router, Plugin plugin) {
        this.router = router;
        this.plugin = plugin;
        try {
            var portal = Class.forName("net.minecraft.world.level.block.Portal");
            var blocks = Class.forName("net.minecraft.world.level.block.Blocks");
            var entity = Class.forName("net.minecraft.world.entity.Entity");
            var type = Class.forName("net.minecraft.world.entity.Entity$PortalType");
            var pos = Class.forName("net.minecraft.core.BlockPos");
            var level = Class.forName("net.minecraft.server.level.ServerLevel");
            position = pos.getConstructor(int.class, int.class, int.class);
            enter = entity.getMethod("setAsInsidePortal", portal, pos);
            wrapper = entity.getMethod("getBukkitEntity");
            exit = entity.getMethod("endPortalLogicAsync", pos);
            transfer =
                    entity.getDeclaredMethod(
                            "portalToAsync", level, pos, boolean.class, type, Consumer.class);
            transfer.setAccessible(true);
            for (var kind : List.of(PortalType.NETHER, PortalType.ENDER)) {
                String key = kind == PortalType.NETHER ? "NETHER" : "END";
                var delegate = blocks.getField(key + "_PORTAL").get(null);
                var nativeType = type.getField(key).get(null);
                portals.put(
                        kind,
                        Proxy.newProxyInstance(
                                portal.getClassLoader(),
                                new Class<?>[] {portal},
                                (proxy, method, args) ->
                                        switch (method.getName()) {
                                            case "equals" -> proxy == args[0];
                                            case "hashCode" -> System.identityHashCode(proxy);
                                            case "toString" -> "ManagedPortal[" + key + "]";
                                            case "getPortalTransitionTime", "getLocalTransition" ->
                                                    method.invoke(delegate, args);
                                            case "getPortalDestination" -> null;
                                            case "portalAsync" ->
                                                    travel(kind, nativeType, args[1], args[2]);
                                            default ->
                                                    throw new UnsupportedOperationException(
                                                            method.getName());
                                        }));
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unsupported Folia portal API", e);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void enter(EntityPortalEnterEvent event) {
        var source = event.getLocation().getWorld();
        var kind = event.getPortalType();
        var dest = MultiWorldPortalRouter.destination(router.lookup.apply(source), source, kind);
        if (kind == PortalType.END_GATEWAY && dest == source) return;
        event.setCancelled(true);
        if (dest == null) return;
        var at = event.getLocation();
        try {
            enter.invoke(
                    handle(event.getEntity()),
                    portals.get(kind),
                    position.newInstance(at.getBlockX(), at.getBlockY(), at.getBlockZ()));
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().log(Level.WARNING, "Blocked portal entry", e);
        }
    }

    private static Object handle(Object value) throws ReflectiveOperationException {
        return value.getClass().getMethod("getHandle").invoke(value);
    }

    private boolean travel(PortalType kind, Object nativeType, Object nativeEntity, Object pos) {
        try {
            Entity entity = (Entity) wrapper.invoke(nativeEntity);
            World source = entity.getWorld();
            var triad = router.lookup.apply(source);
            World target = MultiWorldPortalRouter.destination(triad, source, kind);
            if (target == null) return false;
            router.departure(entity, triad, target);
            if (entity instanceof Player && source == triad.end())
                return (boolean) exit.invoke(nativeEntity, pos);
            Consumer<Object> arrived =
                    ignored -> {
                        if (target == triad.end() && router.lookup.apply(target) == triad)
                            router.platform(target);
                    };
            return (boolean)
                    transfer.invoke(nativeEntity, handle(target), pos, true, nativeType, arrived);
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Blocked portal transfer", e);
            return false;
        }
    }
}
