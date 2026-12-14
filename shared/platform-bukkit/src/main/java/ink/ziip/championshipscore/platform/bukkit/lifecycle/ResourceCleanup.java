package ink.ziip.championshipscore.platform.bukkit.lifecycle;

/** Releases independent resources in order. Report failures only after every owner has run. */
public final class ResourceCleanup {
    private ResourceCleanup() {}

    public static void run(Runnable... releases) {
        RuntimeException first = null;
        for (var release : releases) {
            try {
                release.run();
            } catch (RuntimeException failure) {
                if (first == null) first = failure;
                else if (first != failure) first.addSuppressed(failure);
            }
        }
        if (first != null) throw first;
    }
}
