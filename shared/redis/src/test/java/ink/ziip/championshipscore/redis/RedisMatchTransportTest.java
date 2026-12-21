package ink.ziip.championshipscore.redis;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.transport.DeliveryDisposition;
import ink.ziip.championshipscore.protocol.transport.MatchInboundMessage;

import io.lettuce.core.RedisClient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@EnabledIfSystemProperty(named = "test.redis.uri", matches = ".+")
@Timeout(20)
class RedisMatchTransportTest {
    @Test
    void lobbyReadinessIsScopedToOneWorkerAndExpiresBeforeLoginWouldRaceShutdown() {
        var uri = System.getProperty("test.redis.uri");
        String namespace = "cc-test:" + UUID.randomUUID();
        var first = new RedisTransportConfig(uri, namespace, "a", 100, Duration.ofSeconds(5));
        var other = new RedisTransportConfig(uri, namespace, "b", 100, Duration.ofSeconds(5));
        var probe = RedisClient.create(uri);
        try (var redis = probe.connect();
                var core = new RedisMatchTransport(first);
                var worker = new RedisMatchTransport(first);
                var foreign = new RedisMatchTransport(other)) {
            assertFalse(worker.lobbyReady().toCompletableFuture().join());
            core.advertiseLobby().toCompletableFuture().join();
            assertTrue(worker.lobbyReady().toCompletableFuture().join());
            assertFalse(foreign.lobbyReady().toCompletableFuture().join());
            assertTrue(redis.sync().pexpire(first.lobbyKey(), 500));
            assertFalse(worker.lobbyReady().toCompletableFuture().join());
            core.advertiseLobby().toCompletableFuture().join();
            assertTrue(worker.lobbyReady().toCompletableFuture().join());
            assertTrue(redis.sync().persist(first.lobbyKey()));
            assertFalse(worker.lobbyReady().toCompletableFuture().join());
            core.withdrawLobby().toCompletableFuture().join();
            assertEquals(0L, redis.sync().exists(first.lobbyKey()));
        } finally {
            probe.shutdown();
        }
    }

    @Test
    void blockedBingoCommandDoesNotDelayMineHuntOnSameWorker() throws Exception {
        var uri = System.getProperty("test.redis.uri");
        String namespace = "cc-test:" + UUID.randomUUID();
        var bingo = new RedisTransportConfig(uri, namespace, "world-1", 100, Duration.ofSeconds(5));
        var hunt = bingo.withSlot("minehunt");
        var config =
                new RedisConsumerConfig(
                        "group", "worker", 10, Duration.ofMillis(50), Duration.ofSeconds(10), 3);
        var blocked = new CompletableFuture<DeliveryDisposition>();
        var entered = new CompletableFuture<Void>();
        var observed = new CompletableFuture<MatchInboundMessage>();
        var probe = RedisClient.create(uri);
        try (var redis = probe.connect()) {
            try (var sender = new RedisMatchTransport(bingo);
                    var first =
                            new RedisMatchConsumer(
                                    bingo,
                                    config,
                                    bingo.commandStream(),
                                    delivery -> {
                                        entered.complete(null);
                                        return blocked;
                                    },
                                    entered::completeExceptionally);
                    var second =
                            new RedisMatchConsumer(
                                    hunt,
                                    config,
                                    hunt.commandStream(),
                                    delivery -> {
                                        observed.complete(delivery.payload());
                                        return CompletableFuture.completedFuture(
                                                DeliveryDisposition.ACK);
                                    },
                                    observed::completeExceptionally)) {
                first.start().toCompletableFuture().join();
                second.start().toCompletableFuture().join();
                try {
                    sender.publishCommand(
                                    MatchMessages.command(
                                            UUID.randomUUID(), 1, MatchCommandType.ABORT))
                            .toCompletableFuture()
                            .join();
                    entered.get(5, TimeUnit.SECONDS);
                    var command =
                            MatchMessages.command(UUID.randomUUID(), 1, MatchCommandType.PREPARE)
                                    .withSlot("minehunt");
                    sender.publishCommand(command).toCompletableFuture().join();
                    assertEquals(
                            new MatchInboundMessage.Command(command),
                            observed.get(5, TimeUnit.SECONDS));
                    assertFalse(blocked.isDone());
                } finally {
                    blocked.complete(DeliveryDisposition.ACK);
                }
            } finally {
                redis.sync()
                        .del(
                                bingo.commandStream(),
                                hunt.commandStream(),
                                bingo.commandStream() + ":dead",
                                hunt.commandStream() + ":dead");
            }
        } finally {
            probe.shutdown();
        }
    }
}
