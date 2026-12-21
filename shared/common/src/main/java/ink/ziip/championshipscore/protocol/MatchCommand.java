package ink.ziip.championshipscore.protocol;

import ink.ziip.championshipscore.protocol.codec.ProtocolSupport;

import java.util.Map;
import java.util.UUID;

public record MatchCommand(
        int protocolVersion,
        UUID messageId,
        UUID matchId,
        long epoch,
        long createdAtEpochMilli,
        MatchCommandType type,
        Map<String, String> attributes,
        GameType gameType) {
    public MatchCommand(
            int protocolVersion,
            UUID messageId,
            UUID matchId,
            long epoch,
            long createdAtEpochMilli,
            MatchCommandType type,
            Map<String, String> attributes) {
        this(
                protocolVersion,
                messageId,
                matchId,
                epoch,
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

    public MatchCommand withSlot(String slotId) {
        if (slotId().equals(slotId)) return this;
        return new MatchCommand(
                protocolVersion,
                messageId,
                matchId,
                epoch,
                createdAtEpochMilli,
                type,
                attributes,
                GameType.fromSlot(slotId));
    }

    public MatchCommand {
        ProtocolSupport.required(gameType, "gameType").requireVersion(protocolVersion);
        ProtocolSupport.required(messageId, "messageId");
        ProtocolSupport.required(matchId, "matchId");
        if (epoch < 1) throw new IllegalArgumentException("epoch must be positive");
        if (createdAtEpochMilli < 1)
            throw new IllegalArgumentException("createdAtEpochMilli must be positive");
        ProtocolSupport.required(type, "type");
        attributes = ProtocolSupport.immutableAttributes(attributes);
    }
}
