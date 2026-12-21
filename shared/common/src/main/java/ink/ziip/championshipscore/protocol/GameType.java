package ink.ziip.championshipscore.protocol;

/** Each world game owns one independent slot on a worker. */
public enum GameType {
    BINGO("bingo", ClockPolicy.COUNTDOWN),
    MINEHUNT("minehunt", ClockPolicy.ELAPSED);

    private final String slotId;
    private final ClockPolicy clockPolicy;

    GameType(String slotId, ClockPolicy clockPolicy) {
        this.slotId = slotId;
        this.clockPolicy = clockPolicy;
    }

    public String slotId() {
        return slotId;
    }

    public ClockPolicy clockPolicy() {
        return clockPolicy;
    }

    public static GameType fromSlot(String slotId) {
        for (var game : values()) if (game.slotId.equals(slotId)) return game;
        throw new IllegalArgumentException("Unknown world slot: " + slotId);
    }

    void requireVersion(int version) {
        ProtocolVersion.requireSupported(version);
        if (this != BINGO && version < ProtocolVersion.WORLD_GAMES)
            throw new IllegalArgumentException("Legacy frames can only carry Bingo");
    }
}
