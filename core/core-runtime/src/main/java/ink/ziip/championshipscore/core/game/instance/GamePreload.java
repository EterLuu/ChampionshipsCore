package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaChunkPreloader;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** Main-thread owner of the shared start barrier and each request's chunk tickets. */
public final class GamePreload {

    private static final String LOG_KEY =
            "logs.games.common.session.start-game-preparation-after-preload-1";
    private final SlotLifecycle<?> area;
    private volatile CompletableFuture<Void> gate;
    private volatile Request current;
    private Runnable withdrawal;

    private static final class Request {
        final Set<ArenaChunkPreloader.ChunkTicket> tickets = ConcurrentHashMap.newKeySet();
        CompletableFuture<Void> ready;
    }

    GamePreload(SlotLifecycle<?> area) {
        this.area = area;
    }

    public void coordinate(CompletableFuture<Void> gate) {
        this.gate = gate;
    }

    public boolean awaiting(CompletableFuture<Void> expected) {
        return gate == expected
                && !area.isDisposed()
                && area.getGameStageEnum() == GameStageEnum.LOADING;
    }

    public CompletableFuture<Void> readiness(Runnable withdrawn) {
        if (current == null) throw new IllegalStateException("No active preload");
        var ready = current.ready.copy();
        withdrawal =
                () -> {
                    withdrawn.run();
                    ready.complete(null);
                };
        return ready;
    }

    void withdraw() {
        var notify = withdrawal;
        withdrawal = null;
        if (notify != null) notify.run();
    }

    void begin() {
        release();
        var request = new Request();
        current = request;
        var barrier = gate;
        var run = area.currentRun();
        request.ready =
                area.worldReadiness()
                        .thenCompose(
                                ignored -> {
                                    if (current != request
                                            || !run.isCurrent()
                                            || area.getGameStageEnum() != GameStageEnum.LOADING)
                                        return CompletableFuture.failedFuture(
                                                new IllegalStateException("Expired world request"));
                                    area.worldsReady();
                                    return preloadChunks(request);
                                });
        var decision = barrier == null ? request.ready : barrier;
        decision.whenComplete(
                (unused, failure) -> {
                    if (current != request || area.isDisposed()) return;
                    area.scheduler.runTask(
                            area.plugin,
                            () -> {
                                if (current != request || gate != barrier || area.isDisposed())
                                    return;
                                gate = null;
                                withdrawal = null;
                                if (!area.plugin.isLoaded()
                                        || area.getGameStageEnum() != GameStageEnum.LOADING) {
                                    release();
                                    return;
                                }
                                if (failure != null) {
                                    area.failCurrentRun(failure);
                                    return;
                                }
                                if (!request.tickets.isEmpty())
                                    log(
                                            MessageConfig.logText(
                                                    "logs.games.common.session.start-game-preparation-after-preload-3",
                                                    request.tickets.size()));
                                try {
                                    area.prepareAfterPreload();
                                } catch (RuntimeException error) {
                                    area.failCurrentRun(error);
                                }
                            });
                });
    }

    private CompletableFuture<Void> preloadChunks(Request request) {
        var locations = new ArrayList<>(area.getStartPreloadLocations());
        var introduction = area.resolveIntroductionSpawnPoint();
        if (introduction != null) locations.add(introduction);
        if (!locations.isEmpty())
            log(
                    MessageConfig.logText(
                            "logs.games.common.session.start-game-preparation-after-preload-2",
                            locations.size()));
        return ArenaChunkPreloader.preload(
                area.plugin,
                locations,
                1,
                request.tickets,
                () ->
                        current == request
                                && !area.isDisposed()
                                && area.getGameStageEnum() == GameStageEnum.LOADING);
    }

    void close() {
        gate = null;
        withdrawal = null;
        release();
    }

    private void release() {
        var request = current;
        current = null;
        if (request == null) return;
        if (request.ready != null) request.ready.cancel(false);
        ArenaChunkPreloader.release(area.plugin, request.tickets);
    }

    private void log(String message) {
        area.logGame(Level.INFO, MessageConfig.logText(LOG_KEY), message);
    }
}
