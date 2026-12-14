package ink.ziip.championshipscore.authproxy;

import ink.ziip.championshipscore.auth.AuthSyncLoop;

public final class ProxySyncLoop extends AuthSyncLoop {
    public ProxySyncLoop(
            ProxyBanSynchronizer synchronizer, long pollSeconds, long longPollSeconds) {
        super("cc-auth-proxy-sync", synchronizer::syncOnce, pollSeconds, longPollSeconds);
    }
}
