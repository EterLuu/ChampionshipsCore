package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.function.Consumer;

class HotyCodyDuskyMechanicsTest {
    @Test
    void recycledCarpetDoesNotEraseExposureOrShortenItsLifetime() {
        var world = mock(World.class);
        var displays = new ArrayList<BlockDisplay>();
        when(world.spawn(
                        any(Location.class),
                        eq(BlockDisplay.class),
                        org.mockito.ArgumentMatchers.<Consumer<BlockDisplay>>any()))
                .thenAnswer(
                        call -> {
                            var display = mock(BlockDisplay.class);
                            when(display.isValid()).thenReturn(true);
                            when(display.teleport(any(Location.class))).thenReturn(true);
                            displays.add(display);
                            return display;
                        });
        var field = new PurpleCorruption(null);
        var source = java.util.UUID.randomUUID();
        var player = mock(org.bukkit.entity.Player.class);
        when(player.getWorld()).thenReturn(world);
        when(player.getX()).thenReturn(-.5);
        when(player.getY()).thenReturn(64.0, 65.0);
        for (int x = -1; x < 144; x++) {
            field.corrupt(
                    new PurpleCorruption.Cell(x, 63, 0),
                    new Location(world, x + .5, 64, .5),
                    1,
                    source,
                    0);
        }
        assertEquals(144, displays.size());
        verify(displays.getFirst()).teleport(new Location(world, 143.5, 64, .5));
        assertEquals(source, field.underfoot(player).source());
        field.expire(599);
        assertEquals(source, field.underfoot(player).source());
        field.expire(600);
        assertNull(field.underfoot(player));
        field.corrupt(
                new PurpleCorruption.Cell(-1, 63, 0),
                new Location(world, -.5, 64, .5),
                1,
                source,
                601);
        assertEquals(144, displays.size());
        field.close();
        field.close();
        for (var d : displays) verify(d).remove();
    }

    private static Vector3f applyTransform(Transformation t, Vector3f local) {
        return new Vector3f(local)
                .mul(t.getScale())
                .rotate(t.getLeftRotation())
                .add(t.getTranslation());
    }

    @Test
    void hurtAnimationYawMatchesVanillaDirectionalTiltConvention() {
        // Victim facing South (yaw=0, +Z); attacker directly in front (+Z) -> relative yaw 0.
        assertEquals(0f, HotyCodyDuskySession.hurtAnimationYaw(0, 2, 0, 0, 0f), 1e-4f);
        // Attacker to the victim's right (-X when facing +Z) -> relative yaw +90.
        assertEquals(90f, HotyCodyDuskySession.hurtAnimationYaw(-2, 0, 0, 0, 0f), 1e-4f);
        // Attacker behind victim (-Z when facing +Z) -> relative yaw -180.
        assertEquals(-180f, HotyCodyDuskySession.hurtAnimationYaw(0, -2, 0, 0, 0f), 1e-4f);
        // Victim facing West (yaw=90, -X); attacker directly in front (-X) -> relative yaw 0.
        assertEquals(0f, HotyCodyDuskySession.hurtAnimationYaw(-2, 0, 0, 0, 90f), 1e-4f);
    }

    @Test
    void redesignedRopeSegmentsConnectEndToEndWithRigidSlerpTransforms() {
        float segLen = 1.05f;
        float[] angles = {-0.20f, -0.35f, -0.50f, -0.62f};
        PurpleRope.RopeFrame frame = PurpleRope.computeFrame(segLen, angles);

        assertEquals(PurpleRope.SEGMENT_COUNT + 1, frame.joints().length);
        assertEquals(0f, frame.joints()[0].x, 1e-5f);
        assertEquals(-0.06f, frame.joints()[0].y, 1e-5f);

        for (int i = 0; i < PurpleRope.SEGMENT_COUNT; i++) {
            // Top center (0.5, 1.0, 0.5) of cord i must sit exactly at joint[i].
            Vector3f cordTop = applyTransform(frame.cords()[i], new Vector3f(0.5f, 1.0f, 0.5f));
            assertEquals(frame.joints()[i].x, cordTop.x, 1e-4f);
            assertEquals(frame.joints()[i].y, cordTop.y, 1e-4f);
            assertEquals(frame.joints()[i].z, cordTop.z, 1e-4f);

            // Joint distance must equal exact segment length (zero stretching).
            assertEquals(segLen, frame.joints()[i].distance(frame.joints()[i + 1]), 1e-4f);

            // Knot center (0.5, 0.5, 0.5) must sit exactly on joint[i + 1].
            Vector3f knotCenter = applyTransform(frame.knots()[i], new Vector3f(0.5f, 0.5f, 0.5f));
            assertEquals(frame.joints()[i + 1].x, knotCenter.x, 1e-4f);
            assertEquals(frame.joints()[i + 1].y, knotCenter.y, 1e-4f);
            assertEquals(frame.joints()[i + 1].z, knotCenter.z, 1e-4f);

            // Left rotation must remain a unit quaternion for distortion-free client SLERP.
            assertEquals(1f, frame.cords()[i].getLeftRotation().lengthSquared(), 1e-5f);
        }

        // Both stirrup straps must originate from the bottom knot joint.
        Vector3f bottomJoint = frame.joints()[PurpleRope.SEGMENT_COUNT];
        Vector3f leftTop = applyTransform(frame.leftStrap(), new Vector3f(0.5f, 1.0f, 0.5f));
        Vector3f rightTop = applyTransform(frame.rightStrap(), new Vector3f(0.5f, 1.0f, 0.5f));
        assertEquals(bottomJoint.x, leftTop.x, 1e-4f);
        assertEquals(bottomJoint.y, leftTop.y, 1e-4f);
        assertEquals(bottomJoint.x, rightTop.x, 1e-4f);
        assertEquals(bottomJoint.y, rightTop.y, 1e-4f);

        // Wooden rescue handle center must sit HANDLE_DROP away from the bottom knot along
        // endAngle.
        Vector3f barCenter = applyTransform(frame.handleBar(), new Vector3f(0.5f, 0.5f, 0.5f));
        assertEquals(PurpleRope.HANDLE_DROP, bottomJoint.distance(barCenter), 1e-4f);
    }

