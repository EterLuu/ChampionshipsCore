package ink.ziip.championshipscore.redis;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.model.MatchMessages;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.UUID;

class WorldTransportTest {
    private final RedisTransportConfig bingo =
            new RedisTransportConfig(
                    "redis://localhost", "cc", "world-1", 100, Duration.ofSeconds(1));
    private final RedisTransportConfig hunt = bingo.withSlot("minehunt");
    private final RedisTransportConfig other =
            new RedisTransportConfig(
                    "redis://localhost", "cc", "world-2", 100, Duration.ofSeconds(1));

    @Test
    void workersShareALobbyAcrossSlotsAndUseDistinctStreams() {
        assertEquals(bingo.lobbyKey(), hunt.lobbyKey());
        assertNotEquals(bingo.commandStream(), hunt.commandStream());
        assertNotEquals(bingo.eventStream(), hunt.eventStream());
        assertNotEquals(other.commandStream(), bingo.commandStream());
        assertNotEquals(other.eventStream(), bingo.eventStream());
        assertNotEquals(other.lobbyKey(), bingo.lobbyKey());
        assertThrows(IllegalArgumentException.class, () -> bingo.withSlot("unknown"));
    }

    @Test
    void rejectsSpoofedMetadataAndDeliveryToAnotherSlotOrWorker() {
        var command =
                MatchMessages.command(UUID.randomUUID(), 1, MatchCommandType.START_COMMIT)
                        .withSlot("minehunt");
        var codec = new RedisMatchMessageCodec();
        var fields = new HashMap<String, String>();
        fields.put("kind", "command");
        fields.put("commandType", command.type().name());
        fields.put("messageId", command.messageId().toString());
        fields.put("matchId", command.matchId().toString());
        fields.put("workerId", hunt.workerId());
        fields.put("epoch", "1");
        fields.put("slotId", command.slotId());
        fields.put("gameType", command.gameType().name());
        fields.put(
                "payload",
                Base64.getEncoder()
                        .encodeToString(new BinaryProtocolCodec().encodeCommand(command)));
        assertEquals("minehunt", codec.decode(fields, hunt).slotId());
        assertThrows(IllegalArgumentException.class, () -> codec.decode(fields, bingo));
        assertThrows(
                IllegalArgumentException.class,
                () -> codec.decode(fields, other.withSlot("minehunt")));
        fields.put("slotId", "bingo");
        assertThrows(IllegalArgumentException.class, () -> codec.decode(fields, hunt));
        fields.put("slotId", "minehunt");
        fields.put("gameType", "BINGO");
        assertThrows(IllegalArgumentException.class, () -> codec.decode(fields, hunt));
    }
}
