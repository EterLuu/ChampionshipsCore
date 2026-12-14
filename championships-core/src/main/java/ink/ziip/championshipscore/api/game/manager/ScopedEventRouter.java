package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.instance.GameInstanceHandler;
import ink.ziip.championshipscore.api.game.instance.GameRun;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.presence.ActorPresenceRegistry;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;

/** One Bukkit subscription per declared event and priority. Only live runs own executors. */
public final class ScopedEventRouter implements Listener, AutoCloseable {
    private record Route(Class<? extends Event> type, EventPriority priority) {}

    private record ActiveMatchBinding(
            GameRun run, Set<String> worlds, Map<Route, List<RegisteredListener>> handlers) {}

    private record Handler(Route route, EventExecutor executor, boolean ignoreCancelled) {}

    private final Map<Class<?>, List<Handler>> definitions = new HashMap<>();
    private final Plugin plugin;
    private final ActorPresenceRegistry actors;
    // The registry already indexes UUID -> area, including late arrivals and detachments.
    private final Map<BaseGameInstance, ActiveMatchBinding> active = new ConcurrentHashMap<>();
    private final Map<String, CopyOnWriteArrayList<ActiveMatchBinding>> worlds =
            new ConcurrentHashMap<>();
    // Retain passive action protection between rounds, even after the old run detaches.
    private final Set<Route> protections = new HashSet<>();
    private final Set<Route> subscriptions = new HashSet<>();

    ScopedEventRouter(Plugin plugin, ActorPresenceRegistry actors) {
        this.plugin = plugin;
        this.actors = actors;
    }

    public void bind(BaseGameInstance area, Listener... listeners) {
        if (area.isDisposed() || area.getGameStageEnum() == GameStageEnum.WAITING) return;
        var previous = active.get(area);
        if (previous != null && previous.run == area.currentRun()) return;
        unbind(area);
        Map<Route, List<RegisteredListener>> handlers = new HashMap<>();
        for (var listener : listeners) {
            if (listener == null) continue;
            for (Handler handler :
                    definitions.computeIfAbsent(listener.getClass(), ScopedEventRouter::discover)) {
                var route = handler.route();
                handlers.computeIfAbsent(route, ignored -> new ArrayList<>())
                        .add(
                                new RegisteredListener(
                                        listener,
                                        handler.executor(),
                                        route.priority(),
                                        plugin,
                                        handler.ignoreCancelled()));
                if (listener instanceof GameInstanceHandler) protections.add(route);
                subscribe(route);
            }
        }
        var binding = new ActiveMatchBinding(area.currentRun(), area.eventWorlds(), handlers);
        active.put(area, binding);
        for (String world : binding.worlds)
            worlds.computeIfAbsent(world, ignored -> new CopyOnWriteArrayList<>()).add(binding);
    }

    // Paper generates a typed executor once per method. Include interface defaults (Bingo) and
    // non-public handlers, without routing through JavaPluginLoader's reflective executors.
    private static List<Handler> discover(Class<?> listener) {
        var methods = new LinkedHashSet<>(Arrays.asList(listener.getMethods()));
        Collections.addAll(methods, listener.getDeclaredMethods());
        var handlers = new ArrayList<Handler>();
        for (var method : methods) {
            var annotation = method.getAnnotation(EventHandler.class);
            if (annotation == null || method.isSynthetic() || method.isBridge()) continue;
            if (method.getParameterCount() != 1
                    || !Event.class.isAssignableFrom(method.getParameterTypes()[0])
                    || !method.trySetAccessible())
                throw new IllegalStateException("Invalid game handler " + method);
            var type = method.getParameterTypes()[0].asSubclass(Event.class);
            handlers.add(
                    new Handler(
                            new Route(type, annotation.priority()),
                            EventExecutor.create(method, type),
                            annotation.ignoreCancelled()));
        }
        return List.copyOf(handlers);
    }

    private void subscribe(Route route) {
        if (subscriptions.contains(route)) return;
        plugin.getServer()
                .getPluginManager()
                .registerEvent(
                        route.type,
                        this,
                        route.priority,
                        (listener, event) -> {
                            // Several Bukkit subclasses share their parent's HandlerList.
                            if (route.type.isInstance(event)
                                    && (!active.isEmpty() || protections.contains(route)))
                                dispatch(route, event);
                        },
                        plugin,
                        false);
        subscriptions.add(route);
    }

    public void unbind(BaseGameInstance area) {
        var binding = active.remove(area);
        if (binding == null) return;
        for (String world : binding.worlds) {
            var list = worlds.get(world);
            list.remove(binding);
            if (list.isEmpty()) worlds.remove(world, list);
        }
    }

    BaseGameInstance activeArea(UUID id) {
        var area = actors.activeMatchOf(id);
        return area != null && active.containsKey(area) ? area : null;
    }

    private boolean held(Player player) {
        return player != null && actors.presenceOf(player.getUniqueId()).held();
    }

    private boolean excluded(Player player) {
        return player != null
                && (actors.isExcludedFromGameplay(player.getUniqueId())
                        || player.getGameMode() == GameMode.SPECTATOR);
    }

    private void dispatch(Route route, Event event) {
        Player primary = EventActors.primary(event);
        Player secondary = EventActors.secondary(event);
        if (protections.contains(route)
                && event instanceof Cancellable action
                && (held(primary) || held(secondary))) {
            action.setCancelled(true);
            return;
        }
        if (!(event instanceof PlayerJoinEvent
                        || event instanceof PlayerQuitEvent
                        || event instanceof PlayerRespawnEvent)
                && (excluded(primary) || excluded(secondary))) return;
        Player actor = primary != null ? primary : secondary;
        if (actor != null) {
            var area = actors.activeMatchOf(actor.getUniqueId());
            if (area != null) deliver(active.get(area), route, event);
            return;
        }
        var world = EventActors.world(event);
        if (world == null) return;
        var bindings = worlds.get(world.getName());
        if (bindings != null) for (var binding : bindings) deliver(binding, route, event);
    }

    private void deliver(ActiveMatchBinding binding, Route route, Event event) {
        if (binding == null) return;
        var handlers = binding.handlers.get(route);
        if (handlers == null) return;
        for (var handler : handlers) {
            // A previous handler may have synchronously ended or replaced this run.
            if (!binding.run.isCurrent() || active.get(binding.run.area()) != binding) return;
            try {
                handler.callEvent(event);
            } catch (EventException | RuntimeException failure) {
                plugin.getLogger()
                        .log(
                                Level.SEVERE,
                                "Failed to route "
                                        + event.getEventName()
                                        + " to "
                                        + handler.getListener().getClass().getName(),
                                failure);
            }
        }
    }

    @Override
    public void close() {
        active.clear();
        worlds.clear();
        HandlerList.unregisterAll(this);
        protections.clear();
        subscriptions.clear();
        definitions.clear();
    }
}
