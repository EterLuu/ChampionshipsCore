package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/**
 * One owner (standalone start, finale countdown or schedule) plus a reservation per admitted slot.
 * Cancelling a schedule may precede aborting its last slot. Neither may unload the other's world.
 * All references are acquired and released on the server thread.
 */
public final class MatchWorld implements AutoCloseable {
    private final RuntimePlugin plugin;
    private final String name;
    private final List<GridCellBinding> cells;
    private final int roundCells;
    private final CompletableFuture<Void> ready;
    private final Runnable release;
    private final boolean consumable;
    private int slots;
    private boolean closed;

    public static TemplateConsumptionMode consumptionMode(RuntimePlugin plugin, MapTemplateId id)
            throws IOException {
        return plugin.getWorldManager()
                .templates()
                .readManifest(id)
                .filter(manifest -> manifest.currentRevision() > 0)
                .map(MapTemplateManifest::consumptionMode)
                .orElseGet(() -> TemplateConsumptionMode.defaultFor(id.game()));
    }

    public static MatchWorld acquire(RuntimePlugin plugin, List<MapTemplateId> ids) {
        return acquire(plugin, ids, List.of());
    }

    public static MatchWorld acquire(
            RuntimePlugin plugin, List<MapTemplateId> ids, List<MapTemplateId> auxiliaryIds) {
        var runtime = plugin.getWorldManager().templateRuntime();
        var first = ids.getFirst();
        try {
            if (consumptionMode(plugin, first) == TemplateConsumptionMode.NON_CONSUMABLE) {
                if (ids.size() != 1 || !auxiliaryIds.isEmpty())
                    throw new IllegalArgumentException("Expected one shared mount");
                var lease = runtime.acquireNonConsumable(first);
                return new MatchWorld(
                        plugin,
                        lease.worldName(),
                        List.of(new GridCellBinding(first, 0, 0, lease.revision())),
                        1,
                        lease.readyWorldName(),
                        lease::close,
                        false);
            }
            var lease =
                    !auxiliaryIds.isEmpty()
                            ? runtime.acquireWithAuxiliaries(ids, auxiliaryIds)
                            : ids.size() == 1
                                    ? runtime.acquireConsumable(first)
                                    : runtime.acquireCompositeGrid(first.game(), ids);
            return new MatchWorld(
                    plugin,
                    lease.worldName(),
                    lease.cells(),
                    ids.size(),
                    lease.readyWorldName(),
                    lease::close,
                    true);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private MatchWorld(
            RuntimePlugin plugin,
            String name,
            List<GridCellBinding> cells,
            int roundCells,
            CompletableFuture<String> mounted,
            Runnable release,
            boolean consumable) {
        this.plugin = plugin;
        this.name = name;
        this.cells = List.copyOf(cells);
        this.roundCells = roundCells;
        this.ready = mounted.thenAccept(ignored -> {});
        this.release = release;
        this.consumable = consumable;
    }

    public boolean isConsumable() {
        return consumable;
    }

    public CompletableFuture<Void> ready() {
        return ready.copy();
    }

    public BaseGameConfig project(BaseGameConfig definition, MapTemplateId id, int round) {
        if (round < 1 || roundCells > 1 && round > roundCells)
            throw new IllegalArgumentException("Invalid round " + round);
        var cell = cells.get(roundCells == 1 ? 0 : round - 1);
        if (closed || !cell.id().equals(id) || !id.map().equals(definition.getConfigName()))
            throw new IllegalStateException("Stale or mismatched round template");
        return plugin.getWorldManager().templateRuntime().project(name, cell, definition);
    }

    public ArenaLease retain() {
        if (closed) throw new IllegalStateException("Closed match world");
        slots++;
        return new ArenaLease(
                ready,
                () -> {
                    if (--slots == 0 && closed) retire();
                });
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (slots == 0) retire();
    }

    private void retire() {
        if (consumable) {
            var world = plugin.getServer().getWorld(name);
            if (world != null) {
                // Includes unregistered visitors and spectators with an interrupted return.
                for (var player : List.copyOf(world.getPlayers())) {
                    try {
                        if (player.getWorld() == world)
                            player.teleport(
                                    TeleportPositions.getScatteredLobbyLocation(
                                            CCConfig.lobbyLocation(), player));
                    } catch (RuntimeException failure) {
                        plugin.getLogger()
                                .log(Level.WARNING, "Failed to evacuate " + name, failure);
                    }
                }
                if (!world.getPlayers().isEmpty()) {
                    if (plugin.isEnabled())
                        plugin.getServer().getScheduler().runTaskLater(plugin, this::retire, 20L);
                    return;
                }
            }
        }
        release.run();
    }

    public GridCellBinding auxiliaryOrigin(MapTemplateId id) {
        if (closed) throw new IllegalStateException("Closed match world");
        return cells.subList(roundCells, cells.size()).stream()
                .filter(cell -> cell.id().equals(id))
                .findFirst()
                .orElseThrow(
                        () -> new IllegalArgumentException("Missing auxiliary template " + id));
    }
}
