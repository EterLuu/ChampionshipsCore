package ink.ziip.championshipscore.redis;

import ink.ziip.championshipscore.protocol.transport.DeliveryDisposition;
import ink.ziip.championshipscore.protocol.transport.DeliveryHandler;
import ink.ziip.championshipscore.protocol.transport.InboundDelivery;

import io.lettuce.core.Consumer;
import io.lettuce.core.Limit;
import io.lettuce.core.Range;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.XAddArgs;
import io.lettuce.core.XGroupCreateArgs;
import io.lettuce.core.XReadArgs;
import io.lettuce.core.api.async.RedisAsyncCommands;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * At-least-once Redis Streams consumer. Deliveries are processed serially per consumer so match
 * event order is preserved. Handler failure or RETRY leaves the entry pending and suspends the
 * batch tail until the head is acknowledged or dead-lettered. After restart the oldest pending
 * entry is reclaimed before reading new entries.
 */
abstract class RedisConsumerLoop<T> implements AutoCloseable {
    private final long maxStreamLength;
    private final String groupStartOffset;
    private final RedisConsumerConfig consumerConfig;
    private final String stream;
    private final String deadLetterStream;
    private final DeliveryHandler<T> handler;
    private final java.util.function.Consumer<Throwable> errorHandler;
    private final Function<Map<String, String>, T> decode;
    private final RedisConnections connections;
    private final RedisAsyncCommands<String, String> reads;
    private final RedisAsyncCommands<String, String> control;
    private final Consumer<String> consumer;
    private CompletableFuture<Void> startup;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicInteger consecutiveFailures = new AtomicInteger();

    RedisConsumerLoop(
            String uri,
            Duration commandTimeout,
            long maxStreamLength,
            String groupStartOffset,
            Function<Map<String, String>, T> decode,
            RedisConsumerConfig consumerConfig,
            String stream,
            DeliveryHandler<T> handler,
            java.util.function.Consumer<Throwable> errorHandler) {
        this.maxStreamLength = maxStreamLength;
        this.groupStartOffset = requireText(groupStartOffset, "groupStartOffset");
        this.decode = decode;
        this.consumerConfig = Objects.requireNonNull(consumerConfig, "consumerConfig");
        this.stream = requireText(stream, "stream");
        this.deadLetterStream = stream + ":dead";
        this.handler = Objects.requireNonNull(handler, "handler");
        this.errorHandler = Objects.requireNonNull(errorHandler, "errorHandler");
        var endpoint = io.lettuce.core.RedisURI.create(uri);
        endpoint.setTimeout(commandTimeout);
        this.connections = new RedisConnections(endpoint);
        this.reads = connections.open(readTimeout(consumerConfig.blockTimeout(), commandTimeout));
        this.control = connections.open(commandTimeout);
        this.consumer = Consumer.from(consumerConfig.group(), consumerConfig.consumer());
    }

    public final synchronized CompletionStage<Void> start() {
        if (closed.get())
            return CompletableFuture.failedFuture(new IllegalStateException("Consumer is closed"));
        if (startup == null || startup.isCompletedExceptionally()) {
            startup = ensureGroup().thenRun(this::reclaimThenRead).toCompletableFuture();
        }
        return startup.minimalCompletionStage();
    }

    private void reclaimThenRead() {
        if (!running()) return;
        // A new read must never pass an older pending entry, even after a process restart.
        // Claim only the head so retries do not exhaust the delivery budget of the tail.
        submit(
                        () ->
                                control.xpending(
                                        stream,
                                        consumerConfig.group(),
                                        Range.unbounded(),
                                        Limit.from(1)))
                .whenComplete(
                        (entries, error) -> {
                            if (!running()) return;
                            if (error != null) {
                                recover(error, this::reclaimThenRead);
                                return;
                            }
                            if (entries.isEmpty()) {
                                readNew();
                                return;
                            }
                            var head = entries.getFirst();
                            long idle = consumerConfig.reclaimIdle().toMillis();
                            long wait = idle - head.getMsSinceLastDelivery();
                            if (wait > 0) {
                                CompletableFuture.delayedExecutor(wait, TimeUnit.MILLISECONDS)
                                        .execute(this::reclaimThenRead);
                                return;
                            }
                            submit(() -> control.xclaim(stream, consumer, idle, head.getId()))
                                    .thenCompose(messages -> processSerially(messages, true))
                                    .whenComplete(this::afterBatch);
                        });
    }

    private void afterBatch(Void ignored, Throwable error) {
        if (error != null && !(unwrap(error) instanceof RetryPending)) {
            recover(error, this::reclaimThenRead);
            return;
        }
        resetFailures();
        reclaimThenRead();
    }

