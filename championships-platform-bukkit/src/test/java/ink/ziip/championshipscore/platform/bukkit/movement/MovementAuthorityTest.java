package ink.ziip.championshipscore.platform.bukkit.movement;

import static ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority.ExemptionKind.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority.ExemptionKind;

import net.kyori.adventure.text.Component;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

class MovementAuthorityTest {
    private static final long TICK = 50_000_000L;
    private long now;
    private final MovementAuthority authority = new MovementAuthority(() -> now);
    private final UUID id = UUID.randomUUID();
    private final Vector velocity = new Vector(-.55, .38, 0);
    private final List<String> calls = new ArrayList<>();
    private final Player player =
            (Player)
                    Proxy.newProxyInstance(
                            Player.class.getClassLoader(),
                            new Class<?>[] {Player.class},
                            (proxy, method, args) -> {
                                switch (method.getName()) {
                                    case "getUniqueId":
                                        return id;
                                    case "setVelocity":
                                        assertSame(velocity, args[0]);
                                        calls.add("velocity:" + authority.isExempt(id, VELOCITY));
                                        break;
                                    case "setRiptiding":
                                        assertTrue(authority.isExempt(id, RIPTIDE));
                                        calls.add("spin:" + args[0]);
                                        break;
                                    case "knockback":
                                        assertTrue(authority.isExempt(id, VELOCITY));
                                        assertArrayEquals(new Object[] {.25, -3D, 5D}, args);
                                        calls.add("knockback");
                                        break;
                                    default:
                                        throw new AssertionError(method.getName());
                                }
                                return null;
                            });

    private void assertWindow(int ticks, ExemptionKind... expected) {
        now += ticks * TICK - 1;
        for (var kind : ExemptionKind.values()) {
            assertEquals(
                    List.of(expected).contains(kind), authority.isExempt(id, kind), kind.name());
        }
        now++;
        for (var kind : ExemptionKind.values())
            assertFalse(authority.isExempt(id, kind), kind.name());
    }

    @Test
    void impulseOverrideAndNativeKnockbackGrantBeforeBukkitCalls() {
        authority.applyImpulse(player, velocity, 8);
        assertWindow(8, MOVEMENT, VELOCITY, FLIGHT);
        authority.setVelocity(player, velocity, 1);
        assertWindow(1, MOVEMENT, VELOCITY, FLIGHT);
        authority.knockback(player, .25, -3, 5, 3);
        assertWindow(3, MOVEMENT, VELOCITY, FLIGHT);
        assertEquals(List.of("velocity:true", "velocity:true", "knockback"), calls);
    }

    @Test
    void launchGrantsTheCombinedJumpImpulseAndFlightWindow() {
        authority.launch(player, velocity, 20);
        assertWindow(20, MOVEMENT, VELOCITY, JUMP, ELYTRA, FLIGHT, TIMER, INVALID);
        assertEquals(List.of("velocity:true"), calls);
    }

    @Test
    void zeroAndNegativeTicksStillApplyTheExactVelocity() {
        authority.applyImpulse(player, velocity, -1);
        authority.setVelocity(player, velocity, 0);
        assertEquals(List.of("velocity:false", "velocity:false"), calls);
        for (var kind : ExemptionKind.values()) assertFalse(authority.isExempt(id, kind));
    }

    @Test
    void riptideResendsSpinOnlyForTheAuthoritativeCorrection() {
        authority.applyRiptideVelocity(player, velocity, 2);
        assertWindow(2, RIPTIDE, MOVEMENT, VELOCITY, FLIGHT, JUMP);
        authority.triggerRiptideBoost(player, velocity, 7);
        assertWindow(7, RIPTIDE, MOVEMENT, VELOCITY, FLIGHT, JUMP);
        assertEquals(List.of("velocity:true", "spin:false", "spin:true", "velocity:true"), calls);
    }