    @Test
    void ropeClicksAlternateRightThenLeftAcrossFivePulls() {
        assertTrue(PurpleRope.matchesAlternateClick(0, true));
        assertFalse(PurpleRope.matchesAlternateClick(0, false));
        assertTrue(PurpleRope.matchesAlternateClick(1, false));
        assertFalse(PurpleRope.matchesAlternateClick(1, true));
        assertTrue(PurpleRope.matchesAlternateClick(4, true));
        assertEquals(5, PurpleRope.CLICKS_REQUIRED);
    }

    @Test
    void meteorSpeedAcceleratesSmoothlyAndCapsAtMax() {
        double speed = PurpleCorruption.METEOR_INITIAL_SPEED;
        assertEquals(0.55, speed, 1e-6);
        speed = PurpleCorruption.nextMeteorSpeed(speed);
        assertEquals(0.61, speed, 1e-6);
        for (int i = 0; i < 60; i++) speed = PurpleCorruption.nextMeteorSpeed(speed);
        assertEquals(PurpleCorruption.METEOR_MAX_SPEED, speed, 1e-6);
        assertEquals(6, PurpleCorruption.MAX_ACTIVE_METEORS);
    }

    @Test
    void liftHeightStepsByIntegerBlocksPerTwoTicksAndClampsBounds() {
        assertEquals(1.0, PurpleLift.nextHeight(0.0, 1), 1e-6);
        assertEquals(PurpleLift.MAX_HEIGHT, PurpleLift.nextHeight(56.5, 1), 1e-6);
        assertEquals(55.0, PurpleLift.nextHeight(57.0, -1), 1e-6);
        assertEquals(0.0, PurpleLift.nextHeight(1.0, -1), 1e-6);
        assertEquals(2, PurpleLift.STEP_CADENCE);
    }

    @Test
    void fishingNetsRejectSpawnZoneAndDissolveAfterSevenSeconds() {
        var world = mock(World.class);
        var spawnBlock = mock(org.bukkit.block.Block.class);
        var netBlock = mock(org.bukkit.block.Block.class);
        var originalAir = mock(org.bukkit.block.data.BlockData.class);
        var caster = mock(org.bukkit.entity.Player.class);

        when(spawnBlock.getType()).thenReturn(org.bukkit.Material.AIR);
        when(spawnBlock.getLocation()).thenReturn(new Location(world, 0, 64, 0));

        final org.bukkit.Material[] netType = {org.bukkit.Material.AIR};
        when(netBlock.getType()).thenAnswer(c -> netType[0]);
        when(netBlock.getBlockData()).thenReturn(originalAir);
        when(netBlock.getLocation()).thenReturn(new Location(world, 10, 64, 10));
        doAnswer(
                        c -> {
                            netType[0] = c.getArgument(0);
                            return null;
                        })
                .when(netBlock)
                .setType(any(org.bukkit.Material.class), eq(false));
        doAnswer(
                        c -> {
                            netType[0] = org.bukkit.Material.AIR;
                            return null;
                        })
                .when(netBlock)
                .setBlockData(eq(originalAir), eq(false));

        BasinNets nets = new BasinNets((loc, placed) -> {});
        Location spawn = new Location(world, 0.5, 64, 0.5);

        // Rejects placement right on top of arena spawn (distance <= 2.5m).
        assertFalse(
                nets.cast(
                        caster, spawnBlock, org.bukkit.block.BlockFace.UP, 0, spawn, loc -> true));
        assertEquals(0, nets.activeCount());

        // Casts valid fishing net away from spawn and dissolves at tick 140.
        assertTrue(
                nets.cast(caster, netBlock, org.bukkit.block.BlockFace.UP, 10, spawn, loc -> true));
        assertEquals(1, nets.activeCount());
        assertEquals(org.bukkit.Material.COBWEB, netType[0]);

        nets.tick(149);
        assertEquals(1, nets.activeCount());
        nets.tick(150);
        assertEquals(0, nets.activeCount());
        assertEquals(org.bukkit.Material.AIR, netType[0]);
    }

    @Test
    void locatorGateTogglesWaypointReceiveModifierCleanly() {
        var attr = mock(org.bukkit.attribute.AttributeInstance.class);
        final org.bukkit.attribute.AttributeModifier[] stored = {null};
        when(attr.getModifier(BasinAppearance.LOCATOR_GATE)).thenAnswer(c -> stored[0]);
        doAnswer(
                        c -> {
                            stored[0] = c.getArgument(0);
                            return null;
                        })
                .when(attr)
                .addTransientModifier(any(org.bukkit.attribute.AttributeModifier.class));
        doAnswer(
                        c -> {
                            stored[0] = null;
                            return null;
                        })
                .when(attr)
                .removeModifier(BasinAppearance.LOCATOR_GATE);

        BasinAppearance.applyLocatorModifier(attr, false);
        assertNotNull(stored[0]);
        assertEquals(-1.0, stored[0].getAmount(), 1e-6);

        BasinAppearance.applyLocatorModifier(attr, true);
        assertNull(stored[0]);
    }
}
