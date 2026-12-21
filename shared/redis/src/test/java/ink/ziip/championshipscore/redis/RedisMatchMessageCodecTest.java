package ink.ziip.championshipscore.redis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.codec.DeterministicIds;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.PresentationBundle;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.protocol.transport.MatchInboundMessage;

import io.lettuce.core.Range;
import io.lettuce.core.RedisClient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

class RedisMatchMessageCodecTest {
    private static final UUID MATCH = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID PLAYER = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final Clock CLOCK =
            Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC);

    @Test
    void decodesManifestAndChecksRedundantIdentity() {
        BinaryProtocolCodec binary = new BinaryProtocolCodec();
        MatchManifest manifest = manifest();
        UUID messageId = DeterministicIds.uuidV5(MATCH, "manifest:1");
        Map<String, String> fields =
                fields(
                        "manifest",
                        messageId,
                        Base64.getEncoder().encodeToString(binary.encodeManifest(manifest)));

        fields.put("workerId", manifest.workerId());
        MatchInboundMessage decoded = new RedisMatchMessageCodec().decode(fields);
        assertEquals(
                manifest, assertInstanceOf(MatchInboundMessage.Manifest.class, decoded).manifest());

        fields.put("epoch", "2");
        assertThrows(
                IllegalArgumentException.class, () -> new RedisMatchMessageCodec().decode(fields));
    }

    @Test
    void eventKeepsItsWorkerIdentityAndChecksTheSequenceAndKind() {
        var event =
                ink.ziip.championshipscore.protocol.model.MatchMessages.event(
                        MATCH,
                        1,
                        7,
                        ink.ziip.championshipscore.protocol.MatchEventType.READY,
                        Map.of(),
                        CLOCK);
        var fields =
                fields(
                        "event",
                        event.messageId(),
                        Base64.getEncoder()
                                .encodeToString(new BinaryProtocolCodec().encodeEvent(event)));
        var codec = new RedisMatchMessageCodec();
        fields.put("eventType", "READY");
        fields.put("seq", "7");
        assertThrows(IllegalArgumentException.class, () -> codec.decode(fields));
        fields.put("workerId", "worker-2");
        assertEquals(new MatchInboundMessage.Event("worker-2", event), codec.decode(fields));
        fields.put("eventType", "FAILED");
        assertThrows(IllegalArgumentException.class, () -> codec.decode(fields));
        fields.put("eventType", "READY");
        fields.put("seq", "6");
        assertThrows(IllegalArgumentException.class, () -> codec.decode(fields));
    }

    @Test
    void rejectsMalformedPayloadBeforeDispatch() {
        Map<String, String> fields = fields("event", UUID.randomUUID(), "not-base64!");
        assertThrows(
                IllegalArgumentException.class, () -> new RedisMatchMessageCodec().decode(fields));
    }

    private static Map<String, String> fields(String kind, UUID messageId, String payload) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("kind", kind);
        fields.put("slotId", "bingo");
        fields.put("gameType", "BINGO");
        fields.put("messageId", messageId.toString());
        fields.put("matchId", MATCH.toString());
        fields.put("epoch", "1");
        fields.put("payload", payload);
        return fields;
    }

    @Test
    @EnabledIfSystemProperty(named = "test.redis.uri", matches = ".+")
    @Timeout(20)
    void streamContainsTheEntireManifestWithoutAPermanentSecondCopy() {
        var manifest = manifest();
        String uri = System.getProperty("test.redis.uri");
        String namespace = "cc-test:" + UUID.randomUUID();
        var config =
                new RedisTransportConfig(
                        uri, namespace, manifest.workerId(), 100, Duration.ofSeconds(5));
        var probe = RedisClient.create(uri);
        String historicalKey =
                namespace + ":bingo:manifest:" + manifest.matchId() + ":" + manifest.epoch();
        try (var redis = probe.connect()) {
            try {
                try (var sender = new RedisMatchTransport(config)) {
                    sender.publishManifest(manifest).toCompletableFuture().join();
                }
                var entries = redis.sync().xrange(config.commandStream(), Range.unbounded());
                assertEquals(1, entries.size());
                var decoded = new RedisMatchMessageCodec().decode(entries.getFirst().getBody());
                assertEquals(
                        manifest,
                        assertInstanceOf(MatchInboundMessage.Manifest.class, decoded).manifest());
                assertEquals(0L, redis.sync().exists(historicalKey));
            } finally {
                redis.sync().del(config.commandStream(), historicalKey);
            }
        } finally {
            probe.shutdown();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "test.redis.uri", matches = ".+")
    @Timeout(20)
    void repeatsOnlyTheBundleIdAndReseedsAfterEviction() {
        var messages = Map.of("game.name", "Bingo", "title", "Title");
        var manifest = manifest().withPresentation(null, messages);
        var bundle = PresentationBundle.of(messages);
        String uri = System.getProperty("test.redis.uri");
        String namespace = "cc-test:" + UUID.randomUUID();
        var config =
                new RedisTransportConfig(
                        uri, namespace, manifest.workerId(), 100, Duration.ofSeconds(5));
        String key = namespace + ":world:presentation:" + bundle.bundleId();
        var probe = RedisClient.create(uri);
        try (var redis = probe.connect();
                var sender = new RedisMatchTransport(config)) {
            try {
                for (int index = 0; index < 3; index++) {
                    if (index == 2) redis.sync().del(key);
                    sender.publishManifest(manifest).toCompletableFuture().join();
                    assertEquals(
                            bundle,
                            sender.fetchPresentation(bundle.bundleId())
                                    .toCompletableFuture()
                                    .join());
                    org.junit.jupiter.api.Assertions.assertTrue(redis.sync().ttl(key) > 0);
                    var fields =
                            redis.sync()
                                    .xrange(config.commandStream(), Range.unbounded())
                                    .getLast()
                                    .getBody();
                    var received =
                            assertInstanceOf(
                                            MatchInboundMessage.Manifest.class,
                                            new RedisMatchMessageCodec().decode(fields))
                                    .manifest();
                    assertEquals(bundle.bundleId(), received.presentationBundleId());
                    assertEquals(
                            index == 1 ? Map.of() : messages,
                            received.runtimeRules().presentation().messages());
                }
            } finally {
                redis.sync().del(key, config.commandStream());
            }
        } finally {
            probe.shutdown();
        }
    }

    private static MatchManifest manifest() {
        TeamSnapshot team = new TeamSnapshot(1, "red", "RED", "#ff0000", List.of(PLAYER));
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                MATCH,
                1,
                CLOCK.millis(),
                "worker-1",
                MatchRunMode.EVENT,
                600,
                42,
                "hash",
                new BingoScoringRules(2, List.of(60, 50), 50, 4, 25),
                new BingoRuntimeRules(
                        new BingoStartRules(10, 5, 6, 0, 32, 180, List.of("night_vision:1")),
                        false,
                        45,
                        List.of(),
                        BingoIntroductionMode.ADVENTURE,
                        null,
                        null,
                        new WorldMatchPresentation(java.util.Map.of())),
                BingoDeck.shared(
                        List.of(
                                new BingoTaskSpec(
                                        0, "a", "item", Map.of("material", "STONE", "count", "1")),
                                new BingoTaskSpec(
                                        1, "b", "item", Map.of("material", "DIRT", "count", "1")),
                                new BingoTaskSpec(
                                        2,
                                        "c",
                                        "item",
                                        Map.of("material", "OAK_LOG", "count", "1")),
                                new BingoTaskSpec(
                                        3,
                                        "d",
                                        "item",
                                        Map.of("material", "IRON_INGOT", "count", "1")))),
                List.of(team),
                List.of(new PlayerSnapshot(PLAYER, "Player", ParticipantRole.PLAYER, 1)));
    }
}
