package ink.ziip.championshipscore.core.game.spatial;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** Position geometry used by lobby returns, map capture and batch teleports. */
public final class TeleportPositions {
    private TeleportPositions() {}

    private static final int LOBBY_SLOTS = 80;

    public static Location getScatteredLobbyLocation(
            @Nullable Location lobby, @NotNull Player player) {
        if (lobby == null || lobby.getWorld() == null) return lobby;
        int first = Math.floorMod(player.getUniqueId().hashCode(), LOBBY_SLOTS);
        for (int i = 0; i < LOBBY_SLOTS; i++) {
            var point =
                    ground(getCollisionSafeTeleportLocation(lobby, (first + i) % LOBBY_SLOTS + 1));
            if (point != null && unoccupied(point, player)) return point;
        }
        var centre = ground(lobby);
        return centre == null ? lobby : centre;
    }

    /** Search only resident chunks. Use the support surface, including fractional slab heights. */
    public static @Nullable Location ground(@Nullable Location point) {
        if (point == null || point.getWorld() == null) return null;
        var world = point.getWorld();
        int x = point.getBlockX(), z = point.getBlockZ();
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return null;
        int low = Math.max(world.getMinHeight(), point.getBlockY() - 6);
        for (int y = Math.min(world.getMaxHeight() - 3, point.getBlockY() + 1); y >= low; y--) {
            var floor = world.getBlockAt(x, y, z);
            if (!floor.isSolid() || floor.isLiquid()) continue;
            var box = floor.getBoundingBox();
            if (box.getMaxY() <= y
                    || box.getMaxY() > y + 1
                    || point.getX() < box.getMinX()
                    || point.getX() > box.getMaxX()
                    || point.getZ() < box.getMinZ()
                    || point.getZ() > box.getMaxZ()) continue;
            if (!clear(world.getBlockAt(x, y + 1, z)) || !clear(world.getBlockAt(x, y + 2, z)))
                continue;
            var landing = point.clone();
            landing.setY(box.getMaxY());
            return landing;
        }
        return null;
    }

    private static boolean clear(Block block) {
        return block.isPassable() && !block.isLiquid();
    }

    static boolean grounded(Location point) {
        var surface = ground(point);
        return surface != null && Math.abs(point.getY() - surface.getY()) < 1e-5;
    }

    static boolean unoccupied(Location spot, Player player) {
        for (var other : spot.getWorld().getPlayers()) {
            if (other == player || !other.isOnline()) continue;
            var pos = other.getLocation();
            double dx = pos.getX() - spot.getX(), dz = pos.getZ() - spot.getZ();
            if (dx * dx + dz * dz < 0.36) return false;
        }
        return true;
    }

    /**
     * Returns a deterministic nearby slot for a batch teleport. A shared target is still used as
     * the anchor, but each player receives a separate square-spiral slot so Bukkit's entity
     * collision resolution cannot launch a group that was teleported on top of itself.
     */
    public static Location getCollisionSafeTeleportLocation(@NotNull Location anchor, int index) {
        Location result = anchor.clone();
        if (index <= 0) return result;

        int remaining = index - 1;
        int ring = 1;
        while (remaining >= ring * 8) {
            remaining -= ring * 8;
            ring++;
        }
        int side = remaining / (ring * 2);
        int offset = remaining % (ring * 2);
        int x;
        int z;
        switch (side) {
            case 0 -> {
                x = -ring + offset;
                z = -ring;
            }
            case 1 -> {
                x = ring;
                z = -ring + offset;
            }
            case 2 -> {
                x = ring - offset;
                z = ring;
            }
            default -> {
                x = -ring;
                z = ring - offset;
            }
        }
        result.add(x * 1.25D, 0D, z * 1.25D);
        return result;
    }

