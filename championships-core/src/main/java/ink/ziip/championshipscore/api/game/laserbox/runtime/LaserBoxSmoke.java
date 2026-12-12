package ink.ziip.championshipscore.api.game.laserbox.runtime;

import ink.ziip.championshipscore.api.game.laserbox.mechanics.SmokeExpansion;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.*;

import java.util.*;

/** One block snapshot survives until the last overlapping cloud has expired. */
final class LaserBoxSmoke {
    private record Cell(BlockData original, Set<UUID> owners) {}

    private final Map<Block, Cell> smokeOwners = new HashMap<>();
    private final Map<UUID, SmokeCloud> smokeClouds = new HashMap<>();

    private record SmokeCloud(
            UUID id,
            Location location,
            UUID owner,
            int start,
            int expires,
            SmokeExpansion expansion) {}

    void create(Location center, UUID owner, int tick) {
        List<Block> cells = new ArrayList<>();
        Block origin = center.getBlock();
        ArrayDeque<Block> queue = new ArrayDeque<>();
        Set<Block> seen = new HashSet<>();
        queue.add(origin);
        seen.add(origin);
        int[][] directions = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty() && cells.size() < 180) {
            Block block = queue.remove();
            int dx = block.getX() - origin.getX(),
                    dy = block.getY() - origin.getY(),
                    dz = block.getZ() - origin.getZ();
            if (dx * dx / 9D + dy * dy / 4D + dz * dz / 9D > 1.0D) continue;
            if ((!block.isPassable() && !smokeOwners.containsKey(block)) || block.isLiquid())
                continue;
            cells.add(block);
            for (int[] direction : directions) {
                Block next = block.getRelative(direction[0], direction[1], direction[2]);
                if (seen.add(next)) queue.add(next);
            }
        }
        UUID id = UUID.randomUUID();
        smokeClouds.put(
                id,
                new SmokeCloud(
                        id, center.clone(), owner, tick, tick + 400, new SmokeExpansion(cells)));
    }

    boolean contains(Player player) {
        Location location = player.getLocation();
        for (Block block : smokeOwners.keySet()) {
            if (block.getWorld().equals(location.getWorld())
                    && block.getLocation().distanceSquared(location) <= 6.25D) return true;
        }
        return false;
    }

    void tick(int tick) {
        for (SmokeCloud cloud : List.copyOf(smokeClouds.values())) {
            int age = tick - cloud.start();
            if (age >= cloud.expires() - cloud.start()) {
                removeSmoke(cloud);
                continue;
            }
            int count = Math.min(cloud.expansion().cells().size(), Math.max(1, age * 3));
            cloud.expansion()
                    .expand(
                            count,
                            block -> {
                                if ((!block.isPassable() && !smokeOwners.containsKey(block))
                                        || block.isLiquid()) return false;
                                occupy(block, cloud.id());
                                return true;
                            });
            if (tick % 5 == 0)
                cloud.location()
                        .getWorld()
                        .spawnParticle(
                                Particle.SNOWFLAKE,
                                cloud.location().clone().add(0, 1, 0),
                                12,
                                1.5,
                                1,
                                1.5,
                                .01);
        }
    }

    private void removeSmoke(SmokeCloud cloud) {
        smokeClouds.remove(cloud.id());
        for (Block block : cloud.expansion().cells()) {
            release(block, cloud.id());
        }
    }

    void occupy(Block block, UUID owner) {
        var cell =
                smokeOwners.computeIfAbsent(
                        block,
                        ignored -> {
                            var original = block.getBlockData().clone();
                            block.setType(Material.POWDER_SNOW, false);
                            return new Cell(original, new HashSet<>());
                        });
        cell.owners().add(owner);
    }

    void release(Block block, UUID owner) {
        var cell = smokeOwners.get(block);
        if (cell == null || !cell.owners().remove(owner) || !cell.owners().isEmpty()) return;
        smokeOwners.remove(block);
        if (block.getType() == Material.POWDER_SNOW) block.setBlockData(cell.original(), false);
    }

    void forget(UUID id) {
        for (SmokeCloud cloud : List.copyOf(smokeClouds.values()))
            if (cloud.owner().equals(id)) removeSmoke(cloud);
    }

    void clear() {
        for (SmokeCloud cloud : List.copyOf(smokeClouds.values())) removeSmoke(cloud);
        smokeClouds.clear();
        smokeOwners.clear();
    }
}