    @Test
    void flightTeleportAndStationsOnlyGrantTheirOwnChecks() {
        authority.grantTemporaryFlightExemption(player, 5);
        assertWindow(5, ELYTRA, FLIGHT, TIMER, INVALID);
        authority.notifyServerTeleport(player, 3);
        assertWindow(3, TELEPORT, STEP, JUMP, INVALID);
        authority.notifySpeedBoost(player, 4);
        assertWindow(4, MOVEMENT);
        authority.notifyJumpBoost(player, 1);
        assertWindow(1, MOVEMENT, JUMP, FLIGHT);
        assertTrue(calls.isEmpty());
    }

    @Test
    void pluginTeleportsAreDistinctFromEnderPearls() {
        var from = new Location(null, 1, 2, 3);
        var to = new Location(null, 4, 5, 6);
        authority.onTeleport(
                new PlayerTeleportEvent(
                        player, from, to, PlayerTeleportEvent.TeleportCause.ENDER_PEARL));
        assertFalse(authority.isExempt(id, TELEPORT));
        authority.onTeleport(
                new PlayerTeleportEvent(
                        player, from, to, PlayerTeleportEvent.TeleportCause.PLUGIN));
        assertWindow(10, TELEPORT, STEP, JUMP, INVALID);
    }

    @Test
    void overlappingGrantsNeverShortenOrExtendUnrelatedDeadlines() {
        now = Long.MAX_VALUE - TICK;
        authority.grantTemporaryFlightExemption(player, 6);
        now += TICK;
        authority.applyImpulse(player, velocity, 2);
        authority.notifyServerTeleport(player, 8);
        now += 2 * TICK;
        assertFalse(authority.isExempt(id, VELOCITY));
        assertTrue(authority.isExempt(id, FLIGHT));
        now += 3 * TICK;
        assertFalse(authority.isExempt(id, FLIGHT));
        assertTrue(authority.isExempt(id, INVALID));
        assertWindow(3, TELEPORT, STEP, JUMP, INVALID);
    }

