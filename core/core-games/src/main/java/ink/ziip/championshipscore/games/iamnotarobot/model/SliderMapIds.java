package ink.ziip.championshipscore.games.iamnotarobot.model;

import ink.ziip.championshipscore.games.iamnotarobot.geometry.SliderHall;
import ink.ziip.championshipscore.platform.bukkit.map.VirtualMapIds;

public final class SliderMapIds {
    public static final int TILES = SliderHall.MAP_ROWS * SliderHall.MAP_COLUMNS;
    public static final int COUNT = SliderHall.values().length * 2 * TILES;

    private SliderMapIds() {}

    public static int index(SliderHall station, int round, int tile) {
        return (2 * station.ordinal() + round - 1) * TILES + tile;
    }

    public static int id(int slot) {
        return VirtualMapIds.SLIDER_BASE + java.util.Objects.checkIndex(slot, COUNT);
    }
}
