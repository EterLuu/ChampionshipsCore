package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Removes a configured map cuboid over the first three seconds of the final countdown. */
public final class CountdownBlockDisappearance {
    public static final int MAX_SELECTION_VOLUME = 250_000;
    private static final int DURATION_TICKS = 60;

    private final RuntimePlugin plugin;
    private final SlotLifecycle<?> instance;
    private final List<BlockState> snapshots = new ArrayList<>();
    private final Set<UUID> virtualViewers = new LinkedHashSet<>();
    private boolean virtualOnly;
    private BukkitTask task;
    private long generation;

    CountdownBlockDisappearance(@NotNull RuntimePlugin plugin, @NotNull SlotLifecycle<?> instance) {
        this.plugin = plugin;
        this.instance = instance;
    }

    void start(int countdownSeconds) {
        restore();
        BaseGameConfig config = instance.getGameConfig();
        Vector[] bounds = instance.getCountdownBlockDisappearanceBounds();
        if (bounds == null || bounds[0] == null || bounds[1] == null) return;

        World world =
                instance.getSpectatorSpawnLocation() == null
                        ? null
                        : instance.getSpectatorSpawnLocation().getWorld();
        if (world == null) return;

        int minX = Math.min(bounds[0].getBlockX(), bounds[1].getBlockX());
        int maxX = Math.max(bounds[0].getBlockX(), bounds[1].getBlockX());
        int minY = Math.min(bounds[0].getBlockY(), bounds[1].getBlockY());
        int maxY = Math.max(bounds[0].getBlockY(), bounds[1].getBlockY());
        int minZ = Math.min(bounds[0].getBlockZ(), bounds[1].getBlockZ());
        int maxZ = Math.max(bounds[0].getBlockZ(), bounds[1].getBlockZ());
        long volume = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        if (volume <= 0 || volume > MAX_SELECTION_VOLUME) {
            instance.logGame(
                    java.util.logging.Level.WARNING,
                    MessageConfig.logText("logs.games.TGTTOS.countdown-blocks.tag"),
                    MessageConfig.logText(
                            "logs.games.TGTTOS.countdown-blocks.volume-limit-exceeded",
                            volume,
                            MAX_SELECTION_VOLUME));
            return;
        }

        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockState state = world.getBlockAt(x, y, z).getState();
                    if (!isAir(state.getType())) snapshots.add(state);
                }
            }
        }
        if (snapshots.isEmpty()) return;
        virtualOnly = instance.sharesOverlappingTrackCoordinates();

        Mode mode = Mode.parse(config.getCountdownBlockDisappearanceMode());
        if (mode == Mode.DIRECT) {
            removeRange(0, snapshots.size());
            return;
        }

        if (mode == Mode.RANDOM) {
            snapshots.sort(
                    Comparator.comparingInt(BlockState::getX)
                            .thenComparingInt(BlockState::getY)
                            .thenComparingInt(BlockState::getZ));
            java.util.Collections.shuffle(snapshots, ThreadLocalRandom.current());
        } else {
            int axisMin =
                    switch (mode) {
                        case DOOR_EAST_WEST -> minX;
                        case DOOR_NORTH_SOUTH -> minZ;
                        default -> minY;
                    };
            int axisMax =
                    switch (mode) {
                        case DOOR_EAST_WEST -> maxX;
                        case DOOR_NORTH_SOUTH -> maxZ;
                        default -> maxY;
                    };
            snapshots.sort(
                    Comparator.comparingInt(
                                    (BlockState state) ->
                                            doorDistance(axisValue(mode, state), axisMin, axisMax))
                            .thenComparingInt(BlockState::getX)
                            .thenComparingInt(BlockState::getY)
                            .thenComparingInt(BlockState::getZ));
        }

        int ticks = Math.max(1, Math.min(DURATION_TICKS, Math.max(1, countdownSeconds) * 20));
        final int[] elapsed = {0};
        final int[] removed = {0};
        final int duration = ticks;
        final boolean doorMode =
                mode == Mode.DOOR_EAST_WEST
                        || mode == Mode.DOOR_NORTH_SOUTH
                        || mode == Mode.DOOR_VERTICAL;
        final int doorAxisMin =
                switch (mode) {
                    case DOOR_EAST_WEST -> minX;
                    case DOOR_NORTH_SOUTH -> minZ;
                    default -> minY;
                };
        final int doorAxisMax =
                switch (mode) {
                    case DOOR_EAST_WEST -> maxX;
                    case DOOR_NORTH_SOUTH -> maxZ;
                    default -> maxY;
                };
        final int doorLayerCount = doorDistance(doorAxisMax, doorAxisMin, doorAxisMax) + 1;
        long request = generation;
        long gameGeneration = instance.captureGameGeneration();
        task =
                Bukkit.getScheduler()
                        .runTaskTimer(
                                plugin,
                                () -> {
                                    if (request != generation) return;
                                    if (gameGeneration != instance.captureGameGeneration()
                                            || instance.isDisposed()
                                            || !plugin.isLoaded()
                                            || !plugin.isEnabled()) {
                                        cancelTask();
                                        return;
                                    }
                                    if (elapsed[0] >= duration) {
                                        cancelTask();
                                        return;
                                    }
                                    int target;
                                    if (doorMode) {
                                        int targetDistance =
                                                (int)
                                                                Math.ceil(
                                                                        (double) doorLayerCount
                                                                                * (elapsed[0] + 1)
                                                                                / duration)
                                                        - 1;
                                        target = removed[0];
                                        while (target < snapshots.size()) {
                                            BlockState state = snapshots.get(target);
                                            int axis = axisValue(mode, state);
                                            if (doorDistance(axis, doorAxisMin, doorAxisMax)
                                                    > targetDistance) break;
                                            target++;
                                        }
                                    } else {
                                        target =
                                                (int)
                                                        Math.ceil(
                                                                (double) snapshots.size()
                                                                        * (elapsed[0] + 1)
                                                                        / duration);
                                    }
                                    removeRange(removed[0], target);
                                    removed[0] = target;
                                    elapsed[0]++;
                                    if (target >= snapshots.size()) cancelTask();
                                },
                                0L,
                                1L);
    }

    /** Restore the captured map state before the next run or before an instance is unloaded. */
    void restore() {
        cancelTask();
        if (virtualOnly) {
            if (!snapshots.isEmpty()) {
                List<BlockState> restoreStates = List.copyOf(snapshots);
                for (UUID id : List.copyOf(virtualViewers)) {
                    Player viewer = plugin.getServer().getPlayer(id);
                    if (viewer != null
                            && viewer.isOnline()
                            && viewer.getWorld().equals(restoreStates.getFirst().getWorld()))
                        viewer.sendBlockChanges(restoreStates);
                }
            }
            virtualViewers.clear();
            virtualOnly = false;
            snapshots.clear();
            return;
        }
        for (BlockState state : snapshots) {
            World world = state.getWorld();
            if (world != null && Bukkit.getWorld(world.getUID()) != null) state.update(true, false);
        }
        snapshots.clear();
    }

    void cancel() {
        cancelTask();
    }

    private void removeRange(int fromInclusive, int toExclusive) {
        int from = Math.max(0, Math.min(fromInclusive, snapshots.size()));
        int limit = Math.max(from, Math.min(toExclusive, snapshots.size()));
        if (from >= limit) return;
        if (virtualOnly) {
            List<BlockState> cleared = new ArrayList<>(limit - from);
            World world = null;
            for (int index = from; index < limit; index++) {
                BlockState state = snapshots.get(index);
                if (state.getWorld() == null) continue;
                world = state.getWorld();
                BlockState air = state.copy();
                air.setType(Material.AIR);
                cleared.add(air);
            }
            if (world == null || cleared.isEmpty()) return;
            for (UUID id : audienceIds()) {
                Player viewer = plugin.getServer().getPlayer(id);
                if (viewer != null && viewer.isOnline() && viewer.getWorld().equals(world)) {
                    virtualViewers.add(id);
                    viewer.sendBlockChanges(cleared);
                }
            }
            return;
        }
        for (int index = from; index < limit; index++) {
            BlockState state = snapshots.get(index);
            if (state.getWorld() != null)
                state.getWorld()
                        .getBlockAt(state.getX(), state.getY(), state.getZ())
                        .setType(Material.AIR, false);
        }
    }

    void releaseViewer(Player player) {
        if (!virtualViewers.remove(player.getUniqueId()) || snapshots.isEmpty()) return;
        if (player.isOnline() && player.getWorld().equals(snapshots.getFirst().getWorld()))
            player.sendBlockChanges(List.copyOf(snapshots));
    }

    private Set<UUID> audienceIds() {
        Set<UUID> ids = new LinkedHashSet<>();
        ids.addAll(instance.getParticipantUniqueIds());
        ids.addAll(instance.getSpectatorUniqueIds());
        return ids;
    }

    private static boolean isAir(Material type) {
        return type == null
                || type == Material.AIR
                || type == Material.CAVE_AIR
                || type == Material.VOID_AIR;
    }

    private void cancelTask() {
        generation++;
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private static int doorDistance(int axis, int min, int max) {
        int size = max - min + 1;
        int centerWidth = size % 2 == 0 ? 2 : 3;
        int centerMin = min + (size - centerWidth) / 2;
        int centerMax = centerMin + centerWidth - 1;
        if (axis < centerMin) return centerMin - axis;
        if (axis > centerMax) return axis - centerMax;
        return 0;
    }

    private static int axisValue(Mode mode, BlockState state) {
        return switch (mode) {
            case DOOR_EAST_WEST -> state.getX();
            case DOOR_NORTH_SOUTH -> state.getZ();
            default -> state.getY();
        };
    }

    private enum Mode {
        RANDOM,
        DOOR_EAST_WEST,
        DOOR_NORTH_SOUTH,
        DOOR_VERTICAL,
        DIRECT;

        static Mode parse(@Nullable String value) {
            if (value == null) return RANDOM;
            if ("DOOR_HORIZONTAL".equalsIgnoreCase(value)) return DOOR_EAST_WEST;
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return RANDOM;
            }
        }
    }

    void finishNow() {
        cancelTask();
        removeRange(0, snapshots.size());
    }
}
