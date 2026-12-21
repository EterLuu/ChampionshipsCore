package ink.ziip.championshipscore.redis;

import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.codec.DeterministicIds;
import ink.ziip.championshipscore.protocol.transport.MatchInboundMessage;

import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Validates the redundant Redis metadata against the binary payload before dispatch. */
public final class RedisMatchMessageCodec {
    private final BinaryProtocolCodec codec;

    public RedisMatchMessageCodec() {
        this(new BinaryProtocolCodec());
    }

    RedisMatchMessageCodec(BinaryProtocolCodec codec) {
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    MatchInboundMessage decode(Map<String, String> fields, RedisTransportConfig config) {
        var decoded = decode(fields);
        if (!config.slotId().equals(decoded.slotId())
                || !config.workerId().equals(fields.getOrDefault("workerId", config.workerId())))
            throw new IllegalArgumentException("Redis world message on wrong stream");
        if (decoded instanceof MatchInboundMessage.Manifest m
                && !m.manifest().workerId().equals(config.workerId()))
            throw new IllegalArgumentException("Manifest belongs to a different worker");
        return decoded;
    }

    public MatchInboundMessage decode(Map<String, String> fields) {
        Objects.requireNonNull(fields, "fields");
        String kind = required(fields, "kind");
        UUID metadataMessageId = uuid(fields, "messageId");
        UUID metadataMatchId = uuid(fields, "matchId");
        long metadataEpoch = number(fields, "epoch");
        byte[] payload;
        try {
            payload = Base64.getDecoder().decode(required(fields, "payload"));
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid Base64 payload", invalid);
        }

        MatchInboundMessage decoded =
                switch (kind) {
                    case "manifest" -> decodeManifest(metadataMessageId, payload);
                    case "command" -> new MatchInboundMessage.Command(codec.decodeCommand(payload));
                    case "event" -> {
                        var event = codec.decodeEvent(payload);
                        if (event.seq() != number(fields, "seq")
                                || !event.type().name().equals(required(fields, "eventType")))
                            throw new IllegalArgumentException(
                                    "Redis event metadata does not match payload");
                        yield new MatchInboundMessage.Event(required(fields, "workerId"), event);
                    }
                    default ->
                            throw new IllegalArgumentException(
                                    "Unknown match message kind " + kind);
                };
        if (!metadataMessageId.equals(decoded.messageId())
                || !metadataMatchId.equals(decoded.matchId())
                || metadataEpoch != decoded.epoch()) {
            throw new IllegalArgumentException(
                    "Redis metadata does not match binary payload identity");
        }
        int version =
                switch (decoded) {
                    case MatchInboundMessage.Manifest m -> m.manifest().protocolVersion();
                    case MatchInboundMessage.Event e -> e.event().protocolVersion();
                    case MatchInboundMessage.Command c -> c.command().protocolVersion();
                };
        if (version >= ProtocolVersion.WORLD_GAMES
                || fields.containsKey("slotId")
                || fields.containsKey("gameType")) {
            if (!decoded.slotId().equals(required(fields, "slotId"))
                    || !decoded.gameType().name().equals(required(fields, "gameType")))
                throw new IllegalArgumentException("Redis slot or game does not match payload");
            String worker = required(fields, "workerId");
            if (decoded instanceof MatchInboundMessage.Manifest m
                    && !worker.equals(m.manifest().workerId()))
                throw new IllegalArgumentException("Redis worker does not match manifest");
            if (decoded instanceof MatchInboundMessage.Command c
                    && !c.command().type().name().equals(required(fields, "commandType")))
                throw new IllegalArgumentException("Redis command type does not match payload");
        }
        return decoded;
    }

    private MatchInboundMessage.Manifest decodeManifest(UUID messageId, byte[] payload) {
        MatchManifest manifest = codec.decodeManifest(payload);
        UUID expected = DeterministicIds.uuidV5(manifest.matchId(), "manifest:" + manifest.epoch());
        if (!expected.equals(messageId)) {
            throw new IllegalArgumentException(
                    "Manifest messageId is not deterministic for its match epoch");
        }
        return new MatchInboundMessage.Manifest(messageId, manifest);
    }

    private static String required(Map<String, String> fields, String key) {
        String value = fields.get(key);
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("Missing Redis field " + key);
        return value;
    }

    private static UUID uuid(Map<String, String> fields, String key) {
        try {
            return UUID.fromString(required(fields, key));
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid UUID Redis field " + key, invalid);
        }
    }

    private static long number(Map<String, String> fields, String key) {
        try {
            return Long.parseLong(required(fields, key));
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("Invalid long Redis field " + key, invalid);
        }
    }
}
