package ink.ziip.championshipscore.redis;

import ink.ziip.championshipscore.protocol.GameType;

import java.time.Duration;
import java.util.Objects;

public record RedisTransportConfig(
        String uri,
        String namespace,
        String workerId,
        long approximateMaxStreamLength,
        Duration commandTimeout,
        String slotId) {
    public RedisTransportConfig(
            String uri,
            String namespace,
            String workerId,
            long approximateMaxStreamLength,
            Duration commandTimeout) {
        this(
                uri,
                namespace,
                workerId,
                approximateMaxStreamLength,
                commandTimeout,
                GameType.BINGO.slotId());
    }

    public RedisTransportConfig withSlot(String slot) {
        if (slotId.equals(slot)) return this;
        return new RedisTransportConfig(
                uri, namespace, workerId, approximateMaxStreamLength, commandTimeout, slot);
    }

    public RedisTransportConfig {
        GameType.fromSlot(slotId);
        Objects.requireNonNull(uri, "uri");
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(workerId, "workerId");
        Objects.requireNonNull(commandTimeout, "commandTimeout");
        if (uri.isBlank() || namespace.isBlank() || workerId.isBlank()) {
            throw new IllegalArgumentException("uri, namespace and workerId must not be blank");
        }
        if (approximateMaxStreamLength < 1) {
            throw new IllegalArgumentException("approximateMaxStreamLength must be positive");
        }
        if (commandTimeout.isZero() || commandTimeout.isNegative()) {
            throw new IllegalArgumentException("commandTimeout must be positive");
        }
    }

    public String commandStream() {
        return namespace + ":world:commands:" + workerId + ":" + slotId;
    }

    public String lobbyKey() {
        return namespace + ":world:lobby:" + workerId;
    }

    public String eventStream() {
        return namespace + ":world:events:" + workerId + ":" + slotId;
    }
}
