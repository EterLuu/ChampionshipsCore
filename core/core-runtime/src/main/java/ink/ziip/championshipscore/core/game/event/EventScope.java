package ink.ziip.championshipscore.core.game.event;

import ink.ziip.championshipscore.core.game.instance.GameRun;
import ink.ziip.championshipscore.core.game.manager.ScopedEventRouter;

import org.bukkit.event.*;
import org.bukkit.event.player.PlayerMoveEvent;

import java.util.*;
import java.util.function.Consumer;

/**
 * Server-thread registration lifetime. Parent invalidation is visible even inside a dispatch
 * snapshot.
 */
public final class EventScope implements AutoCloseable {
    private final ScopedEventRouter router;
    private final GameRun run;
    private final EventScope parent;
    private final Set<EventScope> children = new HashSet<>();
    private volatile boolean closed;

    public EventScope(ScopedEventRouter router, GameRun run) {
        this(router, run, null);
    }

    private EventScope(ScopedEventRouter router, GameRun run, EventScope parent) {
        this.router = Objects.requireNonNull(router);
        this.run = Objects.requireNonNull(run);
        this.parent = parent;
    }

    public GameRun run() {
        return run;
    }

    public boolean active() {
        return !closed && run.isCurrent() && (parent == null || parent.active());
    }

    private void checkOpen() {
        if (!active()) throw new IllegalStateException("Expired event scope");
    }

    public <E extends Event> EventScope on(Class<E> type, Consumer<E> handler) {
        return on(type, EventPriority.NORMAL, false, handler);
    }

    public <E extends Event> EventScope on(
            Class<E> type, EventPriority priority, boolean ignoreCancelled, Consumer<E> handler) {
        checkOpen();
        router.register(this, type, priority, ignoreCancelled, handler);
        return this;
    }

    /** Keep rotations out of course triggers and boundary checks. */
    public EventScope onMove(EventPriority priority, Consumer<PlayerMoveEvent> handler) {
        return on(
                PlayerMoveEvent.class,
                priority,
                false,
                event -> {
                    if (event.getTo() != null && event.hasChangedPosition()) handler.accept(event);
                });
    }

    public EventScope listen(Object listener) {
        checkOpen();
        router.listen(this, listener, false);
        return this;
    }

    /**
     * Passive handlers may protect managed spectators. Held actions stay blocked between bindings.
     */
    public EventScope protect(Listener listener) {
        checkOpen();
        router.listen(this, listener, true);
        return this;
    }

    public EventScope childScope() {
        checkOpen();
        var child = new EventScope(router, run, this);
        children.add(child);
        return child;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (parent != null) parent.children.remove(this);
        for (var child : List.copyOf(children)) child.close();
        router.remove(this);
    }
}
