package ink.ziip.championshipscore.games.buildmart.mechanics;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;

class BuildMartJumpPadsTest {
    @Test
    void facesHorizontallyAlongYawWithOnlyASmallForwardImpulse() {
        for (float yaw : new float[] {0, 90, 180, -90}) {
            Vector velocity = BuildMartJumpPads.launchVelocity(yaw, 4.5);
            assertEquals(.3, Math.hypot(velocity.getX(), velocity.getZ()), 1e-8);
            assertEquals(4.5, velocity.getY());
        }
        assertEquals(.3, BuildMartJumpPads.launchVelocity(0, 4.5).getZ(), 1e-8);
        assertEquals(-.3, BuildMartJumpPads.launchVelocity(90, 4.5).getX(), 1e-8);
    }

    @Test
    void singleImpulseBallisticApexTargetsConfiguredHeight() {
        for (double target : new double[] {120.5, 209}) {
            for (double source : new double[] {-20, 101, 102, 110}) {
                double y = source, velocity = BuildMartJumpPads.verticalVelocity(source, target);
                while (velocity > 0) {
                    y += velocity;
                    velocity = (velocity - .08) * .98;
                }
                assertEquals(target, y, 1e-7);
            }
            assertEquals(0, BuildMartJumpPads.verticalVelocity(target, target));
            assertEquals(0, BuildMartJumpPads.verticalVelocity(target + 1, target));
        }
    }

    @Test
    void firstContactArmsAndFollowingTickAppliesOneFixedImpulse() {
        Fixture fixture = new Fixture();
        fixture.velocity = new Vector(2, -.2, -3);
        assertFalse(fixture.pads.sample(fixture.player));
        assertEquals(0, fixture.launches);
        assertTrue(fixture.pads.sample(fixture.player));
        assertEquals(1, fixture.launches);
        assertEquals(.3, fixture.velocity.getZ(), 1e-8);
        assertEquals(0, fixture.velocity.getX(), 1e-8);
        assertEquals(BuildMartJumpPads.verticalVelocity(102, 160), fixture.velocity.getY());
        assertEquals(0, fixture.fallDistance);
    }

    @Test
    void pitchCannotMultiplyOrCancelTheUpwardLaunch() {
        for (float pitch : new float[] {-90, 0, 90}) {
            Fixture fixture = new Fixture();
            fixture.location.setPitch(pitch);
            fixture.pads.sample(fixture.player);
            assertTrue(fixture.pads.sample(fixture.player));
            assertEquals(BuildMartJumpPads.verticalVelocity(102, 160), fixture.velocity.getY());
            assertEquals(.3, fixture.velocity.getZ(), 1e-8);
        }
    }

    @Test
    void pendingContactMustRemainGroundedOnTheSamePad() {
        Fixture fixture = new Fixture();
        fixture.pads.sample(fixture.player);
        fixture.grounded = false;
        assertFalse(fixture.pads.sample(fixture.player));
        fixture.grounded = true;
        assertFalse(fixture.pads.sample(fixture.player));
        fixture.location.setX(20);
        assertFalse(fixture.pads.sample(fixture.player));
        assertEquals(0, fixture.launches);
    }

    @Test
    void jumpingBeforeTheConfirmationCannotTriggerAnAirborneBoost() {
        Fixture fixture = new Fixture();
        fixture.pads.sample(fixture.player);
        fixture.velocity.setY(.42);
        assertFalse(fixture.pads.sample(fixture.player));
        fixture.location.setY(120);
        fixture.velocity.setY(0);
        assertFalse(fixture.pads.sample(fixture.player));
        assertEquals(0, fixture.launches);
    }

    @Test
    void repeatGroundPacketsAndWalkingBetweenBlocksOfOnePadNeverRelaunch() {
        Fixture fixture = new Fixture();
        fixture.pads.sample(fixture.player);
        fixture.pads.sample(fixture.player);
        for (int tick = 0; tick < 10; tick++) assertFalse(fixture.pads.sample(fixture.player));
        fixture.velocity.setY(0);
        fixture.location.setX(14);
        assertFalse(fixture.pads.sample(fixture.player));
        assertEquals(1, fixture.launches);
    }

    @Test
    void leavingAndLandingAgainAllowsAFreshLaunch() {
        Fixture fixture = new Fixture();
        fixture.pads.sample(fixture.player);
        fixture.pads.sample(fixture.player);
        fixture.grounded = false;
        fixture.location.setY(150);
        fixture.pads.sample(fixture.player);
        fixture.grounded = true;
        fixture.location.setY(102);
        fixture.velocity.setY(0);
        assertFalse(fixture.pads.sample(fixture.player));
        assertTrue(fixture.pads.sample(fixture.player));
        assertEquals(2, fixture.launches);
    }

