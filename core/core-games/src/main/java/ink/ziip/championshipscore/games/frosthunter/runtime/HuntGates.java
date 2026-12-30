package ink.ziip.championshipscore.games.frosthunter.runtime;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;

import org.bukkit.*;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;

/** A chunk-local write-ahead list of air cells. No inference from material alone on reuse. */
final class HuntGates implements AutoCloseable {
    private static final NamespacedKey OWNED =
            new NamespacedKey("championshipscore", "frosthunter_gate_air");
    private final World world;
    private final Map<CellChunk, Map<Integer, Boolean>> chunks = new LinkedHashMap<>();
    private boolean outerOpen, centerOpen;
    private boolean started;

    private record CellChunk(int x, int z) {}

    HuntGates(FrostHunterConfig map) {
        this(
                map.getBorderCenter().getWorld(),
                map.gates(FrostHunterConfig.GateList.OUTER),
                map.gates(FrostHunterConfig.GateList.CENTER));
    }

    HuntGates(World world, List<BlockBox> outer, List<BlockBox> center) {
        this.world = world;
        for (var gate : outer) include(gate, false);
        for (var gate : center) include(gate, true);
    }

    private void include(BlockBox gate, boolean center) {
        var lo = gate.min();
        var hi = gate.max();
        if (lo.getBlockY() < world.getMinHeight() || hi.getBlockY() >= world.getMaxHeight())
            throw new IllegalArgumentException("Gate outside build height");
        for (long x = lo.getBlockX(); x <= hi.getBlockX(); x++)
            for (long z = lo.getBlockZ(); z <= hi.getBlockZ(); z++) {
                var entries =
                        chunks.computeIfAbsent(
                                new CellChunk((int) x >> 4, (int) z >> 4),
                                k -> new LinkedHashMap<>());
                for (int y = lo.getBlockY(); y <= hi.getBlockY(); y++)
                    entries.put((y << 8) | ((int) z & 15) << 4 | ((int) x & 15), center);
            }
    }

    boolean outerOpen() {
        return outerOpen;
    }

    boolean centerOpen() {
        return centerOpen;
    }

    void seal() {
        if (started) return;
        started = true;
        outerOpen = false;
        centerOpen = false;
        // A previous interrupted restore may still own cells on this shared mount.
        restore(false);
        for (var entry : chunks.entrySet()) {
            var pos = entry.getKey();
            var chunk = world.getChunkAt(pos.x, pos.z);
            int[] air =
                    entry.getValue().keySet().stream()
                            .mapToInt(Integer::intValue)
                            .filter(i -> block(chunk, i).getType() == Material.AIR)
                            .toArray();
            if (air.length == 0) continue;
            chunk.getPersistentDataContainer().set(OWNED, PersistentDataType.INTEGER_ARRAY, air);
            for (int i : air) block(chunk, i).setType(Material.PACKED_ICE, false);
        }
    }

    private static org.bukkit.block.Block block(Chunk chunk, int cell) {
        return chunk.getBlock(cell & 15, cell >> 8, (cell >> 4) & 15);
    }

    void openOuter() {
        if (!outerOpen) {
            restore(true);
            outerOpen = true;
        }
    }

    void openCenter() {
        if (!centerOpen) {
            restore(false);
            centerOpen = true;
            outerOpen = true;
        }
    }

    private void restore(boolean outerOnly) {
        var releases = new ArrayList<Runnable>();
        chunks.forEach((pos, gates) -> releases.add(() -> restoreChunk(pos, gates, outerOnly)));
        ResourceCleanup.run(releases.toArray(Runnable[]::new));
    }

    private void restoreChunk(CellChunk pos, Map<Integer, Boolean> gates, boolean outerOnly) {
        var chunk = world.getChunkAt(pos.x, pos.z);
        var data = chunk.getPersistentDataContainer();
        var cells = data.get(OWNED, PersistentDataType.INTEGER_ARRAY);
        if (cells == null) return;
        int[] retained = new int[cells.length];
        int count = 0;
        for (int cell : cells) {
            if (outerOnly && Boolean.TRUE.equals(gates.get(cell))) {
                retained[count++] = cell;
                continue;
            }
            var block = block(chunk, cell);
            if (block.getType() == Material.PACKED_ICE) block.setType(Material.AIR, false);
        }
        // Commit only after the entire chunk succeeds. Retrying a cleared cell is harmless.
        if (count == 0) data.remove(OWNED);
        else data.set(OWNED, PersistentDataType.INTEGER_ARRAY, Arrays.copyOf(retained, count));
    }

    @Override
    public void close() {
        if (!started) return;
        restore(false);
        started = false;
    }
}
