package ink.ziip.championshipscore.core.rank;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.database.rank.RankDao;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.rank.entry.GameStatusEntry;
import ink.ziip.championshipscore.core.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.core.util.concurrent.LifecycleTasks;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Serializes file staging, retries, SQL acknowledgements and undo on the ranking executor. */
final class ScoreJournal {
    private final PendingPointTransactionStore store;
    private final RankDao dao;
    private final LifecycleTasks tasks;
    private final Runnable changed;
    private final java.util.logging.Logger logger;

    ScoreJournal(
            PendingPointTransactionStore store,
            RankDao dao,
            LifecycleTasks tasks,
            Runnable changed,
            java.util.logging.Logger logger) {
        this.store = store;
        this.dao = dao;
        this.tasks = tasks;
        this.changed = changed;
        this.logger = logger;
    }

    void recover() {
        int count = store.load().size();
        if (count == 0) return;
        logger.info(
                LogText.formatModuleLog(
                        "Rank",
                        MessageConfig.logText("logs.server.pending-points.recovery-tag"),
                        MessageConfig.logText("logs.server.pending-points.recovered", count)));
        tasks.submit(this::retry)
                .whenComplete(
                        (ignored, error) -> {
                            if (error != null) report(error);
                        });
    }

    /** Acknowledgement releases the arena. SQL retries keep the same frozen transaction IDs. */
    CompletionStage<Boolean> append(List<PlayerPointEntry> entries) {
        if (entries.isEmpty()) return CompletableFuture.completedFuture(true);
        var token = tasks.token();
        CompletableFuture<Boolean> durable = token.future();
        token.submit(
                        () -> {
                            // stageAll keeps the original rows by transaction ID even on a failed
                            // save.
                            if (!store.stageAll(entries) && !store.stageAll(entries)) {
                                logger.severe(
                                        LogText.formatModuleLog(
                                                "Rank",
                                                MessageConfig.logText(
                                                        "logs.server.pending-points.recovery-tag"),
                                                MessageConfig.logText(
                                                        "logs.server.pending-points.retry-in-memory",
                                                        entries.size())));
                                durable.complete(false);
                                return;
                            }
                            token.check();
                            durable.complete(true);
                            retry();
                        })
                .whenComplete(
                        (ignored, error) -> {
                            if (error != null && !durable.completeExceptionally(error))
                                report(error);
                        });
        return durable;
    }

    private void report(Throwable error) {
        if (!(error instanceof java.util.concurrent.CancellationException))
            logger.log(
                    java.util.logging.Level.SEVERE,
                    "Score commit failed, retaining journal for retry",
                    error);
    }

    boolean hasPending() {
        return store.hasPending();
    }

    void retry() {
        commit(store.snapshotForRetry());
    }

    private void commit(List<PlayerPointEntry> entries) {
        if (entries.isEmpty()) return;
        tasks.token().check();
        if (!dao.addPlayerPoints(entries)) return;
        acknowledge(entries);
        changed.run();
    }

    private void acknowledge(List<PlayerPointEntry> entries) {
        tasks.token().check();
        store.completeAll(entries.stream().map(PlayerPointEntry::getTransactionId).toList());
    }

    void flush() {
        commit(store.verifiedSnapshot());
        if (!store.verifiedSnapshot().isEmpty())
            throw new IllegalStateException(
                    "Pending score transactions have not been acknowledged");
    }

    void undo(GameStatusEntry target) {
        var pending = store.pendingForUndo(target);
        tasks.token().check();
        dao.undoGame(target, pending);
        acknowledge(pending);
    }

    Runnable renameArea(GameTypeEnum game, String oldArea, String newArea) {
        return store.renameWithRollback(game, oldArea, newArea);
    }
}
