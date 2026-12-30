package ink.ziip.championshipscore.games.iamnotarobot.model;

import java.util.List;

public record SliderPuzzle(int row, List<Notch> notches) {
    public static final int LAST = 22;
    public static final int MAP_COLUMNS = 16, MAP_ROWS = 8;
    public static final double CORE_SIZE = MAP_COLUMNS * .14,
            TAB_SIZE = CORE_SIZE * .32,
            MARGIN = MAP_COLUMNS * .025,
            OUTLINE = MAP_COLUMNS * .005,
            PIECE_OUTLINE = .09;

    /** Fractional columns are used during the failed-attempt rebound. */
    public static double coreLeft(double column) {
        return MARGIN + column * (MAP_COLUMNS - 2 * MARGIN - CORE_SIZE) / LAST;
    }

    public static double coreTop(int row) {
        // Leave room for the tab, the stroke and a small offset shadow at the extreme rows.
        double inset = TAB_SIZE + MAP_COLUMNS * .01;
        return inset + (row - 1) * (MAP_ROWS - 2 * inset - CORE_SIZE) / 6;
    }

    public record Notch(int column, SliderShape shape) {}

    public SliderPuzzle {
        notches = List.copyOf(notches);
    }

    public Notch target() {
        return notches.getFirst();
    }
}