    /**
     * Allocates stable personal spawns on the actual floor of a team's workspace. Prefer a
     * four-by-two-block rectangle, shifting it onto nearby clear floor when the anchor is beside a
     * counter or portal. Offline members reserve their positions too. Call once per round and
     * retain the returned assignments in the owning game state.
     */
    public static Map<UUID, Location> getTeamSpawnLocations(
            @NotNull Location anchor,
            @NotNull Collection<UUID> participants,
            @NotNull Predicate<Location> insideWorkspace) {
        List<UUID> members = participants.stream().distinct().sorted().toList();
        if (members.isEmpty()) return Map.of();
        Location center = centerOnBlock(anchor);
        List<Location> cells = new ArrayList<>();
        for (int z = -4; z <= 4; z++)
            for (int x = -4; x <= 4; x++) cells.add(center.clone().add(x, 0, z));
        cells.sort(Comparator.comparingDouble(center::distanceSquared));
        List<Location> safe =
                cells.stream()
                        .filter(insideWorkspace)
                        .filter(TeleportPositions::isSafeTeamSpawn)
                        .toList();
        int heading = Math.floorMod(Math.round(anchor.getYaw() / 90F), 4);
        int forwardX = heading == 1 ? -1 : heading == 3 ? 1 : 0;
        int forwardZ = heading == 0 ? 1 : heading == 2 ? -1 : 0;
        List<Location> positions = new ArrayList<>();
        for (Location candidate : cells) {
            List<Location> rectangle = new ArrayList<>();
            for (int forward : new int[] {1, -1})
                for (int lateral : new int[] {-2, 2})
                    rectangle.add(
                            candidate
                                    .clone()
                                    .add(
                                            forwardX * forward + forwardZ * lateral,
                                            0,
                                            forwardZ * forward - forwardX * lateral));
            if (safe.containsAll(rectangle)) {
                positions.addAll(rectangle);
                break;
            }
        }
        // Narrow/custom platforms and teams larger than four still use distinct supported cells.
        for (Location candidate : safe) {
            if (positions.size() >= members.size()) break;
            if (!positions.contains(candidate)) positions.add(candidate);
        }
        if (positions.size() < members.size())
            throw new IllegalStateException("Not enough safe team spawn positions near " + anchor);
        Map<UUID, Location> result = new LinkedHashMap<>();
        for (int index = 0; index < members.size(); index++)
            result.put(members.get(index), positions.get(index));
        return result;
    }

    /** Zero-based slot centres include both ends of even rows, including both corners of row 8. */
    public static double lateralOffset(int column, int columns, double spacing) {
        if (column < 0 || column >= columns)
            throw new IllegalArgumentException("Column outside start grid");
        return (column - (columns - 1) * .5) * spacing;
    }

    private static boolean isSafeTeamSpawn(Location spot) {
        if (spot.getWorld() == null) return false;
        Block feet = spot.getBlock();
        Block head = feet.getRelative(0, 1, 0);
        Block floor = feet.getRelative(0, -1, 0);
        if (!feet.isPassable()
                || !head.isPassable()
                || feet.isLiquid()
                || head.isLiquid()
                || !floor.isSolid()) return false;
        for (Block block : List.of(floor, feet, head))
            if (SpawnScatterUtil.unsafe(block)) return false;
        var support = floor.getBoundingBox();
        return Math.abs(support.getMaxY() - spot.getY()) < 1e-6
                && support.getMinX() <= spot.getX() - 0.3D
                && support.getMaxX() >= spot.getX() + 0.3D
                && support.getMinZ() <= spot.getZ() - 0.3D
                && support.getMaxZ() >= spot.getZ() + 0.3D;
    }

    /**
     * Aligns a player-captured point with the horizontal centre of the block they occupy. Height
     * and view direction deliberately remain untouched, because spawn surfaces may be slabs or
     * otherwise sit between whole Y coordinates.
     */
    public static Location centerOnBlock(@NotNull Location location) {
        Location centered = location.clone();
        centered.setX(location.getBlockX() + 0.5D);
        centered.setZ(location.getBlockZ() + 0.5D);
        return centered;
    }
}
