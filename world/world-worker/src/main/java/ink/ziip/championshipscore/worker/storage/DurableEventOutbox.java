package ink.ziip.championshipscore.worker.storage;

import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.transport.DeliveryReceipt;
import ink.ziip.championshipscore.protocol.transport.MatchEventPublisher;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * File-backed worker outbox: an event is durable before Redis publication and deleted after XADD.
 */
public final class DurableEventOutbox implements MatchEventPublisher {
    private static final Logger LOG = Logger.getLogger(DurableEventOutbox.class.getName());
    private final Set<Path> acknowledgedFiles = new HashSet<>();
    private final MatchEventPublisher delegate;
    private final Path directory;
    private final BinaryProtocolCodec codec = new BinaryProtocolCodec();
    private static final int MAX_STAGE_RETRIES = 4;

    private record Stream(UUID matchId, long epoch) {}

    private final class Queue {
        CompletableFuture<Void> staged = snapshot;
        CompletableFuture<Void> published = replayed;
    }

    private final Map<Stream, Queue> queues = new HashMap<>();
    private final Set<CompletableFuture<?>> pending = new HashSet<>();
    private final Consumer<MatchEvent> stagingFailed;
    private final WorkerMatchJournal journal;
    private boolean accepting = true;
    private CompletableFuture<Void> snapshot = CompletableFuture.completedFuture(null);
    private CompletableFuture<Void> replayed = CompletableFuture.completedFuture(null);
    private final AtomicBoolean closed = new AtomicBoolean();

    public DurableEventOutbox(MatchEventPublisher delegate, Path directory) {
        this(delegate, directory, event -> {});
    }

    DurableEventOutbox(
            MatchEventPublisher delegate, Path directory, Consumer<MatchEvent> stagingFailed) {
        this(delegate, directory, stagingFailed, null);
    }

    public DurableEventOutbox(
            MatchEventPublisher delegate,
            Path directory,
            Consumer<MatchEvent> stagingFailed,
            WorkerMatchJournal journal) {
        this.journal = journal;
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.stagingFailed = Objects.requireNonNull(stagingFailed, "stagingFailed");
    }

    public void initialize() throws IOException {
        Files.createDirectories(directory);
        recoverTemporaryFiles();
    }

    public synchronized CompletionStage<Integer> replay() {
        if (!accepting || !queues.isEmpty())
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Replay requires an idle outbox"));
        var captured = replayed.thenApplyAsync(ignored -> readPending());
        // Live writes may resume as soon as the snapshot is captured. Publication waits for replay.
        snapshot = captured.thenApply(ignored -> null);
        var result =
                captured.thenCompose(
                        events -> {
                            CompletionStage<Integer> chain = CompletableFuture.completedFuture(0);
                            for (MatchEvent event : events) {
                                chain =
                                        chain.thenCompose(
                                                count ->
                                                        publishWithRetry(event)
                                                                .thenApply(receipt -> count + 1));
                            }
                            return chain;
                        });
        replayed = result.thenApply(ignored -> null);
        return track(result);
    }

