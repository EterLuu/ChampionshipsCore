package ink.ziip.championshipscore.authbridge.bridge;

import ink.ziip.championshipscore.auth.AuthSyncLoop;

public final class BridgeSyncLoop extends AuthSyncLoop {
    public BridgeSyncLoop(BridgeSynchronizer synchronizer, long pollSeconds, long longPollSeconds) {
        super("cc-auth-bridge-sync", synchronizer::syncOnce, pollSeconds, longPollSeconds);
    }
}
