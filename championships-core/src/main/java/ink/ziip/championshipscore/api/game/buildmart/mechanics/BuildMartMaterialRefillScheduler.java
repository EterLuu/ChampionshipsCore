package ink.ziip.championshipscore.api.game.buildmart.mechanics;

import ink.ziip.championshipscore.api.game.buildmart.model.BuildMartMaterialZone;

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
        refill.lastHarvest = now;
    }

    public void tick(int now) {
        if (pending.isEmpty()) return;
        var iterator = pending.values().iterator();
        while (iterator.hasNext()) {
            var refill = iterator.next();
            if (now - refill.lastHarvest < IDLE_TICKS) continue;
            iterator.remove();
            onRefill.accept(refill.zone);
        }
    }

    private static final class PendingRefill {
        final BuildMartMaterialZone zone;
        int lastHarvest;

        PendingRefill(BuildMartMaterialZone zone) {
            this.zone = zone;
        }
    }
}
