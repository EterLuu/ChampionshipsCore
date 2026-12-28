package ink.ziip.championshipscore.games.laser.presentation;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.*;

class LaserImpactTest {
    @Test
    void killBurstOnlyEmitsTeamAndHeadshotDust() {
        List<Object[]> emitted = new ArrayList<>();
        var world =
                proxy(
                        World.class,
                        (p, method, args) -> {
                            if (!method.getName().equals("spawnParticle"))
                                throw new AssertionError(method.getName());
                            emitted.add(args);
                            return null;
                        });
        var victim =
                proxy(
                        Player.class,
                        (p, method, args) -> {
                            if (!method.getName().equals("getEyeLocation"))
                                throw new AssertionError(method.getName());
                            return new Location(world, 2, 65.5, 3);
                        });
        for (boolean headshot : List.of(false, true)) {
            emitted.clear();
            LaserKillFeedback.burst(victim, Color.BLUE, headshot);
            assertEquals(2, emitted.size());
            for (Object[] burst : emitted) {
                assertEquals(Particle.DUST, burst[0]);
                assertEquals(65.25, ((Location) burst[1]).getY());
            }
            assertEquals(24, emitted.getFirst()[2]);
            assertEquals(Color.BLUE, ((Particle.DustOptions) emitted.getFirst()[7]).getColor());
            assertEquals(12, emitted.getLast()[2]);
            assertEquals(
                    headshot ? Color.fromRGB(0xFFD700) : Color.WHITE,
                    ((Particle.DustOptions) emitted.getLast()[7]).getColor());
        }
    }

    @Test
    void emitsOneSmallRedParticleAtTheImpactWithoutAudioOrHudCalls() {
        List<Object[]> emitted = new ArrayList<>();
        World world =
                (World)
                        Proxy.newProxyInstance(
                                World.class.getClassLoader(),
                                new Class<?>[] {World.class},
                                (p, m, a) ->
                                        switch (m.getName()) {
                                            case "equals" -> p == a[0];
                                            case "spawnParticle" -> {
                                                emitted.add(a);
                                                yield null;
                                            }
                                            default -> throw new AssertionError(m.getName());
                                        });
        Player victim =
                (Player)
                        Proxy.newProxyInstance(
                                Player.class.getClassLoader(),
                                new Class<?>[] {Player.class},
                                (p, m, a) ->
                                        switch (m.getName()) {
                                            case "getWorld" -> world;
                                            case "getLocation" -> new Location(world, 2, 64, 3);
                                            default ->
                                                    throw new AssertionError(
                                                            "Unexpected player feedback: "
                                                                    + m.getName());
                                        });
        LaserImpact.draw(world, new Vector(2, 65.4, 3), List.of(victim));
        assertEquals(1, emitted.size());
        Object[] args = emitted.getFirst();
        assertEquals(Particle.DUST, args[0]);
        assertEquals(2D, args[3]);
        assertEquals(65.4D, args[4]);
        assertEquals(3D, args[5]);
        assertEquals(1, args[6]);
        assertEquals(0D, args[7]);
        assertEquals(0D, args[8]);
        assertEquals(0D, args[9]);
        var dust = (Particle.DustOptions) args[11];
        assertEquals(0.5F, dust.getSize());
        assertEquals(Color.fromRGB(0xA52A2A), dust.getColor());
        emitted.clear();
        LaserImpact.draw(world, new Vector(200, 64, 3), List.of(victim));
        assertTrue(emitted.isEmpty());
    }
}
