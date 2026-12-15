package ink.ziip.championshipscore.core.game.manager;

import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.core.game.event.MatchProtectionTrait;
import ink.ziip.championshipscore.core.game.instance.GameRun;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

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
            GameRun run, Set<String> worlds, Map<Route, List<Registration>> handlers) {}

    private record Registration(EventScope scope, RegisteredListener listener, boolean passive) {}

    private record Target(Object receiver) implements Listener {}

    private record Handler(Route route, EventExecutor executor, boolean ignoreCancelled) {}

    private final Map<Class<?>, List<Handler>> definitions = new HashMap<>();
    private final Plugin plugin;
    private final ActorPresenceRegistry actors;
    // The registry already indexes UUID -> area, including late arrivals and detachments.
    private final Map<ArenaSlot<?>, ActiveMatchBinding> active = new ConcurrentHashMap<>();
    private final Map<String, CopyOnWriteArrayList<ActiveMatchBinding>> worlds =
            new ConcurrentHashMap<>();
    // Retain passive action protection between rounds, even after the old run detaches.
    private final Set<Route> protections = new HashSet<>();
    private final Set<Route> subscriptions = new HashSet<>();

    public ScopedEventRouter(Plugin plugin, ActorPresenceRegistry actors) {
        this.plugin = plugin;
        this.actors = actors;
    }

    public void bind(ArenaSlot<?> area, Listener... listeners) {
        if (area.isDisposed() || area.getGameStageEnum() == GameStageEnum.WAITING) return;
        var previous = active.get(area);
        if (previous != null && previous.run == area.currentRun()) return;
        var binding = binding(area.currentRun());
        for (var listener : listeners)
            if (listener != null)
                listen(binding, null, listener, listener instanceof MatchProtectionTrait);
    }

    private ActiveMatchBinding binding(GameRun run) {
        var area = run.area();
        if (!run.isCurrent()) throw new IllegalStateException("Expired game run");
        var old = active.get(area);
        if (old != null && old.run == run) return old;
        unbind(area);
        var binding =
                new ActiveMatchBinding(
                        run, Set.copyOf(area.eventWorlds()), new ConcurrentHashMap<>());
        active.put(area, binding);
        for (String world : binding.worlds)
            worlds.computeIfAbsent(world, ignored -> new CopyOnWriteArrayList<>()).add(binding);
        return binding;
    }

    public <E extends Event> void register(
            EventScope scope,
            Class<E> type,
            EventPriority priority,
            boolean ignoreCancelled,
            java.util.function.Consumer<E> action) {
        add(
                binding(scope.run()),
                scope,
                this,
                new Handler(
                        new Route(type, priority),
                        (ignored, event) -> action.accept(type.cast(event)),
                        ignoreCancelled),
                false);
    }

    public void listen(EventScope scope, Object listener, boolean passive) {
        listen(binding(scope.run()), scope, listener, passive);
    }

    private void listen(
            ActiveMatchBinding binding, EventScope scope, Object listener, boolean passive) {
        Listener target = listener instanceof Listener l ? l : new Target(listener);
        for (Handler handler :
                definitions.computeIfAbsent(listener.getClass(), ScopedEventRouter::discover))
            add(binding, scope, target, handler, passive);
    }

    private void add(
            ActiveMatchBinding binding,
            EventScope scope,
            Listener listener,
            Handler handler,
            boolean passive) {
        var route = handler.route();
        subscribe(route);
        if (passive && route.type() != PlayerMoveEvent.class) protections.add(route);
        var registered =
                new RegisteredListener(
                        listener,
                        handler.executor(),
                        route.priority(),
                        plugin,
                        handler.ignoreCancelled());
        binding.handlers
                .computeIfAbsent(route, ignored -> new CopyOnWriteArrayList<>())
                .add(new Registration(scope, registered, passive));
    }

    public void remove(EventScope scope) {
        var area = scope.run().area();
        var binding = active.get(area);
        if (binding == null || binding.run != scope.run()) return;
        binding.handlers
                .values()
                .removeIf(
                        list -> {
                            list.removeIf(handler -> handler.scope == scope);
                            return list.isEmpty();
                        });
        if (binding.handlers.isEmpty()) unbind(area);
    }

    // EventExecutor requires a Bukkit Listener receiver. Compile a direct handle for plain objects.
    private static EventExecutor executor(
            Class<?> listener, java.lang.reflect.Method method, Class<? extends Event> type) {
        if (Listener.class.isAssignableFrom(listener)) return EventExecutor.create(method, type);
        try {
            var handle = java.lang.invoke.MethodHandles.lookup().unreflect(method);
            boolean shared = java.lang.reflect.Modifier.isStatic(method.getModifiers());
            return (target, event) -> {
                try {
                    if (shared) handle.invoke(event);
                    else handle.invoke(((Target) target).receiver, event);
                } catch (Throwable failure) {
                    throw new EventException(failure);
                }
            };
        } catch (IllegalAccessException error) {
            throw new IllegalStateException(error);
        }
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
                            executor(listener, method, type),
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

    public void unbind(ArenaSlot<?> area) {
        var binding = active.remove(area);
        if (binding == null) return;
        for (String world : binding.worlds) {
            var list = worlds.get(world);
            list.remove(binding);
            if (list.isEmpty()) worlds.remove(world, list);
        }
    }

    ArenaSlot<?> activeArea(UUID id) {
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
        Player actor = primary != null ? primary : secondary;
        if (actor != null) {
            var area = actors.activeMatchOf(actor.getUniqueId());
            if (area != null) deliver(active.get(area), route, event, false, primary, secondary);
            if (secondary != null && primary != null && protections.contains(route)) {
                var other = actors.activeMatchOf(secondary.getUniqueId());
                if (other != null && other != area)
                    deliver(active.get(other), route, event, true, primary, secondary);
            }
            return;
        }
        var world = EventActors.world(event);
        if (world == null) return;
        var bindings = worlds.get(world.getName());
        if (bindings != null)
            for (var binding : bindings) deliver(binding, route, event, false, null, null);
    }

    private void deliver(
            ActiveMatchBinding binding,
            Route route,
            Event event,
            boolean passiveOnly,
            Player primary,
            Player secondary) {
        if (binding == null) return;
        var handlers = binding.handlers.get(route);
        if (handlers == null) return;
        for (var registration : handlers) {
            if (registration.scope != null && !registration.scope.active()) continue;
            // An earlier handler can eliminate the actor without replacing the run.
            if (!registration.passive
                    && (passiveOnly
                            || !(event instanceof PlayerJoinEvent
                                            || event instanceof PlayerQuitEvent
                                            || event instanceof PlayerRespawnEvent)
                                    && (excluded(primary) || excluded(secondary)))) continue;
            var handler = registration.listener;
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
