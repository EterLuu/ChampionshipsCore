package ink.ziip.championshipscore.protocol;

import ink.ziip.championshipscore.protocol.codec.ProtocolSupport;

import java.util.Map;
import java.util.UUID;

/** Worker event. seq is monotonic within one (matchId, epoch), starting at one. */
public record MatchEvent(
        int protocolVersion,
        UUID messageId,
        UUID matchId,
        long epoch,
        long seq,
        long createdAtEpochMilli,
        MatchEventType type,
        Map<String, String> attributes,
        GameType gameType) {
    public MatchEvent(
            int protocolVersion,
            UUID messageId,
            UUID matchId,
            long epoch,
            long seq,
            long createdAtEpochMilli,
            MatchEventType type,
            Map<String, String> attributes) {
        this(
                protocolVersion,
                messageId,
                matchId,
                epoch,
                seq,
                createdAtEpochMilli,
                type,
                attributes,
                GameType.BINGO);
    }

    public String slotId() {
        return gameType.slotId();
    }

    public ClockPolicy clockPolicy() {
        return gameType.clockPolicy();
    }

    public MatchEvent withSlot(String slotId) {
        if (slotId().equals(slotId)) return this;
        return new MatchEvent(
                protocolVersion,
                messageId,
                matchId,
                epoch,
                seq,
                createdAtEpochMilli,
                type,
                attributes,
                GameType.fromSlot(slotId));
    }

    public MatchEvent {
        ProtocolSupport.required(gameType, "gameType").requireVersion(protocolVersion);
        ProtocolSupport.required(messageId, "messageId");
        ProtocolSupport.required(matchId, "matchId");
        if (epoch < 1) throw new IllegalArgumentException("epoch must be positive");
        if (seq < 1) throw new IllegalArgumentException("seq must be positive");
        if (createdAtEpochMilli < 1)
            throw new IllegalArgumentException("createdAtEpochMilli must be positive");
        ProtocolSupport.required(type, "type");
        attributes = ProtocolSupport.immutableAttributes(attributes);
    }
}
