package ink.ziip.championshipscore.protocol;

/** Wire compatibility version shared by SCC, world workers and proxy adapters. */
public final class ProtocolVersion {
    public static final int WORLD_GAMES = 13;
    public static final int CURRENT = WORLD_GAMES;

    /** Version 12 adds a tagged extension frame to the stable v11 fields. */
    public static final int BUNDLES = 12;

    public static final int LEGACY = 11;

    private ProtocolVersion() {}

    public static void requireSupported(int version) {
        if (version != WORLD_GAMES && version != BUNDLES && version != LEGACY) {
            throw new IllegalArgumentException(
                    "Unsupported championships protocol version "
                            + version
                            + ", expected "
                            + CURRENT);
        }
    }
}
