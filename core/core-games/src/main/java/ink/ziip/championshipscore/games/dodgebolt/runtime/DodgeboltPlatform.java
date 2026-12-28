package ink.ziip.championshipscore.games.dodgebolt.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.DodgeboltMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.instance.RoundTasks;
import ink.ziip.championshipscore.games.dodgebolt.mechanics.DodgeboltShrinkQueue;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.logging.Level;

/** The map owns original colors. The match owns recoloring, and each round owns erosion. */
final class DodgeboltPlatform implements AutoCloseable {
    private final DodgeboltSession area;
    private final java.util.function.Supplier<RoundTasks> tasks;
    private final Map<BlockPosition, BlockData> originalColors = new LinkedHashMap<>();
    private UUID worldId;
    private static final int[][] CARDINAL = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private final Map<BlockPosition, BlockData> platformSnapshot = new LinkedHashMap<>();
    private final Set<Column> activePlatformColumns = new LinkedHashSet<>();
    private final Set<Column> pendingShrinkColumns = new LinkedHashSet<>();
    private final Map<BlockPosition, BlockData> shrinkWarningSnapshot = new LinkedHashMap<>();
    private final DodgeboltShrinkQueue shrinkQueue = new DodgeboltShrinkQueue();
    private int shrinkLevel;
    private int shotsSinceShrink;
    private int shrinkWarningTicks;
    private int shrinkWarningSeconds;
    private boolean shrinkWarningVisible;
    private RoundTasks.Handle shrinkTask;

    DodgeboltPlatform(DodgeboltSession area, java.util.function.Supplier<RoundTasks> tasks) {
        this.area = area;
        this.tasks = tasks;
    }

    private World world() {
        return worldId == null ? null : Bukkit.getWorld(worldId);
    }

    void prepare(ChampionshipTeam right, ChampionshipTeam left) {
        var origin = area.spectatorSpawn();
        if (origin == null || origin.getWorld() == null)
            throw new IllegalStateException("Dodgebolt world unavailable");
        worldId = origin.getWorld().getUID();
        applyFinalistColors(right, left);
        snapshotPlatform();
    }

    void startRound() {
        restorePlatform();
        shrinkLevel = 0;
        shotsSinceShrink = 0;
    }

    void shot() {
        shotsSinceShrink++;
        int threshold = Math.max(1, area.slot().getGameConfig().getShotsPerShrink());
        if (shotsSinceShrink >= threshold) {
            shotsSinceShrink -= threshold;
            queueShrink(1);
        }
    }

    void elimination(int count) {
        queueShrink(DodgeboltShrinkQueue.layersForElimination(count));
    }

    @Override
    public void close() {
        cancelShrinkWarning();
        World world = world();
        if (world != null) {
            restorePlatform();
            originalColors.forEach(
                    (p, data) -> world.getBlockAt(p.x, p.y, p.z).setBlockData(data, false));
        }
        worldId = null;
        platformSnapshot.clear();
        activePlatformColumns.clear();
        originalColors.clear();
    }

    private void queueShrink(int layers) {
        int room =
                Math.max(
                        0,
                        area.slot().getGameConfig().getMaxShrinkLevels()
                                - shrinkLevel
                                - shrinkQueue.queuedLayers());
        if (shrinkQueue.enqueue(layers, room) == 0 || shrinkTask != null) return;
        beginShrinkWarning();
    }

