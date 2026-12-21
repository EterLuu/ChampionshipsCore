package ink.ziip.championshipscore.minehunt.rules.tracking;

/** Only a synthetic planar offset and coarse hints cross the player-facing boundary. */
public final class CompassVectorQuantizer {
    private CompassVectorQuantizer() {}

    public enum Tier {
        VERY_CLOSE(100, 64, 50),
        CLOSE(400, 32, 200),
        FAR(1000, 16, 500),
        VERY_FAR(2000, 12, 800),
        EXTREME(Double.POSITIVE_INFINITY, 8, 1500);
        private final double limit;
        private final int sectors;
        private final double length;

        Tier(double limit, int sectors, double length) {
            this.limit = limit;
            this.sectors = sectors;
            this.length = length;
        }
    }

    public enum Vertical {
        ABOVE,
        BELOW,
        LEVEL
    }

    public enum Source {
        LIVE,
        PORTAL,
        UNAVAILABLE
    }

    public record Guidance(double offsetX, double offsetZ, Tier tier, Vertical vertical) {}

    public static Source resolve(String hunterWorld, String runnerWorld, boolean hasDepartureHere) {
        if (hunterWorld.equals(runnerWorld)) return Source.LIVE;
        return hasDepartureHere ? Source.PORTAL : Source.UNAVAILABLE;
    }

    public static Guidance quantize(double dx, double dy, double dz, int verticalThreshold) {
        if (!Double.isFinite(dx)
                || !Double.isFinite(dy)
                || !Double.isFinite(dz)
                || verticalThreshold < 0)
            throw new IllegalArgumentException("Invalid displacement or vertical threshold");
        double distance = Math.hypot(dx, dz);
        Tier tier = Tier.EXTREME;
        for (var candidate : Tier.values())
            if (distance < candidate.limit) {
                tier = candidate;
                break;
            }
        var vertical =
                dy > verticalThreshold
                        ? Vertical.ABOVE
                        : dy < -verticalThreshold ? Vertical.BELOW : Vertical.LEVEL;
        double step = 2 * Math.PI / tier.sectors;
        double angle = step * Math.round(Math.atan2(dz, dx) / step);
        return new Guidance(
                Math.cos(angle) * tier.length, Math.sin(angle) * tier.length, tier, vertical);
    }
}
