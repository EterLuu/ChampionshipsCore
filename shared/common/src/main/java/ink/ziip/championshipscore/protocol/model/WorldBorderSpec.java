package ink.ziip.championshipscore.protocol.model;

import ink.ziip.championshipscore.protocol.GameType;

/** Diameters and pre-generation radii in blocks. A zero radius skips background generation. */
public record WorldBorderSpec(
        int overworldDiameter,
        int netherDiameter,
        int endDiameter,
        int overworldRadius,
        int netherRadius,
        int endRadius) {
    public WorldBorderSpec {
        validate(overworldDiameter, overworldRadius);
        validate(netherDiameter, netherRadius);
        validate(endDiameter, endRadius);
        // The arrival platform is centred on X=100 and extends through X=102.
        if (endDiameter < 206)
            throw new IllegalArgumentException("End border excludes arrival platform");
    }

    private static void validate(int diameter, int radius) {
        if (diameter < 1 || diameter > 59_999_968 || radius < 0 || radius > diameter / 2)
            throw new IllegalArgumentException(
                    "Invalid dimension diameter or pre-generation radius");
    }

    public static WorldBorderSpec defaults(GameType game) {
        return switch (game) {
            case BINGO -> new WorldBorderSpec(16_000, 16_000, 16_000, 384, 192, 0);
            case MINEHUNT -> new WorldBorderSpec(6_000, 2_000, 4_000, 384, 192, 0);
        };
    }
}