    private void beginShrinkWarning() {
        prepareShrinkWarning();
        if (pendingShrinkColumns.isEmpty()) {
            shrinkQueue.clear();
            return;
        }
        shrinkWarningTicks = 0;
        shrinkWarningSeconds = 3;
        shrinkWarningVisible = false;
        sendShrinkWarningActionBar(shrinkWarningSeconds);
        area.slot().audience().participantSound(Sound.BLOCK_ANVIL_USE, 0.45F, 1.0F);
        shrinkTask =
                tasks.get()
                        .repeat(
                                GameStageEnum.PROGRESS,
                                6L,
                                6L,
                                () -> {
                                    if (area.isPaused()) return;

                                    shrinkWarningTicks += 6;
                                    int remainingSeconds =
                                            Math.max(1, (60 - shrinkWarningTicks + 19) / 20);
                                    if (remainingSeconds != shrinkWarningSeconds) {
                                        shrinkWarningSeconds = remainingSeconds;
                                        sendShrinkWarningActionBar(remainingSeconds);
                                    }
                                    setShrinkWarningVisible(!shrinkWarningVisible);
                                    if (shrinkWarningTicks >= 60) completeShrinkWarning();
                                });
    }

    private void prepareShrinkWarning() {
        pendingShrinkColumns.clear();
        Set<Column> remaining = new LinkedHashSet<>(activePlatformColumns);
        int availableLayers =
                Math.max(0, area.slot().getGameConfig().getMaxShrinkLevels() - shrinkLevel);
        int layers = Math.min(availableLayers, shrinkQueue.currentLayers());
        for (int layer = 0; layer < layers; layer++) {
            Set<Column> boundary = findBoundary(remaining);
            if (boundary.isEmpty()) break;
            pendingShrinkColumns.addAll(boundary);
            remaining.removeAll(boundary);
        }
        prepareShrinkWarningBlocks();
    }

    static Set<Column> findBoundary(@NotNull Set<Column> columns) {
        Set<Column> boundary = new LinkedHashSet<>();
        for (Column column : columns) {
            for (int[] direction : CARDINAL) {
                if (!columns.contains(
                        new Column(column.x + direction[0], column.z + direction[1]))) {
                    boundary.add(column);
                    break;
                }
            }
        }
        return boundary;
    }

    private void prepareShrinkWarningBlocks() {
        shrinkWarningSnapshot.clear();
        World world = world();
        if (world == null) return;
        for (BlockPosition position : platformSnapshot.keySet()) {
            if (!pendingShrinkColumns.contains(new Column(position.x, position.z))) continue;
            Block block = world.getBlockAt(position.x, position.y, position.z);
            if (block.getType().name().endsWith("_CARPET")) {
                shrinkWarningSnapshot.put(position, block.getBlockData().clone());
            }
        }
    }

    private void setShrinkWarningVisible(boolean visible) {
        if (shrinkWarningVisible == visible) return;
        World world = world();
        if (world == null) return;
        if (visible) {
            for (BlockPosition position : shrinkWarningSnapshot.keySet()) {
                world.getBlockAt(position.x, position.y, position.z)
                        .setType(Material.PALE_MOSS_CARPET, false);
            }
        } else {
            for (Map.Entry<BlockPosition, BlockData> entry : shrinkWarningSnapshot.entrySet()) {
                BlockPosition position = entry.getKey();
                world.getBlockAt(position.x, position.y, position.z)
                        .setBlockData(entry.getValue(), false);
            }
        }
        shrinkWarningVisible = visible;
    }

    private void sendShrinkWarningActionBar(int seconds) {
        area.slot()
                .audience()
                .actionBar(
                        DodgeboltMessages.DODGEBOLT_SHRINK_WARNING.replace(
                                "%time%", String.valueOf(seconds)));
    }

