package ink.ziip.championshipscore.games.laser.model;

import ink.ziip.championshipscore.core.game.model.LaserEquipment;

import org.bukkit.Material;

import java.util.Locale;

/**
 * Shared laser weapons. Damage is expressed against a 100 point combat pool, independent of
 * Minecraft attack damage, so that every weapon uses the same ray-trace and damage model.
 *
 * <p>Players are only tracked within 48 blocks, so each weapon owns one band inside that distance:
 * shotgun point blank, SMG close, rifle and machine gun midrange, sniper long. Only a sniper
 * headshot eliminates a full-health player with a single ray.
 */
public enum LaserGun {
    SNIPER(LaserEquipment.SNIPER, 3, 60, 1.5, 80, 0.1, 0.0, 85, 150, 55, 0, 0.96, 2.0, 10.0),
    RIFLE(LaserEquipment.RIFLE, 12, 50, 5.25, 80, 0.9, 0.0, 34, 55, 22, 20, 0.55, 1.8, 8.0),
    SMG(LaserEquipment.SMG, 35, 40, 15, 80, 1.8, 0.45, 18, 27, 11, 10, 0.30, 0.9, 6.0),
    MACHINE(LaserEquipment.MACHINE, 60, 70, 10, 80, 2.2, 0.6, 20, 30, 14, 20, 0.70, 3.0, 10.0),
    SHOTGUN(LaserEquipment.SHOTGUN, 6, 50, 2.5, 20, 4.5, 4.5, 17, 21, 12, 6, 0.30, 1.0, 18.0);

    private final String id;
    private final Material material;
    private final int magazine;
    private final int reloadTicks;
    private final double shotsPerSecond;
    private final int range;
    private final double spreadDegrees;
    private final double firstShotSpreadDegrees;
    private final double bodyDamage;
    private final double headDamage;
    private final double legDamage;
    private final double falloffStart;
    private final double minimumFalloff;
    private final double movingSpread;
    private final double airborneSpread;

    LaserGun(
            LaserEquipment equipment,
            int magazine,
            int reloadTicks,
            double shotsPerSecond,
            int range,
            double spreadDegrees,
            double firstShotSpreadDegrees,
            double bodyDamage,
            double headDamage,
            double legDamage,
            double falloffStart,
            double minimumFalloff,
            double movingSpread,
            double airborneSpread) {
        this.id = equipment.id();
        this.material = equipment.material();
        this.magazine = magazine;
        this.reloadTicks = reloadTicks;
        this.shotsPerSecond = shotsPerSecond;
        this.range = range;
        this.spreadDegrees = spreadDegrees;
        this.firstShotSpreadDegrees = firstShotSpreadDegrees;
        this.bodyDamage = bodyDamage;
        this.headDamage = headDamage;
        this.legDamage = legDamage;
        this.falloffStart = falloffStart;
        this.minimumFalloff = minimumFalloff;
        this.movingSpread = movingSpread;
        this.airborneSpread = airborneSpread;
    }

    public String id() {
        return id;
    }

    public Material material() {
        return material;
    }

    public int magazine() {
        return magazine;
    }

    public int reloadTicks() {
        return reloadTicks;
    }

    public double shotsPerSecond() {
        return shotsPerSecond;
    }

    /** Nominal interval at 20 TPS; fractional deadlines retain the requested long-term cadence. */
    public double fireIntervalTicks() {
        return 20.0D / shotsPerSecond;
    }

    public int range() {
        return range;
    }

    public double spreadDegrees() {
        return spreadDegrees;
    }

    /**
     * Returns the spread for a shot in a continuous burst. The first three follow-up shots ramp
     * from first-shot accuracy to the weapon's normal maximum spread.
     */
    public double spreadDegrees(int burstShot) {
        if (this == SHOTGUN || burstShot >= 3) return spreadDegrees;
        if (burstShot <= 0) return firstShotSpreadDegrees;
        double progress = burstShot / 3.0D;
        return firstShotSpreadDegrees + (spreadDegrees - firstShotSpreadDegrees) * progress;
    }

    /**
     * Returns the spread while crouching. The machine gun is intentionally steadier in this stance
     * so that crouching gives it a stronger sustained-fire role than the other weapons.
     */
    public double crouchedSpread(double burstSpread) {
        return burstSpread * (this == MACHINE ? 0.55D : 0.70D);
    }

    /** Degrees added while moving; absolute, so precise weapons cannot shrug it off. */
    public double movingSpreadDegrees() {
        return movingSpread;
    }

    /** Degrees added while jumping or falling. */
    public double airborneSpreadDegrees() {
        return airborneSpread;
    }

    /** Deterministic upward kick applied after the first shot in a burst. */
    public double recoilPitchDegrees(int burstShot) {
        if (burstShot <= 0 || this == SNIPER || this == SHOTGUN) return 0.0D;
        return switch (this) {
            case RIFLE -> Math.min(0.12D * burstShot, 0.72D);
            case SMG -> Math.min(0.10D * burstShot, 0.60D);
            case MACHINE -> Math.min(0.15D * burstShot, 0.90D);
            default -> 0.0D;
        };
    }

    /** Deterministic horizontal kick pattern; random inaccuracy is applied separately. */
    public double recoilYawDegrees(int burstShot) {
        if (burstShot <= 0 || this == SNIPER || this == SHOTGUN) return 0.0D;
        int index = burstShot - 1;
        return switch (this) {
            case RIFLE ->
                    switch (index % 4) {
                        case 0 -> 0.06D;
                        case 1 -> -0.08D;
                        case 2 -> 0.09D;
                        default -> -0.10D;
                    };
            case SMG ->
                    switch (index % 5) {
                        case 0 -> 0.12D;
                        case 1 -> -0.16D;
                        case 2 -> 0.20D;
                        case 3 -> -0.16D;
                        default -> 0.12D;
                    };
            case MACHINE ->
                    switch (index % 5) {
                        case 0 -> 0.16D;
                        case 1 -> -0.24D;
                        case 2 -> 0.28D;
                        case 3 -> -0.28D;
                        default -> 0.20D;
                    };
            default -> 0.0D;
        };
    }

    public int pellets() {
        return this == SHOTGUN ? 8 : 1;
    }

    public double damage(HitRegion region, double distance) {
        double base =
                switch (region) {
                    case HEAD -> headDamage;
                    case LEGS -> legDamage;
                    case BODY -> bodyDamage;
                };
        double fraction =
                Math.clamp((distance - falloffStart) / (range - falloffStart), 0.0D, 1.0D);
        double falloff = 1.0D - (1.0D - minimumFalloff) * fraction;
        return base * falloff;
    }

    public static LaserGun fromId(String value) {
        if (value == null) return null;
        String id = value.startsWith("gun:") ? value.substring(4) : value;
        for (LaserGun gun : values()) if (gun.id.equalsIgnoreCase(id)) return gun;
        return null;
    }

    public static LaserGun fromMaterial(Material material) {
        if (material == null) return null;
        for (LaserGun gun : values()) if (gun.material == material) return gun;
        return null;
    }

    @Override
    public String toString() {
        return id.toUpperCase(Locale.ROOT);
    }

    public enum HitRegion {
        HEAD,
        BODY,
        LEGS
    }
}
