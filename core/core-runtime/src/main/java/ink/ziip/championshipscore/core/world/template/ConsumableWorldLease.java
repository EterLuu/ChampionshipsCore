package ink.ziip.championshipscore.core.world.template;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class ConsumableWorldLease implements AutoCloseable {
    private final TemplateInstanceLease lease;
    private final List<GridCellBinding> cells;

    ConsumableWorldLease(TemplateInstanceLease lease, List<GridCellBinding> cells) {
        this.lease = lease;
        this.cells = List.copyOf(cells);
    }

    public CompletableFuture<String> readyWorldName() {
        return lease.readyWorldName();
    }

    public List<GridCellBinding> cells() {
        return cells;
    }

    @Override
    public void close() {
        lease.close();
    }
}
