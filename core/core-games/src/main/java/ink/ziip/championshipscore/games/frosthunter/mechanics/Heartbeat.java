package ink.ziip.championshipscore.games.frosthunter.mechanics;

/** Derived solely from the nearest living hunter's distance. */
public enum Heartbeat {
    SILENT(0, 0),
    DISTANT(24, 25),
    NEAR(14, 45),
    CLOSE(8, 65);

    private final int periodTicks;
    private final int intensityPercent;

    Heartbeat(int periodTicks, int intensityPercent) {
        this.periodTicks = periodTicks;
        this.intensityPercent = intensityPercent;
    }

    public static Heartbeat at(double distance) {
        if (distance < 0) return SILENT;
        if (distance <= 4) return CLOSE;
        if (distance <= 7) return NEAR;
        if (distance <= 10) return DISTANT;
        return SILENT;
    }

    public int periodTicks() {
        return periodTicks;
    }

    public int warningDistance(double edgeDistance) {
        return this == SILENT
                ? 0
                : (int) Math.ceil(Math.max(0, edgeDistance) * 100 / (100 - intensityPercent));
    }
}
