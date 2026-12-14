package ink.ziip.championshipscore.core.game.start;

import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/** A failed prerequisite rejects the start immediately. Other loads still own their cleanup. */
public final class StartReadiness {
    private StartReadiness() {}

    public static CompletableFuture<Void> all(
            Collection<? extends CompletableFuture<?>> prerequisites) {
        if (prerequisites.isEmpty()) return CompletableFuture.completedFuture(null);
        var remaining = new AtomicInteger(prerequisites.size());
        var result = new CompletableFuture<Void>();
        for (var prerequisite : prerequisites) {
            prerequisite.whenComplete(
                    (unused, failure) -> {
                        if (failure != null) result.completeExceptionally(failure);
                        else if (remaining.decrementAndGet() == 0) result.complete(null);
                    });
        }
        return result;
    }
}