    private void completeShrinkWarning() {
        setShrinkWarningVisible(false);
        shrinkWarningSnapshot.clear();
        Set<Column> boundary = new LinkedHashSet<>(pendingShrinkColumns);
        pendingShrinkColumns.clear();
        if (boundary.isEmpty()) {
            cancelShrinkWarning();
            return;
        }
        activePlatformColumns.removeAll(boundary);
        World world = world();
        if (world != null) {
            for (BlockPosition position : platformSnapshot.keySet()) {
                if (boundary.contains(new Column(position.x, position.z))) {
                    world.getBlockAt(position.x, position.y, position.z)
                            .setType(Material.AIR, false);
                }
            }
        }
        int layersRemoved = shrinkQueue.completeCurrent();
        layersRemoved =
                Math.min(
                        layersRemoved,
                        area.slot().getGameConfig().getMaxShrinkLevels() - shrinkLevel);
        shrinkLevel += Math.max(0, layersRemoved);
        String text =
                DodgeboltMessages.DODGEBOLT_SHRINK
                        .replace("%level%", String.valueOf(shrinkLevel))
                        .replace(
                                "%max%",
                                String.valueOf(area.slot().getGameConfig().getMaxShrinkLevels()));
        area.slot().audience().actionBar(text);
        // A queued shrink warns again in this same tick with its own cue.
        if (shrinkQueue.isEmpty())
            area.slot().audience().participantSound(Sound.BLOCK_ANVIL_LAND, 0.25F, 0.8F);
        area.updateScoreBar();
        if (shrinkQueue.isEmpty()
                || shrinkLevel >= area.slot().getGameConfig().getMaxShrinkLevels()) {
            cancelShrinkWarning();
        } else {
            prepareShrinkWarning();
            shrinkWarningTicks = 0;
            shrinkWarningSeconds = 3;
            shrinkWarningVisible = false;
            sendShrinkWarningActionBar(shrinkWarningSeconds);
        }
    }

    void cancelShrinkWarning() {
        shrinkQueue.clear();
        if (shrinkTask != null) shrinkTask.cancel();
        shrinkTask = null;
        setShrinkWarningVisible(false);
        shrinkWarningSnapshot.clear();
        pendingShrinkColumns.clear();
        shrinkWarningTicks = 0;
        shrinkWarningSeconds = 0;
        shrinkWarningVisible = false;
    }

    private void snapshotPlatform() {
        platformSnapshot.clear();
        activePlatformColumns.clear();
        World world = world();
        if (world == null) return;
        Vector min =
                Vector.getMinimum(
                        area.slot().getGameConfig().getPlatformPos1(),
                        area.slot().getGameConfig().getPlatformPos2());
        Vector max =
                Vector.getMaximum(
                        area.slot().getGameConfig().getPlatformPos1(),
                        area.slot().getGameConfig().getPlatformPos2());
        for (int x = min.getBlockX(); x <= max.getBlockX(); x++) {
            for (int y = min.getBlockY(); y <= max.getBlockY(); y++) {
                for (int z = min.getBlockZ(); z <= max.getBlockZ(); z++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (block.getType().isAir()) continue;
                    platformSnapshot.put(new BlockPosition(x, y, z), block.getBlockData().clone());
                    activePlatformColumns.add(new Column(x, z));
                }
            }
        }
    }

    private void restorePlatform() {
        World world = world();
        if (world == null) return;
        for (Map.Entry<BlockPosition, BlockData> entry : platformSnapshot.entrySet()) {
            BlockPosition p = entry.getKey();
            world.getBlockAt(p.x, p.y, p.z).setBlockData(entry.getValue(), false);
        }
        activePlatformColumns.clear();
        for (BlockPosition p : platformSnapshot.keySet())
            activePlatformColumns.add(new Column(p.x, p.z));
    }

