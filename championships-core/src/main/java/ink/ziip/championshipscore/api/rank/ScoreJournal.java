package ink.ziip.championshipscore.api.rank;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.entry.GameStatusEntry;
import ink.ziip.championshipscore.api.rank.entry.PlayerPointEntry;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.database.rank.RankDao;
import ink.ziip.championshipscore.logging.LogText;
import ink.ziip.championshipscore.util.concurrent.LifecycleTasks;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Serializes file staging, retries, SQL acknowledgements and undo on the ranking executor. */
final class ScoreJournal {
    private final PendingPointTransactionStore store;
    private final RankDao dao;
    private final LifecycleTasks tasks;
    private final Runnable changed;
    private final Set<CompletableFuture<Boolean>> awaitingDisk =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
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
                        MessageConfig.codeText("rank-manager.load-1"),
                        MessageConfig.codeText("rank-manager.load-2", count)));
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
                            if (!store.stageAll(entries)) {
                                logger.severe(
                                        LogText.formatModuleLog(
                                                "Rank",
                                                MessageConfig.codeText("rank-manager.load-1"),
                                                MessageConfig.codeText(
                                                        "rank-manager.add-player-points-batch-2",
                                                        entries.size())));
                                // stageAll retained the frozen rows. Reporting failure here would
                                // abort a round whose scores can still be paid on the next retry.
                                awaitingDisk.add(durable);
                                durable.whenComplete(
                                        (ignored, failure) -> awaitingDisk.remove(durable));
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

    void retry() {
        var rows = store.snapshotForRetry();
        if (!rows.isEmpty()) confirmStaged();
        commit(rows);
    }

    /** Each successful save atomically covers every batch waiting on the ranking executor. */
    private void confirmStaged() {
        tasks.token().check();
        for (var receipt : awaitingDisk) receipt.complete(true);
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
        var rows = store.verifiedSnapshot();
        confirmStaged();
        commit(rows);
        if (!store.verifiedSnapshot().isEmpty())
            throw new IllegalStateException(
                    "Pending score transactions have not been acknowledged");
    }

    void undo(GameStatusEntry target) {
        var pending = store.pendingForUndo(target);
        confirmStaged();
        dao.undoGame(target, pending);
        acknowledge(pending);
    }

    boolean renameArea(GameTypeEnum game, String oldArea, String newArea) {
        return store.renameArea(game, oldArea, newArea);
    }
}