    @Test
    void quitClearAndCloseReleaseOnlyTheIntendedState() {
        authority.notifyServerTeleport(player, 20);
        authority.clear(UUID.randomUUID());
        assertTrue(authority.isExempt(id, STEP));
        authority.clear(id);
        assertFalse(authority.isExempt(id, STEP));
        authority.grantTemporaryFlightExemption(player, 4);
        authority.onQuit(
                new PlayerQuitEvent(
                        player, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertFalse(authority.isExempt(id, TIMER));
        authority.applyImpulse(player, velocity, 2);
        authority.close();
        authority.notifyServerTeleport(player, 20);
        for (var kind : ExemptionKind.values()) assertFalse(authority.isExempt(id, kind));
    }

    @Test
    void allThreeVulcanEventsRequireMatchingCheckPlayerAndWindow() throws Exception {
        var hooks = register(fakeVulcan(), Logger.getAnonymousLogger());
        assertEquals(3, hooks.size());
        for (var event : List.of(new Flag(), new Setback(), new Punish())) {
            var executor = hooks.get(event.getClass());
            authority.applyImpulse(player, velocity, 2);
            for (String name : List.of("Velocity", "Flight", "Motion", "Speed")) {
                assertTrue(event.fire(executor, player, name), name);
            }
            assertFalse(event.fire(executor, player, "Step"));
            assertFalse(event.fire(executor, player, "Timer"));
            authority.grantTemporaryFlightExemption(player, 2);
            authority.notifyServerTeleport(player, 2);
            for (String name :
                    List.of(
                            "Jump",
                            "Step",
                            "Elytra",
                            "Invalid",
                            "Bad Packets",
                            "BadPackets",
                            "Timer")) {
                assertTrue(event.fire(executor, player, name), name);
            }
            for (String name : List.of("KillAura", "Reach", "FastPlace", "FlightCombat")) {
                assertFalse(event.fire(executor, player, name), name);
            }
            var other =
                    (Player)
                            Proxy.newProxyInstance(
                                    Player.class.getClassLoader(),
                                    new Class<?>[] {Player.class},
                                    (p, m, a) -> UUID.randomUUID());
            assertFalse(event.fire(executor, other, "Flight"));
            now += 2 * TICK;
            assertFalse(event.fire(executor, player, "Velocity"));
        }
    }

    @Test
    void absentAndIncompatiblePluginsLeaveGameplayIntactAndFailuresLogOnce() throws Exception {
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        var warnings = new ArrayList<String>();
        logger.setFilter(record -> warnings.add(record.getMessage()));
        assertTrue(register(null, logger).isEmpty());
        assertTrue(warnings.isEmpty());
        assertTrue(register(enabledPlugin(getClass().getClassLoader()), logger).isEmpty());
        assertEquals(1, warnings.size());
        warnings.clear();
        var hooks = register(fakeVulcan(), logger);
        var event = new Flag();
        var executor = hooks.get(Flag.class);
        authority.applyImpulse(player, velocity, 2);
        assertFalse(event.fire(executor, player, null));
        assertFalse(event.fire(executor, player, null));
        assertEquals(1, warnings.size());
        assertTrue(event.fire(executor, player, "Velocity"));
        assertEquals(List.of("velocity:true"), calls);
    }

    private Map<Class<?>, EventExecutor> register(Plugin vulcan, Logger logger) {
        Map<Class<?>, EventExecutor> hooks = new HashMap<>();
        var manager =
                (PluginManager)
                        Proxy.newProxyInstance(
                                PluginManager.class.getClassLoader(),
                                new Class<?>[] {PluginManager.class},
                                (proxy, method, args) ->
                                        switch (method.getName()) {
                                            case "getPlugin" -> {
                                                assertEquals("Vulcan", args[0]);
                                                yield vulcan;
                                            }
                                            case "registerEvent" -> {
                                                assertEquals(EventPriority.HIGHEST, args[2]);
                                                assertEquals(true, args[5]);
                                                hooks.put(
                                                        (Class<?>) args[0],
                                                        (EventExecutor) args[3]);
                                                yield null;
                                            }
                                            default -> throw new AssertionError(method.getName());
                                        });
        new VulcanExemptionBridge(authority, logger)
                .register(manager, enabledPlugin(getClass().getClassLoader()));
        return hooks;
    }

    private Plugin enabledPlugin(ClassLoader loader) {
        return (Plugin)
                Proxy.newProxyInstance(loader, new Class<?>[] {Plugin.class}, (p, m, a) -> true);
    }

    // Exercise the real plugin class-loader lookup without placing fake Vulcan classes on the
    // classpath.
    private Plugin fakeVulcan() {
        return enabledPlugin(
                new ClassLoader(getClass().getClassLoader()) {
                    @Override
                    public Class<?> loadClass(String name) throws ClassNotFoundException {
                        return switch (name) {
                            case "me.frep.vulcan.api.event.VulcanFlagEvent" -> Flag.class;
                            case "me.frep.vulcan.api.event.VulcanSetbackEvent" -> Setback.class;
                            case "me.frep.vulcan.api.event.VulcanPunishEvent" -> Punish.class;
                            default -> super.loadClass(name);
                        };
                    }
                });
    }

    public interface Check {
        String getName();
    }

    static final class Flag extends CheckEvent {}

    static final class Setback extends CheckEvent {}

    static final class Punish extends CheckEvent {}

    public abstract static class CheckEvent extends Event implements Cancellable {
        private Player player;
        private Check check;
        private boolean cancelled;

        public Player getPlayer() {
            return player;
        }

        public Check getCheck() {
            return check;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public void setCancelled(boolean value) {
            cancelled = value;
        }

        @Override
        public HandlerList getHandlers() {
            throw new AssertionError();
        }

        boolean fire(EventExecutor executor, Player player, String name) throws Exception {
            this.player = player;
            check = () -> name;
            cancelled = false;
            executor.execute(null, this);
            return isCancelled();
        }
    }
}