    private static final class RetryPending extends RuntimeException {}

    private CompletionStage<Void> retryPending(StreamMessage<String, String> message) {
        // Keep the batch tail untouched. Reclaiming the whole batch would charge every
        // later entry a delivery attempt before its handler had ever run.
        long idle = consumerConfig.reclaimIdle().toMillis();
        return CompletableFuture.completedFuture(null)
                .thenComposeAsync(
                        ignored -> {
                            if (!running()) return CompletableFuture.completedFuture(null);
                            return submit(
                                            () ->
                                                    control.xclaim(
                                                            stream,
                                                            consumer,
                                                            idle,
                                                            message.getId()))
                                    .thenCompose(
                                            claimed ->
                                                    claimed.isEmpty()
                                                            ? CompletableFuture.failedFuture(
                                                                    new RetryPending())
                                                            : processOne(claimed.getFirst(), true));
                        },
                        CompletableFuture.delayedExecutor(idle, TimeUnit.MILLISECONDS));
    }

    private void readNew() {
        if (!running()) return;
        XReadArgs args =
                new XReadArgs()
                        .count(consumerConfig.batchSize())
                        .block(consumerConfig.blockTimeout());
        submit(
                        () ->
                                reads.xreadgroup(
                                        consumer,
                                        args,
                                        streamOffsets(XReadArgs.StreamOffset.lastConsumed(stream))))
                .whenComplete(
                        (messages, error) -> {
                            if (!running()) return;
                            if (error != null) {
                                recover(error, this::reclaimThenRead);
                                return;
                            }
                            processSerially(messages, false).whenComplete(this::afterBatch);
                        });
    }

    private CompletionStage<Void> processSerially(
            List<StreamMessage<String, String>> messages, boolean reclaimed) {
        CompletionStage<Void> chain = CompletableFuture.completedFuture(null);
        if (messages == null) return chain;
        for (StreamMessage<String, String> message : messages) {
            chain = chain.thenCompose(ignored -> processOne(message, reclaimed));
        }
        return chain;
    }

    private CompletionStage<Void> processOne(
            StreamMessage<String, String> message, boolean reclaimed) {
        if (!running()) return CompletableFuture.completedFuture(null);
        Long count = message.getDeliveredCount();
        if (reclaimed && count == null) {
            // XCLAIM can omit the delivery count. Read this consumer's PEL entry only on retry.
            String id = message.getId();
            return control.xpending(stream, consumer, Range.create(id, id), Limit.from(1))
                    .thenCompose(
                            entries ->
                                    entries.isEmpty()
                                            ? CompletableFuture.completedFuture(null)
                                            : deliver(
                                                    message,
                                                    true,
                                                    entries.getFirst().getRedeliveryCount()));
        }
        return deliver(message, reclaimed || message.isClaimed(), count == null ? 1L : count);
    }

    private CompletionStage<Void> deliver(
            StreamMessage<String, String> message, boolean reclaimed, long deliveries) {
        if (!running()) return CompletableFuture.completedFuture(null);
        T payload;
        try {
            payload = decode.apply(message.getBody());
        } catch (RuntimeException malformed) {
            if (RedisFailureLog.transientFailure(malformed))
                return CompletableFuture.failedFuture(malformed);
            report(malformed);
            return deadLetter(message, "decode:" + concise(malformed))
                    .thenCompose(ignored -> acknowledge(message));
        }

        if (deliveries > consumerConfig.maxDeliveries()) {
            return deadLetter(message, "max-deliveries:" + deliveries)
                    .thenCompose(ignored -> acknowledge(message));
        }
        InboundDelivery<T> delivery =
                new InboundDelivery<>(
                        message.getStream(), message.getId(), deliveries, reclaimed, payload);
        CompletionStage<DeliveryDisposition> result;
        try {
            result = handler.handle(delivery);
        } catch (RuntimeException failure) {
            report(failure);
            return retryPending(message);
        }
        if (result == null) {
            report(new IllegalStateException("Delivery handler returned null stage"));
            return retryPending(message);
        }
        return result.handle(
                        (disposition, failure) -> {
                            if (failure != null) {
                                report(failure);
                                return DeliveryDisposition.RETRY;
                            }
                            return disposition == null ? DeliveryDisposition.RETRY : disposition;
                        })
                .thenCompose(
                        disposition ->
                                switch (disposition) {
                                    case ACK -> acknowledge(message);
                                    case RETRY -> retryPending(message);
                                    case DEAD_LETTER ->
                                            deadLetter(message, "handler-requested")
                                                    .thenCompose(ignored -> acknowledge(message));
                                });
    }

