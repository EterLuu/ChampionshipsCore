package ink.ziip.championshipscore.games.laser.mechanics;

import ink.ziip.championshipscore.games.laser.model.LaserGun;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.KineticWeapon;
import io.papermc.paper.datacomponent.item.UseEffects;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/** Shared weapon behaviour for LaserBox and LaserShowdown; match rules remain game-owned. */
public final class LaserGunMechanics {
    public static final int AIM_INPUT_GRACE_TICKS = 7;
    private static final double SNIPER_HIP_FIRE_SPREAD_DEGREES = 6.0D;
    private static final double SNIPER_SCOPED_FACTOR = 0.25D;

    /** Lower edge of the critical head box, as a fraction of the current bounding-box height. */
    private static final double HEAD_BASE = 0.80D;

    /** Slightly narrower than the drawn 0.47 block head, and well inside the 0.6 block hitbox. */
    private static final double HEAD_HALF_WIDTH = 0.20D;

    private static final double LEG_TOP = 0.35D;

    private LaserGunMechanics() {}

    public static boolean automatic(LaserGun gun) {
        return gun == LaserGun.SMG || gun == LaserGun.MACHINE;
    }

    /** Retains normal tick rounding without accumulating catch-up shots after late input. */
    public static double nextShot(int now, Double deadline, LaserGun gun) {
        double base =
                deadline != null && now - deadline < Math.max(1.0D, gun.fireIntervalTicks() / 2.0D)
                        ? deadline
                        : now;
        return base + gun.fireIntervalTicks();
    }

    public static int slownessAmplifier(LaserGun gun, boolean aiming) {
        if (gun == LaserGun.SNIPER) return aiming ? 2 : 0;
        return gun == LaserGun.MACHINE ? 0 : -1;
    }

    public static int burstShot(int now, Integer previous, int previousBurst) {
        return previous != null && now - previous < 32 ? previousBurst + 1 : 0;
    }

    public static int speedAmplifier(LaserGun gun, boolean emptyHands) {
        if (emptyHands || gun == LaserGun.SMG) return 1;
        return gun == LaserGun.RIFLE || gun == LaserGun.MACHINE || gun == LaserGun.SNIPER ? -1 : 0;
    }

    /** Lowers a speed effect by one level for the temporary bullet-hit penalty. */
    public static int hitSpeedAmplifier(int current) {
        return Math.max(-1, current - 1);
    }

    /** Adds one slowness level when a player has no speed effect to lower. */
    public static int hitSlownessAmplifier(int current) {
        return current < 0 ? 0 : current + 1;
    }

    /**
     * Total spread for one shot. Stance penalties are added after the weapon's own accuracy, so
     * neither a scope nor a perfect first shot cancels them.
     */
    public static double combatSpread(
            LaserGun gun,
            int burstShot,
            LaserStance.Reading stance,
            boolean sneaking,
            boolean aiming) {
        boolean crouched = sneaking && stance.airborne() <= 0.0D;
        double spread = gun.spreadDegrees(burstShot);
        if (crouched) spread = gun.crouchedSpread(spread);
        if (gun == LaserGun.SNIPER)
            spread =
                    aiming
                            ? spread * SNIPER_SCOPED_FACTOR
                            : spread + SNIPER_HIP_FIRE_SPREAD_DEGREES;
        double moving =
                stance.moving() ? gun.movingSpreadDegrees() * (crouched ? 0.5D : 1.0D) : 0.0D;
        return spread + Math.max(moving, gun.airborneSpreadDegrees() * stance.airborne());
    }

    public static void configureGunItem(ItemStack result, NamespacedKey fireRateKey) {
        ItemMeta meta = result.getItemMeta();
        if (meta != null) {
            meta.addAttributeModifier(
                    Attribute.ATTACK_SPEED,
                    new AttributeModifier(
                            fireRateKey,
                            100.0D,
                            AttributeModifier.Operation.ADD_NUMBER,
                            EquipmentSlotGroup.MAINHAND));
            result.setItemMeta(meta);
        }
        if (automatic(LaserGun.fromMaterial(result.getType()))) {
            result.setData(
                    DataComponentTypes.KINETIC_WEAPON,
                    KineticWeapon.kineticWeapon()
                            .delayTicks(Integer.MAX_VALUE)
                            .forwardMovement(0.0F)
                            .damageMultiplier(0.0F));
            result.setData(
                    DataComponentTypes.USE_EFFECTS,
                    UseEffects.useEffects().canSprint(true).speedMultiplier(1.0F));
        }
    }

