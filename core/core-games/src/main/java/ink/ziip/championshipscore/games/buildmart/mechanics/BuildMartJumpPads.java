package ink.ziip.championshipscore.games.buildmart.mechanics;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Ground contact, one-tick confirmation and a single mostly vertical impulse, like Ace Race pads.
 */
public final class BuildMartJumpPads {
    static final double FORWARD_SPEED = .3;
    public static final double FLIGHT_MARGIN = 4;
    private static final double GRAVITY = .08;
    private static final double AIR_DRAG = .98;

    private final MovementAuthority movement;
    private final World world;
    private final List<Pad> pads;
    private final Map<UUID, Contact> contacts = new HashMap<>();

    public BuildMartJumpPads(
            MovementAuthority movement, World world, List<BlockBox> zones, double targetY) {
        this.movement = movement;
        this.world = world;
        pads = zones.stream().map(zone -> new Pad(zone, targetY)).toList();
    }

    /** Called exactly once per game tick. A fresh contact is confirmed on the following tick. */
    public boolean sample(Player player) {
        UUID uuid = player.getUniqueId();
        if (!player.isOnline()
                || player.isDead()
                || SpectatorStateService.isSpectatorMode(player.getGameMode())
                || player.isGliding()
                || player.isFlying()
                || player.isInsideVehicle()
                || !player.isOnGround()) {
            forget(uuid);
            return false;
        }
        Location location = player.getLocation();
        Pad pad = world.equals(location.getWorld()) ? padAt(location) : null;
        if (pad == null || location.clone().subtract(0, .1, 0).getBlock().isPassable()) {
            forget(uuid);
            return false;
        }
        Contact contact = contacts.get(uuid);
        if (contact != null && contact.pad == pad && contact.launched) return false;
        if (player.getVelocity().getY() > .05) {
            forget(uuid);
            return false;
        }
        if (contact == null || contact.pad != pad) {
            contacts.put(uuid, new Contact(pad));
            return false;
        }
        contact.launched = true;
        movement.launch(player, launchVelocity(location.getYaw(), pad.vertical), 40);
        player.setFallDistance(0);
        return true;
    }

    private Pad padAt(Location location) {
        for (Pad pad : pads) {
            if (pad.zone.containsColumn(location.getX(), location.getZ())
                    && Math.abs(location.getY() - pad.surfaceY) <= .125) return pad;
        }
        return null;
    }

    public void forget(UUID uuid) {
        contacts.remove(uuid);
    }

    public void clear() {
        contacts.clear();
    }

    static Vector launchVelocity(float yaw, double vertical) {
        double radians = Math.toRadians(yaw);
        return new Vector(
                -Math.sin(radians) * FORWARD_SPEED, vertical, Math.cos(radians) * FORWARD_SPEED);
    }

    /** Solve the vanilla airborne gravity/drag trajectory once for each pad. */
    static double verticalVelocity(double sourceY, double targetY) {
        double height = targetY - sourceY;
        if (height <= 0) return 0;
        double low = 0, high = 1;
        while (rise(high) < height) high *= 2;
        for (int iteration = 0; iteration < 48; iteration++) {
            double middle = (low + high) / 2;
            if (rise(middle) < height) low = middle;
            else high = middle;
        }
        return (low + high) / 2;
    }

    private static double rise(double velocity) {
        double height = 0;
        while (velocity > 0) {
            height += velocity;
            velocity = (velocity - GRAVITY) * AIR_DRAG;
        }
        return height;
    }

    private static final class Pad {
        final BlockBox zone;
        final double surfaceY, vertical;

        Pad(BlockBox zone, double targetY) {
            this.zone = zone;
            surfaceY = zone.max().getBlockY() + 1;
            vertical = verticalVelocity(surfaceY, targetY);
        }
    }

    private static final class Contact {
        final Pad pad;
        boolean launched;

        Contact(Pad pad) {
            this.pad = pad;
        }
    }
}