    private List<MatchEvent> readPending() {
        try (var files = Files.list(directory)) {
            var paths =
                    files.filter(path -> path.getFileName().toString().endsWith(".event"))
                            .sorted()
                            .toList();
            List<MatchEvent> events = new ArrayList<>(paths.size());
            // Keep the arrival slots of independent matches, but respect a match's protocol order
            // even when its wall clock moved backwards before shutdown.
            var order =
                    Comparator.comparingLong(MatchEvent::epoch).thenComparingLong(MatchEvent::seq);
            Map<UUID, PriorityQueue<MatchEvent>> byMatch = new HashMap<>();
            for (Path path : paths) {
                MatchEvent event = codec.decodeEvent(Files.readAllBytes(path));
                events.add(event);
                byMatch.computeIfAbsent(event.matchId(), ignored -> new PriorityQueue<>(order))
                        .add(event);
            }
            events.replaceAll(event -> byMatch.get(event.matchId()).remove());
            if (journal != null) for (var event : events) journal.checkpoint(event);
            return events;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    @Override
    public synchronized CompletionStage<DeliveryReceipt> publishEvent(MatchEvent event) {
        if (!accepting || closed.get())
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Event outbox is closed"));
        // A blocked XADD must not prevent later writes. A failed write *must* stop both
        // chains for this match and epoch, including any events submitted after the failure.
        var key = new Stream(event.matchId(), event.epoch());
        var queue = queues.computeIfAbsent(key, ignored -> new Queue());
        var previous = queue.published;
        queue.staged = queue.staged.thenComposeAsync(ignored -> stageWithRetry(event, 0));
        var publication =
                queue.staged
                        .thenCompose(ignored -> previous)
                        .thenCompose(ignored -> publishWithRetry(event));
        var tail = publication.thenAccept(ignored -> {});
        queue.published = tail;
        tail.thenRun(
                () -> {
                    synchronized (this) {
                        if (queue.published == tail) queues.remove(key, queue);
                    }
                });
        return track(publication);
    }

    // No release may pass an earlier event missing from the durable stream.
    public synchronized CompletionStage<Void> staged(UUID matchId, long epoch) {
        if (!accepting)
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Event outbox is closed"));
        var queue = queues.get(new Stream(matchId, epoch));
        return queue == null
                ? CompletableFuture.completedFuture(null)
                : queue.staged.minimalCompletionStage();
    }

    private <T> CompletionStage<T> track(CompletableFuture<T> result) {
        pending.add(result);
        result.whenComplete(
                (ignored, error) -> {
                    synchronized (this) {
                        pending.remove(result);
                    }
                });
        return result.minimalCompletionStage();
    }

    private CompletionStage<Void> stageWithRetry(MatchEvent event, int retries) {
        if (closed.get())
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Event outbox is closed"));
        try {
            stage(event);
            return CompletableFuture.completedFuture(null);
        } catch (RuntimeException failure) {
            if (closed.get()) return CompletableFuture.failedFuture(failure);
            if (failure instanceof UncheckedIOException && retries < MAX_STAGE_RETRIES) {
                if (retries == 0)
                    LOG.log(
                            Level.WARNING,
                            "Retrying Worker event staging " + event.messageId(),
                            failure);
                return CompletableFuture.completedFuture(null)
                        .thenComposeAsync(
                                ignored -> stageWithRetry(event, retries + 1),
                                CompletableFuture.delayedExecutor(
                                        100L << retries, TimeUnit.MILLISECONDS));
            }
            if (retries <= MAX_STAGE_RETRIES)
                LOG.log(
                        Level.SEVERE,
                        "Stopping Bingo match "
                                + event.matchId()
                                + " epoch="
                                + event.epoch()
                                + " after staging failure at seq="
                                + event.seq()
                                + " message="
                                + event.messageId(),
                        failure);
            if (retries == MAX_STAGE_RETRIES || !(failure instanceof UncheckedIOException))
                try {
                    stagingFailed.accept(event);
                } catch (RuntimeException notifyFailure) {
                    LOG.log(Level.WARNING, "Unable to signal staging failure", notifyFailure);
                }
            if (!(failure instanceof UncheckedIOException))
                return CompletableFuture.failedFuture(failure);
            // Keep the missing sequence at the head even after abort was requested. Recovery
            // must durably stage it before ABORTED and RELEASED can pass the journal barrier.
            return CompletableFuture.completedFuture(null)
                    .thenComposeAsync(
                            ignored -> stageWithRetry(event, MAX_STAGE_RETRIES + 1),
                            CompletableFuture.delayedExecutor(5, TimeUnit.SECONDS));
        }
    }

    private CompletionStage<DeliveryReceipt> publishWithRetry(MatchEvent event) {
        CompletableFuture<DeliveryReceipt> result = new CompletableFuture<>();
        attempt(event, result, 0);
        return result;
    }

    private static long retryDelayMillis(int failures) {
        long ceiling = Math.min(60_000L, 1000L << Math.min(failures, 6));
        return ThreadLocalRandom.current().nextLong(ceiling / 2, ceiling + 1);
    }

    private void attempt(
            MatchEvent event, CompletableFuture<DeliveryReceipt> result, int failures) {
        if (closed.get()) {
            result.completeExceptionally(new IllegalStateException("Event outbox is closed"));
            return;
        }
        CompletionStage<DeliveryReceipt> publication;
        try {
            publication = delegate.publishEvent(event);
        } catch (RuntimeException failure) {
            publication = CompletableFuture.failedFuture(failure);
        }
        publication.whenCompleteAsync(
                (receipt, failure) -> {
                    if (failure == null) {
                        acknowledge(path(event));
                        result.complete(receipt);
                    } else if (closed.get()) {
                        result.completeExceptionally(failure);
                    } else {
                        if (failures == 0 || failures % 10 == 0)
                            LOG.log(
                                    Level.WARNING,
                                    "Retrying Worker event " + event.messageId(),
                                    failure);
                        CompletableFuture.delayedExecutor(
                                        retryDelayMillis(failures), TimeUnit.MILLISECONDS)
                                .execute(() -> attempt(event, result, failures + 1));
                    }
                });
    }

    private synchronized void acknowledge(Path file) {
        if (closed.get()) return;
        try {
            Files.deleteIfExists(file);
        } catch (IOException failure) {
            boolean startCleanup = acknowledgedFiles.isEmpty();
            acknowledgedFiles.add(file);
            if (startCleanup) {
                LOG.log(
                        Level.WARNING,
                        "Published Worker event awaiting local cleanup: " + file,
                        failure);
                scheduleCleanup(0);
            }
        }
    }

    private void scheduleCleanup(int failures) {
        CompletableFuture.delayedExecutor(retryDelayMillis(failures), TimeUnit.MILLISECONDS)
                .execute(() -> retryCleanup(failures + 1));
    }

    private synchronized void retryCleanup(int failures) {
        if (closed.get()) return;
        IOException lastFailure = null;
        for (var it = acknowledgedFiles.iterator(); it.hasNext(); ) {
            try {
                Files.deleteIfExists(it.next());
                it.remove();
            } catch (IOException failure) {
                lastFailure = failure;
            }
        }
        if (!acknowledgedFiles.isEmpty()) {
            if (failures % 10 == 0)
                LOG.log(
                        Level.WARNING,
                        "Worker outbox cleanup pending for " + acknowledgedFiles.size() + " files",
                        lastFailure);
            scheduleCleanup(failures);
        }
    }

    private void stage(MatchEvent event) {
        try {
            Files.createDirectories(directory);
            Path target = path(event);
            if (!Files.isRegularFile(target)) {
                Path temporary = temporaryPath(event);
                Files.write(
                        temporary,
                        codec.encodeEvent(event),
                        StandardOpenOption.CREATE,
                        StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE,
                        StandardOpenOption.SYNC);
                commitTemporaryFile(temporary, target);
            }
            if (journal != null) journal.checkpoint(event);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private Path path(MatchEvent event) {
        return directory.resolve(
                String.format(
                        "%020d-%020d-%s.event",
                        event.createdAtEpochMilli(), event.seq(), event.messageId()));
    }

    private Path temporaryPath(MatchEvent event) {
        return directory.resolve(event.messageId() + ".tmp");
    }

    private void recoverTemporaryFiles() throws IOException {
        try (var files = Files.list(directory)) {
            for (Path temporary :
                    files.filter(path -> path.getFileName().toString().endsWith(".tmp")).toList()) {
                byte[] staged = Files.readAllBytes(temporary);
                MatchEvent event;
                try {
                    event = codec.decodeEvent(staged);
                } catch (IllegalArgumentException malformed) {
                    Path quarantine =
                            temporary.resolveSibling(
                                    temporary.getFileName() + "." + UUID.randomUUID() + ".corrupt");
                    Files.move(temporary, quarantine);
                    LOG.log(
                            Level.WARNING,
                            "Quarantined incomplete Worker outbox file " + quarantine,
                            malformed);
                    continue;
                }
                Path target = path(event);
                if (Files.exists(target)) {
                    Files.delete(temporary);
                    continue;
                }
                commitTemporaryFile(temporary, target);
            }
        }
    }

    private static void commitTemporaryFile(Path temporary, Path target) throws IOException {
        try {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public void closeGracefully(Duration timeout) {
        CompletionStage<Void> tail;
        synchronized (this) {
            accepting = false;
            tail = CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new));
        }
        try {
            tail.toCompletableFuture().get(Math.max(1L, timeout.toMillis()), TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeoutFailure) {
            // Files already staged remain available for replay on the next worker start.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException ignored) {
            // A failed publication remains staged and is replayed on the next start.
        } finally {
            close();
        }
    }

    @Override
    public void close() {
        List<CompletableFuture<?>> unfinished;
        synchronized (this) {
            if (!closed.compareAndSet(false, true)) return;
            accepting = false;
            acknowledgedFiles.clear();
            queues.clear();
            unfinished = List.copyOf(pending);
        }
        for (var result : unfinished)
            result.completeExceptionally(new IllegalStateException("Event outbox is closed"));
        delegate.close();
    }
}
