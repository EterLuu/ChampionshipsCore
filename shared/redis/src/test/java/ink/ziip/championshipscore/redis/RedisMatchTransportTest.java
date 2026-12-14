package ink.ziip.championshipscore.redis;

import static org.junit.jupiter.api.Assertions.*;

import io.lettuce.core.RedisClient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.time.Duration;
import java.util.UUID;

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
}