    @Test
    void glidingFlyingRidingSpectatorDeadAndOfflinePlayersNeverArm() {
        Fixture fixture = new Fixture();
        for (String flag : List.of("gliding", "flying", "riding", "dead")) {
            try {
                var field = Fixture.class.getDeclaredField(flag);
                field.setBoolean(fixture, true);
                assertFalse(fixture.pads.sample(fixture.player));
                assertFalse(fixture.pads.sample(fixture.player));
                field.setBoolean(fixture, false);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        }
        fixture.mode = GameMode.SPECTATOR;
        assertFalse(fixture.pads.sample(fixture.player));
        fixture.mode = GameMode.SURVIVAL;
        fixture.online = false;
        assertFalse(fixture.pads.sample(fixture.player));
        assertEquals(0, fixture.launches);
    }

    @Test
    void groundFlagWithoutPhysicalSupportAndOtherWorldCannotArm() {
        Fixture fixture = new Fixture();
        fixture.passable = true;
        assertFalse(fixture.pads.sample(fixture.player));
        fixture.passable = false;
        fixture.location.setWorld(null);
        assertFalse(fixture.pads.sample(fixture.player));
        assertEquals(0, fixture.launches);
    }

    @Test
    void clearingAndForgettingCancelArmedContacts() {
        Fixture fixture = new Fixture();
        fixture.pads.sample(fixture.player);
        fixture.pads.clear();
        assertFalse(fixture.pads.sample(fixture.player));
        fixture.pads.forget(fixture.uuid);
        assertFalse(fixture.pads.sample(fixture.player));
        assertTrue(fixture.pads.sample(fixture.player));
    }

    @Test
    void eachPlayerHasIndependentContactConfirmation() {
        Fixture first = new Fixture(), second = new Fixture();
        second.location.setWorld(first.world);
        assertFalse(first.pads.sample(first.player));
        assertFalse(first.pads.sample(second.player));
        assertTrue(first.pads.sample(first.player));
        assertTrue(first.pads.sample(second.player));
        assertEquals(1, first.launches);
        assertEquals(1, second.launches);
    }

    private static final class Fixture {
        final UUID uuid = UUID.randomUUID();
        boolean passable, gliding, flying, riding, dead;
        boolean grounded = true, online = true;
        GameMode mode = GameMode.SURVIVAL;
        int launches;
        float fallDistance = 12;
        Vector velocity = new Vector();
        final Block support =
                (Block)
                        Proxy.newProxyInstance(
                                Block.class.getClassLoader(),
                                new Class<?>[] {Block.class},
                                (proxy, method, args) -> {
                                    if (method.getName().equals("isPassable")) return passable;
                                    throw new UnsupportedOperationException(method.getName());
                                });
        final World world =
                (World)
                        Proxy.newProxyInstance(
                                World.class.getClassLoader(),
                                new Class<?>[] {World.class},
                                (proxy, method, args) ->
                                        switch (method.getName()) {
                                            case "getBlockAt" -> support;
                                            case "getName" -> "buildmart_area";
                                            case "equals" -> proxy == args[0];
                                            default ->
                                                    throw new UnsupportedOperationException(
                                                            method.getName());
                                        });
        final BuildMartJumpPads pads =
                new BuildMartJumpPads(
                        new MovementAuthority(),
                        world,
                        List.of(new BlockBox(new Vector(12, 101, 22), new Vector(15, 101, 25))),
                        160);
        final Location location = new Location(world, 13, 102, 23);
        final Player player =
                (Player)
                        Proxy.newProxyInstance(
                                Player.class.getClassLoader(),
                                new Class<?>[] {Player.class},
                                (proxy, method, args) ->
                                        switch (method.getName()) {
                                            case "getUniqueId" -> uuid;
                                            case "getLocation" -> location.clone();
                                            case "getVelocity" -> velocity.clone();
                                            case "setVelocity" -> {
                                                velocity = (Vector) args[0];
                                                launches++;
                                                yield null;
                                            }
                                            case "setFallDistance" -> {
                                                fallDistance = (float) args[0];
                                                yield null;
                                            }
                                            case "isOnline" -> online;
                                            case "isDead" -> dead;
                                            case "getGameMode" -> mode;
                                            case "isGliding" -> gliding;
                                            case "isFlying" -> flying;
                                            case "isInsideVehicle" -> riding;
                                            case "isOnGround" -> grounded;
                                            default ->
                                                    throw new UnsupportedOperationException(
                                                            method.getName());
                                        });
    }
}
