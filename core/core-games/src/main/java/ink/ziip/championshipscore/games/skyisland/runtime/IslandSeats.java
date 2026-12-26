package ink.ziip.championshipscore.games.skyisland.runtime;

import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;

import java.util.List;

public final class IslandSeats {
    private IslandSeats() {}

    public static List<Location> seats(Location center, boolean cage) {
        boolean effectiveCage = cage && !open(center);
        var seats = new java.util.ArrayList<Location>();
        for (int i = 0; i < 4; i++) {
            int dx = i % 2 == 0 ? -1 : 1, dz = i < 2 ? -1 : 1;
            seats.add(seat(center, dx, dz, effectiveCage));
        }
        return seats;
    }

    private static Location seat(Location center, int dx, int dz, boolean cage) {
        Location corner = center.clone().add(dx, 0, dz);
        if (safe(corner, cage)) return corner;
        Location side = dx == dz ? center.clone().add(dx, 0, 0) : center.clone().add(0, 0, dz);
        if (safe(side, cage)) return side;
        Location middle = center.clone();
        if (safe(middle, cage)) return middle;
        throw new IllegalArgumentException("team-spawn-points: unsafe landing");
    }

    private static boolean safe(Location at, boolean cage) {
        var feet = at.getBlock();
        if (!clear(feet) || !clear(feet.getRelative(0, 1, 0))) return false;
        var floor = feet.getRelative(0, -1, 0);
        if (!support(floor)) return false;
        if (!cage) return true;
        if (floor.getType() != Material.GLASS) return false;
        for (int down = 2; down <= 5; down++) {
            var below = feet.getRelative(0, -down, 0);
            if (support(below) && below.getType() != Material.GLASS) return true;
            if (!clear(below)) return false;
        }
        return false;
    }

    private static boolean support(Block b) {
        return b.isSolid() && !SpawnScatterUtil.unsafe(b);
    }

    private static boolean clear(Block b) {
        return b.isPassable() && !SpawnScatterUtil.unsafe(b);
    }

    static boolean open(Location spawn) {
        for (int x = -2; x <= 2; x++)
            for (int z = -2; z <= 2; z++)
                for (int y = -1; y <= 2; y++)
                    if (spawn.clone().add(x, y, z).getBlock().getType() == Material.GLASS)
                        return false;
        return true;
    }
}
