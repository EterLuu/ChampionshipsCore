package ink.ziip.championshipscore.protocol;

/** Wire compatibility version shared by SCC, Bingo workers and proxy adapters. */
public final class ProtocolVersion {
    /** Version 12 adds a tagged extension frame to the stable v11 fields. */
    public static final int CURRENT = 12;

    public static final int LEGACY = 11;

    private ProtocolVersion() {}

    public static void requireSupported(int version) {
        if (version != CURRENT && version != LEGACY) {
            throw new IllegalArgumentException(
                    "Unsupported championships protocol version "
                            + version
                            + ", expected "
                            + CURRENT);
        }
    }
}
