package ink.ziip.championshipscore.core.game.framework;

import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;

import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.function.BiPredicate;

/** Single-owner state machine. Schedule guarded work on the same thread as transitions. */
public final class PhaseGraph<P extends Enum<P>> {
    private final Map<P, Phase> phases = new LinkedHashMap<>();
    private final List<MechanicTrait<P>> traits = new ArrayList<>();
    private final Deque<Runnable> cleanup = new ArrayDeque<>();
    private final BiPredicate<P, P> allows;
    private long generation;
    private P current;
    private boolean disposed, exiting;

    private record Phase(Runnable enter, Runnable tick, Runnable exit) {}

    public PhaseGraph() {
        this((from, to) -> true);
    }

    public PhaseGraph(BiPredicate<P, P> allows) {
        this.allows = Objects.requireNonNull(allows);
    }

    public PhaseGraph<P> phase(P key, Runnable onEnter, Runnable onTick, Runnable onExit) {
        configure();
        if (phases.putIfAbsent(
                        Objects.requireNonNull(key),
                        new Phase(
                                Objects.requireNonNull(onEnter),
                                Objects.requireNonNull(onTick),
                                Objects.requireNonNull(onExit)))
                != null) throw new IllegalArgumentException("Duplicate phase " + key.name());
        return this;
    }

    public PhaseGraph<P> attach(MechanicTrait<P> trait) {
        configure();
        trait.onAttach(this);
        traits.add(trait);
        return this;
    }

    private void configure() {
        if (current != null || disposed || exiting)
            throw new IllegalStateException("Cannot configure active graph");
    }

    public P current() {
        return current;
    }

    public long generation() {
        return generation;
    }

    public void next() {
        var order = List.copyOf(phases.keySet());
        int index = current == null ? 0 : order.indexOf(current) + 1;
        if (index >= order.size()) throw new IllegalStateException("No next phase");
        transitionTo(order.get(index));
    }

    public void transitionTo(P next) {
        if (disposed || exiting) throw new IllegalStateException("Inactive graph");
        var phase = phases.get(next);
        if (phase == null || current != null && !allows.test(current, next))
            throw new IllegalArgumentException("Invalid transition to " + next);
        leave();
        current = next;
        long token = generation;
        try {
            for (var trait : traits) {
                trait.onPhaseEnter(next);
                if (token != generation) return;
            }
            phase.enter.run();
        } catch (RuntimeException | Error failure) {
            if (token == generation)
                try {
                    leave();
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            throw failure;
        }
    }

    public void tick() {
        requireActive();
        phases.get(current).tick.run();
    }

    public Runnable guard(Runnable action) {
        requireActive();
        long token = generation;
        return () -> {
            if (token == generation && current != null && !disposed) action.run();
        };
    }

    public void onCleanup(Runnable action) {
        requireActive();
        cleanup.push(action);
    }

    /** Repeating work for a phase outside a match, such as mounting a teaching world. */
    public BukkitTask repeat(
            org.bukkit.plugin.Plugin plugin, Runnable action, long delay, long period) {
        return track(
                plugin.getServer()
                        .getScheduler()
                        .runTaskTimer(plugin, guard(action), delay, period));
    }

    public BukkitTask track(BukkitTask task) {
        if (current == null || disposed || exiting) {
            task.cancel();
            throw new IllegalStateException("No active phase");
        }
        onCleanup(task::cancel);
        return task;
    }

    private void requireActive() {
        if (current == null || disposed || exiting)
            throw new IllegalStateException("No active phase");
    }

    private void leave() {
        if (exiting) throw new IllegalStateException("Reentrant phase exit");
        generation++;
        P previous = current;
        current = null;
        if (previous == null) return;
        exiting = true;
        try {
            List<Runnable> releases = new ArrayList<>();
            releases.add(phases.get(previous).exit);
            for (var trait : traits.reversed()) releases.add(() -> trait.onPhaseExit(previous));
            releases.addAll(cleanup);
            cleanup.clear();
            ResourceCleanup.run(releases.toArray(Runnable[]::new));
        } finally {
            exiting = false;
        }
    }

    public void reset() {
        if (!disposed) finish(false);
    }

    public void dispose() {
        if (!disposed) finish(true);
    }

    private void finish(boolean permanent) {
        if (exiting) throw new IllegalStateException("Reentrant phase exit");
        disposed = permanent;
        List<Runnable> releases = new ArrayList<>();
        releases.add(this::leave);
        for (var trait : traits.reversed())
            releases.add(permanent ? trait::onDispose : trait::onReset);
        ResourceCleanup.run(releases.toArray(Runnable[]::new));
    }
}
