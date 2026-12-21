package ink.ziip.championshipscore.protocol.minehunt;

/** Frozen gameplay parameters. Sizes use blocks, time uses the unit in the accessor name. */
public record MineHuntSettings(
        int hunterFreezeSeconds,
        int disconnectGraceSeconds,
        double bedExplosionMultiplier,
        double lavaDamageMultiplier,
        double piglinPearlChance,
        int runnerRingRadius,
        int runnerRingJitter,
        int hunterCenterScatterRadius,
        int compassIntervalTicks,
        int verticalThreshold) {
    public MineHuntSettings {
        if (hunterFreezeSeconds < 0
                || disconnectGraceSeconds < 0
                || compassIntervalTicks <= 0
                || verticalThreshold < 0)
            throw new IllegalArgumentException("Invalid MineHunt timing or compass threshold");
        if (!Double.isFinite(bedExplosionMultiplier)
                || bedExplosionMultiplier < 0
                || !Double.isFinite(lavaDamageMultiplier)
                || lavaDamageMultiplier < 0
                || !Double.isFinite(piglinPearlChance)
                || piglinPearlChance < 0
                || piglinPearlChance > 1)
            throw new IllegalArgumentException("Invalid MineHunt damage or barter rate");
        if (runnerRingRadius < 1
                || runnerRingJitter < 0
                || runnerRingJitter > runnerRingRadius
                || hunterCenterScatterRadius < 0
                || (long) runnerRingRadius + runnerRingJitter > 29999984
                || hunterCenterScatterRadius > 29999984)
            throw new IllegalArgumentException("Invalid MineHunt scatter radius");
    }

    public static MineHuntSettings defaults() {
        return defaults(30);
    }

    static MineHuntSettings defaults(int freeze) {
        return new MineHuntSettings(freeze, 60, .3, .7, .15, 180, 24, 8, 20, 12);
    }
}