    private CompletionStage<Void> acknowledge(StreamMessage<String, String> message) {
        return control.xack(stream, consumerConfig.group(), message.getId())
                .handle(
                        (ignored, error) -> {
                            Throwable cause = unwrap(error);
                            if (cause == null) return CompletableFuture.<Void>completedFuture(null);
                            if (isNoGroup(cause)) return ensureGroup();
                            return CompletableFuture.<Void>failedFuture(cause);
                        })
                .thenCompose(stage -> stage);
    }

    private CompletionStage<Void> deadLetter(StreamMessage<String, String> message, String reason) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("sourceStream", stream);
        fields.put("sourceEntryId", message.getId());
        fields.put("consumerGroup", consumerConfig.group());
        fields.put("consumer", consumerConfig.consumer());
        fields.put("failedAt", Long.toString(Instant.now().toEpochMilli()));
        fields.put("reason", reason);
        message.getBody().forEach((key, value) -> fields.put("original." + key, value));
        XAddArgs args = new XAddArgs().maxlen(maxStreamLength).approximateTrimming();
        return control.xadd(deadLetterStream, args, fields).thenApply(ignored -> null);
    }

    private boolean running() {
        return !closed.get();
    }

    private CompletionStage<Void> ensureGroup() {
        return submit(
                        () ->
                                control.xgroupCreate(
                                        XReadArgs.StreamOffset.from(stream, groupStartOffset),
                                        consumerConfig.group(),
                                        new XGroupCreateArgs().mkstream(true)))
                .handle(
                        (ignored, error) -> {
                            Throwable cause = unwrap(error);
                            if (cause != null && !isBusyGroup(cause))
                                throw new CompletionException(cause);
                            return null;
                        });
    }

    private void recover(Throwable error, Runnable retry) {
        Throwable cause = unwrap(error);
        if (isNoGroup(cause)) {
            ensureGroup()
                    .whenComplete(
                            (ignored, recreationError) -> {
                                if (recreationError != null) {
                                    report(recreationError);
                                    retryLater(retry);
                                } else {
                                    resetFailures();
                                    retry.run();
                                }
                            });
            return;
        }
        report(cause);
        retryLater(retry);
    }

    private void retryLater(Runnable retry) {
        if (!running()) return;
        int failures = Math.min(consecutiveFailures.getAndIncrement(), 6);
        long delayMillis = retryDelay(failures);
        CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS)
                .execute(
                        () -> {
                            if (running()) retry.run();
                        });
    }

    private void resetFailures() {
        if (consecutiveFailures.getAndSet(0) > 0 && errorHandler instanceof RedisFailureLog log)
            log.recovered();
    }

    private void report(Throwable error) {
        Throwable cause = unwrap(error);
        if (cause != null && running()) errorHandler.accept(cause);
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) current = current.getCause();
        return current;
    }

    private static boolean isBusyGroup(Throwable error) {
        return error instanceof RedisCommandExecutionException
                && error.getMessage() != null
                && error.getMessage().contains("BUSYGROUP");
    }

    private static boolean isNoGroup(Throwable error) {
        return error instanceof RedisCommandExecutionException
                && error.getMessage() != null
                && error.getMessage().contains("NOGROUP");
    }

    private static String concise(Throwable error) {
        String message = error.getMessage();
        String text = error.getClass().getSimpleName() + (message == null ? "" : ":" + message);
        return text.length() <= 512 ? text : text.substring(0, 512);
    }

    @SafeVarargs
    private static <K> XReadArgs.StreamOffset<K>[] streamOffsets(
            XReadArgs.StreamOffset<K>... offsets) {
        return offsets;
    }

    private static String requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value;
    }

    @Override
    public final void close() {
        if (!closed.compareAndSet(false, true)) return;
        connections.close();
    }

    static long retryDelay(int failures) {
        long ceiling = Math.min(5000L, 100L << Math.min(failures, 6));
        return ThreadLocalRandom.current().nextLong(ceiling / 2, ceiling + 1);
    }

    static Duration readTimeout(Duration block, Duration command) {
        var total = block.plus(command);
        return total.compareTo(Duration.ofSeconds(10)) < 0 ? Duration.ofSeconds(10) : total;
    }

    /** Lettuce can reject synchronously while a disconnected connection is being closed. */
    static <V> CompletionStage<V> submit(Supplier<CompletionStage<V>> command) {
        try {
            return command.get();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }
}
