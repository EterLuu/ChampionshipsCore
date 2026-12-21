package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.protocol.GameType;

import java.util.*;

/** Shared by every slot in a single worker. Registration precedes listener and consumer startup. */
public final class WorkerSlotDirectory {
    private final Map<GameType, WorkerMatchRegistry> slots = new EnumMap<>(GameType.class);
    private final WorkerMatchIndex index = new WorkerMatchIndex();

    WorkerMatchIndex register(GameType type, WorkerMatchRegistry registry) {
        if (slots.putIfAbsent(type, Objects.requireNonNull(registry)) != null)
            throw new IllegalStateException("Duplicate slot " + type);
        return index;
    }

    WorkerMatchRegistry slot(String name) {
        return slots.entrySet().stream()
                .filter(e -> e.getKey().slotId().equals(name))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    List<WorkerMatchRegistry> live() {
        return slots.values().stream()
                .filter(
                        registry -> {
                            var match = registry.activeSession();
                            return match != null && !match.state().terminal();
                        })
                .toList();
    }

    /** The shared listeners resolve ownership through the process-wide index. */
    public WorkerMatchRegistry dispatcher() {
        return slots.values().stream().findFirst().orElseThrow();
    }
}
