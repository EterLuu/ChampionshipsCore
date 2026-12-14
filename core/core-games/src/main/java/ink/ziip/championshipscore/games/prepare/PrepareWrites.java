package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;

import org.jetbrains.annotations.Nullable;

import java.util.IdentityHashMap;
import java.util.Map;

/** One physical write per map. The map owns the result even if its editor has disconnected. */
final class PrepareWrites {
    enum Kind {
        DRAFT,
        PUBLISH
    }

    enum Result {
        SAVED,
        SUPERSEDED,
        FAILED
    }

    record Request(BaseGameConfig config, Kind kind, long editVersion) {}

    private final Map<BaseGameConfig, Request> writes = new IdentityHashMap<>();

    boolean busy(BaseGameConfig config) {
        return writes.containsKey(config);
    }

    boolean active() {
        return !writes.isEmpty();
    }

    @Nullable
    Request begin(BaseGameConfig config, Kind kind) {
        if (busy(config)) return null;
        // Persist the dirty state before changing the physical snapshot, even on a republish.
        if (!config.markPrepareDirty()) return null;
        Request request = new Request(config, kind, config.getPrepareEditVersion());
        writes.put(config, request);
        return request;
    }

    Result complete(Request request, boolean saved) {
        var config = request.config();
        if (writes.get(config) != request) return Result.SUPERSEDED;
        writes.remove(config);
        if (!saved) return Result.FAILED;
        if (config.getPrepareEditVersion() != request.editVersion()) return Result.SUPERSEDED;
        if (request.kind() == Kind.PUBLISH
                && config.getEditorRoot() == null
                && !config.markPreparePublished()) return Result.FAILED;
        return Result.SAVED;
    }

    void cancel(BaseGameConfig config) {
        writes.remove(config);
    }

    void cancelAll() {
        writes.clear();
    }
}
