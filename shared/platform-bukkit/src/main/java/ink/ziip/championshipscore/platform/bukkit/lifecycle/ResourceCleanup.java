package ink.ziip.championshipscore.platform.bukkit.lifecycle;

/** Releases independent resources in order. Report failures only after every owner has run. */
public final class ResourceCleanup {
    private ResourceCleanup() {}

    public static void run(Runnable... releases) {
        Throwable first = null;
        for (var release : releases) {
            try {
                release.run();
            } catch (RuntimeException | Error failure) {
                if (first == null) first = failure;
                else if (first != failure) first.addSuppressed(failure);
            }
        }
        if (first instanceof Error error) throw error;
        if (first instanceof RuntimeException failure) throw failure;
    }
}