    public static void playGunSound(Player shooter, LaserGun gun) {
        Sound sound;
        float volume;
        float pitch;
        switch (gun) {
            case SMG -> {
                sound = Sound.ENTITY_ARROW_SHOOT;
                volume = 0.75F;
                pitch = 1.65F;
            }
            case RIFLE -> {
                sound = Sound.ENTITY_FIREWORK_ROCKET_BLAST;
                volume = 1.08F;
                pitch = 0.82F;
            }
            case MACHINE -> {
                sound = Sound.ENTITY_FIREWORK_ROCKET_BLAST_FAR;
                volume = 1.15F;
                pitch = 0.65F;
            }
            case SNIPER -> {
                sound = Sound.ENTITY_GENERIC_EXPLODE;
                volume = 1.25F;
                pitch = 0.5F;
            }
            case SHOTGUN -> {
                sound = Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE;
                volume = 1.3F;
                pitch = 0.42F;
            }
            default -> throw new IllegalStateException("Unknown laser gun: " + gun);
        }
        World world = shooter.getWorld();
        if (world != null) world.playSound(shooter.getLocation(), sound, volume, pitch);
    }

    /** The vanilla attack is cancelled together with its sounds, so a landed hit needs its own. */
    public static void playMeleeSound(Player victim) {
        World world = victim.getWorld();
        if (world != null)
            world.playSound(victim.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 0.9F, 1.05F);
    }

    public static Vector spread(Vector direction, double degrees) {
        if (degrees <= 0.0D) return direction.clone();
        double radians = Math.toRadians(degrees);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return perturb(
                direction,
                Math.tan(random.nextDouble(-radians, radians)),
                Math.tan(random.nextDouble(-radians, radians)));
    }

    public static Vector recoil(Vector direction, LaserGun gun, int burstShot) {
        double yaw = gun.recoilYawDegrees(burstShot);
        double pitch = gun.recoilPitchDegrees(burstShot);
        if (yaw == 0.0D && pitch == 0.0D) return direction;
        return perturb(direction, Math.tan(Math.toRadians(yaw)), Math.tan(Math.toRadians(pitch)));
    }

    public static Vector perturb(Vector direction, double horizontalOffset, double verticalOffset) {
        Vector forward = direction.clone().normalize();
        Vector up = new Vector(0, 1, 0);
        Vector right = forward.clone().crossProduct(up);
        if (right.lengthSquared() < 0.0001D) right = new Vector(1, 0, 0);
        right.normalize();
        Vector vertical = right.clone().crossProduct(forward).normalize();
        return forward.add(right.multiply(horizontalOffset))
                .add(vertical.multiply(verticalOffset))
                .normalize();
    }

    /**
     * Classifies an accepted hit. The entity ray is deliberately forgiving, so a headshot needs the
     * exact ray to cross a head box smaller than the model; shoulder and near-miss hits are body
     * hits.
     */
    public static LaserGun.HitRegion hitRegion(
            Player victim, Vector eye, Vector direction, Vector point) {
        BoundingBox box = victim.getBoundingBox();
        double height = Math.max(0.1D, box.getHeight());
        BoundingBox head =
                new BoundingBox(
                        box.getCenterX() - HEAD_HALF_WIDTH,
                        box.getMinY() + height * HEAD_BASE,
                        box.getCenterZ() - HEAD_HALF_WIDTH,
                        box.getCenterX() + HEAD_HALF_WIDTH,
                        box.getMaxY(),
                        box.getCenterZ() + HEAD_HALF_WIDTH);
        if (head.rayTrace(eye, direction, eye.distance(point) + 2.0D) != null)
            return LaserGun.HitRegion.HEAD;
        return (point.getY() - box.getMinY()) / height <= LEG_TOP
                ? LaserGun.HitRegion.LEGS
                : LaserGun.HitRegion.BODY;
    }
}
