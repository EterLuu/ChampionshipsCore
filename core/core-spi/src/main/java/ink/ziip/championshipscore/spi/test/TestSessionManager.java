package ink.ziip.championshipscore.spi.test;

import java.util.UUID;

/** Read-only lease checks for authentication and remote match cleanup. */
public interface TestSessionManager {
    boolean hasTestLease(String username);

    /** Absolute deadline for an authenticated connection, or zero to deny telemetry. */
    long telemetryExpiryMillis(String username, UUID uuid);

    boolean requiresTestDisconnect(String username, UUID uuid);
}
