package ink.ziip.championshipscore.spi.test;

import java.util.UUID;

/** Read-only lease checks for authentication and remote match cleanup. */
public interface TestSessionManager {
    boolean hasTestLease(String username);

    boolean requiresTestDisconnect(String username, UUID uuid);
}
