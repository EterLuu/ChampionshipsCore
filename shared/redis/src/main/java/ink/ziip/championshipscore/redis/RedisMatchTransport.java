package ink.ziip.championshipscore.redis;

import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.codec.DeterministicIds;
import ink.ziip.championshipscore.protocol.model.PresentationBundle;
import ink.ziip.championshipscore.protocol.transport.DeliveryReceipt;
import ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher;
import ink.ziip.championshipscore.protocol.transport.MatchEventPublisher;

import io.lettuce.core.RedisURI;
import io.lettuce.core.api.async.RedisAsyncCommands;

import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

/** Long-lived asynchronous Redis Streams publisher shared by SCC and worker plugins. */
public final class RedisMatchTransport implements MatchCommandPublisher, MatchEventPublisher {
    private final RedisTransportConfig config;
    private final BinaryProtocolCodec codec;
    private final RedisConnections connections;
    private final RedisAsyncCommands<String, String> commands;
    private final AtomicBoolean closed = new AtomicBoolean();

    public RedisMatchTransport(RedisTransportConfig config) {
        this(config, new BinaryProtocolCodec());
    }

    RedisMatchTransport(RedisTransportConfig config, BinaryProtocolCodec codec) {
        this.config = Objects.requireNonNull(config, "config");
        this.codec = Objects.requireNonNull(codec, "codec");
        RedisURI uri = RedisURI.create(config.uri());
        uri.setTimeout(config.commandTimeout());
        this.connections = new RedisConnections(uri);
        this.commands = connections.open();
    }

    public CompletionStage<String> ping() {
        requireOpen();
        return commands.ping();
    }

    /** Each Worker has one configured proxy destination. Only its lobby renews this key. */
    public CompletionStage<Void> advertiseLobby() {
        requireOpen();
        return commands.setex(config.lobbyKey(), 4, "ready").thenApply(ignored -> null);
    }

    public CompletionStage<Void> withdrawLobby() {
        requireOpen();
        return commands.del(config.lobbyKey()).thenApply(ignored -> null);
    }

    /**
     * Reserve a second for the global and entity schedulers. Missing and persistent keys fail
     * closed.
     */
    public CompletionStage<Boolean> lobbyReady() {
        requireOpen();
        return commands.pttl(config.lobbyKey())
                .thenApply(remaining -> remaining > 1000 && remaining <= 4000);
    }