    /**
     * The map's red and blue blocks are team-colour placeholders. The right side is authored in red
     * and the left side in blue, so command argument order also determines which team receives each
     * side.
     */
    private void applyFinalistColors(
            ChampionshipTeam rightChampionshipTeam, ChampionshipTeam leftChampionshipTeam) {
        World world = world();
        Vector areaPos1 = area.slot().getGameConfig().getAreaPos1();
        Vector areaPos2 = area.slot().getGameConfig().getAreaPos2();
        if (world == null
                || areaPos1 == null
                || areaPos2 == null
                || rightChampionshipTeam == null
                || leftChampionshipTeam == null) {
            area.logPlatform(
                    Level.WARNING,
                    MessageConfig.logText("logs.games.Dodgebolt.team-colors.tag"),
                    MessageConfig.logText("logs.games.Dodgebolt.team-colors.missing-requirements"));
            return;
        }

        Material rightConcrete = teamMaterial(rightChampionshipTeam, "_CONCRETE");
        Material rightCarpet = teamMaterial(rightChampionshipTeam, "_CARPET");
        Material leftConcrete = teamMaterial(leftChampionshipTeam, "_CONCRETE");
        Material leftCarpet = teamMaterial(leftChampionshipTeam, "_CARPET");
        if (rightConcrete == null
                || rightCarpet == null
                || leftConcrete == null
                || leftCarpet == null) {
            area.logPlatform(
                    Level.WARNING,
                    MessageConfig.logText("logs.games.Dodgebolt.team-colors.tag"),
                    MessageConfig.logText("logs.games.Dodgebolt.team-colors.unknown-color"));
            return;
        }

        Vector spectatorPos1 = area.slot().getGameConfig().getSpectatorAreaPos1();
        Vector spectatorPos2 = area.slot().getGameConfig().getSpectatorAreaPos2();
        Vector scanMin = Vector.getMinimum(areaPos1, areaPos2);
        Vector scanMax = Vector.getMaximum(areaPos1, areaPos2);
        if (spectatorPos1 != null && spectatorPos2 != null) {
            Vector spectatorMin = Vector.getMinimum(spectatorPos1, spectatorPos2);
            Vector spectatorMax = Vector.getMaximum(spectatorPos1, spectatorPos2);
            scanMin = Vector.getMinimum(scanMin, spectatorMin);
            scanMax = Vector.getMaximum(scanMax, spectatorMax);
        }
        int replacements =
                replaceFinalistColors(
                        world,
                        scanMin,
                        scanMax,
                        rightConcrete,
                        rightCarpet,
                        leftConcrete,
                        leftCarpet);
        area.logPlatform(
                Level.INFO,
                MessageConfig.logText("logs.games.Dodgebolt.team-colors.tag"),
                MessageConfig.logText(
                        "logs.games.Dodgebolt.team-colors.applied",
                        rightChampionshipTeam.getName(),
                        rightChampionshipTeam.getColorName(),
                        leftChampionshipTeam.getName(),
                        leftChampionshipTeam.getColorName(),
                        replacements));
    }

    private int replaceFinalistColors(
            @NotNull World world,
            @NotNull Vector pos1,
            @NotNull Vector pos2,
            @NotNull Material rightConcrete,
            @NotNull Material rightCarpet,
            @NotNull Material leftConcrete,
            @NotNull Material leftCarpet) {
        Vector min = Vector.getMinimum(pos1, pos2);
        Vector max = Vector.getMaximum(pos1, pos2);
        int replacements = 0;
        for (int x = min.getBlockX(); x <= max.getBlockX(); x++) {
            for (int y = min.getBlockY(); y <= max.getBlockY(); y++) {
                for (int z = min.getBlockZ(); z <= max.getBlockZ(); z++) {
                    Block block = world.getBlockAt(x, y, z);
                    Material replacement =
                            switch (block.getType()) {
                                case RED_CONCRETE -> rightConcrete;
                                case RED_CARPET -> rightCarpet;
                                case BLUE_CONCRETE -> leftConcrete;
                                case BLUE_CARPET -> leftCarpet;
                                default -> null;
                            };
                    if (replacement != null && replacement != block.getType()) {
                        originalColors.put(
                                new BlockPosition(x, y, z), block.getBlockData().clone());
                        block.setType(replacement, false);
                        replacements++;
                    }
                }
            }
        }
        return replacements;
    }

    private static @Nullable Material teamMaterial(
            @NotNull ChampionshipTeam team, @NotNull String suffix) {
        return Material.getMaterial(team.getColorName().toUpperCase(Locale.ROOT) + suffix);
    }

    private record BlockPosition(int x, int y, int z) {}

    record Column(int x, int z) {}
}
