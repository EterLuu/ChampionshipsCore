package ink.ziip.championshipscore;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/** Single-use graph driven on the server thread. Only activated nodes own cleanup. */
final class LifecycleGraph implements AutoCloseable {
    private record Node(Runnable start, Runnable stop, List<Class<?>> dependencies) {}

    private final Map<Class<?>, Node> nodes = new LinkedHashMap<>();
    private final Deque<Class<?>> started = new ArrayDeque<>();
    private final List<Runnable> beforeShutdown = new ArrayList<>();
    private final BiConsumer<String, Throwable> onFailure;
    private boolean closed;

    LifecycleGraph(BiConsumer<String, Throwable> onFailure) {
        this.onFailure = onFailure;
    }

    void register(Class<?> key, Runnable start, Runnable stop, Class<?>... dependencies) {
        if (closed || nodes.putIfAbsent(key, new Node(start, stop, List.of(dependencies))) != null)
            throw new IllegalStateException("Cannot register " + key.getName());
    }

    void beforeShutdown(Runnable action) {
        if (closed) throw new IllegalStateException("Already closed");
        beforeShutdown.add(action);
    }

    List<Class<?>> activationOrder(Class<?> key) {
        if (closed) throw new IllegalStateException("Already closed");
        List<Class<?>> order = new ArrayList<>();
        visit(key, new HashSet<>(), order);
        return List.copyOf(order);
    }

    void start(Class<?> key) {
        for (var type : activationOrder(key)) {
            if (closed) throw new IllegalStateException("Disabled during startup");
            // A partially completed start may already have registered resources.
            started.push(type);
            nodes.get(type).start.run();
        }
    }

    private void visit(Class<?> key, Set<Class<?>> visiting, List<Class<?>> order) {
        if (started.contains(key) || order.contains(key)) return;
        Node node = nodes.get(key);
        if (node == null) throw new IllegalStateException("Missing dependency " + key.getName());
        if (!visiting.add(key))
            throw new IllegalStateException("Lifecycle cycle at " + key.getName());
        for (var dependency : node.dependencies) visit(dependency, visiting, order);
        visiting.remove(key);
        order.add(key);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        for (var action : beforeShutdown) clean("pre-shutdown", action);
        while (!started.isEmpty()) {
            var type = started.pop();
            clean(type.getSimpleName(), nodes.get(type).stop);
        }
    }

    private void clean(String stage, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | Error failure) {
            onFailure.accept(stage, failure);
        }
    }
}
