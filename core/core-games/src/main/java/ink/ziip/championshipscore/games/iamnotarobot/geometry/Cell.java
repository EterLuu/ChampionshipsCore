package ink.ziip.championshipscore.games.iamnotarobot.geometry;

import ink.ziip.championshipscore.core.config.location.BlockBox;

import java.util.ArrayList;
import java.util.List;

public record Cell(int x, int y, int z) {
    public boolean at(int x, int y, int z) {
        return this.x == x && this.y == y && this.z == z;
    }

    static List<Cell> blocks(BlockBox box) {
        var cells = new ArrayList<Cell>();
        for (int x = box.minBlockX(); x <= box.maxBlockX(); x++)
            for (int y = box.minBlockY(); y <= box.maxBlockY(); y++)
                for (int z = box.minBlockZ(); z <= box.maxBlockZ(); z++)
                    cells.add(new Cell(x, y, z));
        return List.copyOf(cells);
    }
}
