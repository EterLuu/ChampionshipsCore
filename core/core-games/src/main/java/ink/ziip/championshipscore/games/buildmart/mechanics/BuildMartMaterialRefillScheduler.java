package ink.ziip.championshipscore.games.buildmart.mechanics;

import ink.ziip.championshipscore.games.buildmart.model.BuildMartMaterialZone;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Restores each harvested material zone once, after twenty seconds without another harvest. */
public final class BuildMartMaterialRefillScheduler {
    private static final int IDLE_TICKS = 400;
    private final Consumer<BuildMartMaterialZone> onRefill;
    private final Map<UUID, PendingRefill> pending = new HashMap<>();

    public BuildMartMaterialRefillScheduler(Consumer<BuildMartMaterialZone> onRefill) {
        this.onRefill = onRefill;
    }

    public void onHarvest(BuildMartMaterialZone zone, int now) {
        var refill = pending.computeIfAbsent(zone.snapshotId(), ignored -> new PendingRefill(zone));
        refill.due = now + IDLE_TICKS;
        refill.retry = 20;
    }

    public void restore(BuildMartMaterialZone zone, int now) {
        var refill = new PendingRefill(zone);
        if (!attempt(refill, now)) pending.put(zone.snapshotId(), refill);
    }

    private boolean attempt(PendingRefill refill, int now) {
        try {
            onRefill.accept(refill.zone);
            return true;
        } catch (RuntimeException failure) {
            // The paste callback logs the underlying error. Keep unrelated zones running.
            refill.due = now + refill.retry;
            refill.retry = Math.min(IDLE_TICKS, refill.retry * 2);
            return false;
        }
    }

    public void tick(int now) {
        if (pending.isEmpty()) return;
        var iterator = pending.values().iterator();
        while (iterator.hasNext()) {
            var refill = iterator.next();
            if (now - refill.due >= 0 && attempt(refill, now)) iterator.remove();
        }
    }

    private static final class PendingRefill {
        final BuildMartMaterialZone zone;
        int due;
        int retry = 20;

        PendingRefill(BuildMartMaterialZone zone) {
            this.zone = zone;
        }
    }
}