    @Override
    public CompletionStage<DeliveryReceipt> publishManifest(MatchManifest manifest) {
        requireOpen();
        Objects.requireNonNull(manifest, "manifest");
        if (!config.workerId().equals(manifest.workerId())) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException(
                            "Manifest targets worker "
                                    + manifest.workerId()
                                    + " but transport targets "
                                    + config.workerId()));
        }
        var messages = manifest.payload().messages();
        if (manifest.protocolVersion() == ProtocolVersion.LEGACY || messages.isEmpty())
            return appendManifest(manifest);
        var bundle = PresentationBundle.of(messages);
        String key = presentationKey(bundle.bundleId());
        // Refresh without retransmitting the table. Seed cold/evicted keys with an inline fallback.
        return commands.expire(key, 86400L)
                .thenCompose(
                        hit -> {
                            if (hit)
                                return CompletableFuture.completedFuture(
                                        manifest.withPresentation(bundle.bundleId(), Map.of()));
                            String encoded =
                                    Base64.getEncoder()
                                            .encodeToString(
                                                    BinaryProtocolCodec.encodeMessages(messages));
                            return commands.setex(key, 86400L, encoded)
                                    .thenApply(
                                            ignored ->
                                                    manifest.withPresentation(
                                                            bundle.bundleId(), messages));
                        })
                .exceptionally(error -> manifest)
                .thenCompose(this::appendManifest);
    }

    private String presentationKey(String id) {
        return config.namespace() + ":world:presentation:" + id;
    }

    public CompletionStage<PresentationBundle> fetchPresentation(String id) {
        requireOpen();
        return commands.get(presentationKey(id))
                .thenApply(
                        value ->
                                value == null
                                        ? null
                                        : BinaryProtocolCodec.decodeBundle(
                                                id, Base64.getDecoder().decode(value)));
    }

    private CompletionStage<DeliveryReceipt> appendManifest(MatchManifest manifest) {
        UUID messageId =
                DeterministicIds.uuidV5(manifest.matchId(), "manifest:" + manifest.epoch());
        String payload = Base64.getEncoder().encodeToString(codec.encodeManifest(manifest));
        Map<String, String> fields =
                baseFields(
                        "manifest",
                        manifest.gameType(),
                        messageId,
                        manifest.matchId(),
                        manifest.epoch());
        fields.put("payload", payload);

        // The command carries its own payload. The Core reservation owns the durable copy.
        return append(config.withSlot(manifest.slotId()).commandStream(), fields, messageId);
    }

    @Override
    public CompletionStage<DeliveryReceipt> publishCommand(MatchCommand command) {
        requireOpen();
        Objects.requireNonNull(command, "command");
        Map<String, String> fields =
                baseFields(
                        "command",
                        command.gameType(),
                        command.messageId(),
                        command.matchId(),
                        command.epoch());
        fields.put("commandType", command.type().name());
        fields.put("payload", Base64.getEncoder().encodeToString(codec.encodeCommand(command)));
        return append(
                config.withSlot(command.slotId()).commandStream(), fields, command.messageId());
    }

    @Override
    public CompletionStage<DeliveryReceipt> publishEvent(MatchEvent event) {
        requireOpen();
        Objects.requireNonNull(event, "event");
        Map<String, String> fields =
                baseFields(
                        "event",
                        event.gameType(),
                        event.messageId(),
                        event.matchId(),
                        event.epoch());
        fields.put("eventType", event.type().name());
        fields.put("seq", Long.toString(event.seq()));
        fields.put("payload", Base64.getEncoder().encodeToString(codec.encodeEvent(event)));
        return append(config.withSlot(event.slotId()).eventStream(), fields, event.messageId());
    }

    static final String TRIM_ACKNOWLEDGED =
            """
            if redis.call('XLEN', KEYS[1]) <= tonumber(ARGV[1]) then return 0 end
            local groups = redis.call('XINFO', 'GROUPS', KEYS[1])
            if #groups ~= 1 then return 0 end
            local group = {}
            for i=1,#groups[1],2 do group[groups[1][i]] = groups[1][i+1] end
            local pending = redis.call('XPENDING', KEYS[1], group.name)
            local floor = pending[2] or group['last-delivered-id']
            return redis.call('XTRIM', KEYS[1], 'MINID', '~', floor)
            """;

    private CompletionStage<DeliveryReceipt> append(
            String stream, Map<String, String> fields, UUID messageId) {
        // MAXLEN on XADD can delete both unread and pending receipts. Trim only the
        // acknowledged prefix, atomically with the group inspection, on occasional appends.
        if (java.util.concurrent.ThreadLocalRandom.current().nextInt(128) == 0)
            commands.eval(
                    TRIM_ACKNOWLEDGED,
                    io.lettuce.core.ScriptOutputType.INTEGER,
                    new String[] {stream},
                    Long.toString(config.approximateMaxStreamLength()));
        return commands.xadd(stream, fields)
                .thenApply(
                        position ->
                                new DeliveryReceipt(
                                        messageId, stream, position, Instant.now().toEpochMilli()));
    }

    private Map<String, String> baseFields(
            String kind, GameType game, UUID messageId, UUID matchId, long epoch) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("kind", kind);
        fields.put("workerId", config.workerId());
        fields.put("slotId", game.slotId());
        fields.put("gameType", game.name());
        fields.put("messageId", messageId.toString());
        fields.put("matchId", matchId.toString());
        fields.put("epoch", Long.toString(epoch));
        return fields;
    }

    private void requireOpen() {
        if (closed.get()) throw new IllegalStateException("Redis transport is closed");
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        // Let Lettuce drain callbacks before tearing down its Netty/classloader resources.
        // Immediate
        // shutdown can race AsyncCommand completion and surface as "zip file closed" during reload.
        connections.close();
    }
}
