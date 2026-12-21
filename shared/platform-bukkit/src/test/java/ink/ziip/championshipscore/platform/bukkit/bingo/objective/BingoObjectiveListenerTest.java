package ink.ziip.championshipscore.platform.bukkit.bingo.objective;

import static org.junit.jupiter.api.Assertions.*;

import com.destroystokyo.paper.event.player.PlayerElytraBoostEvent;

import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.protocol.bingo.BingoEventTrigger;

import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

class BingoObjectiveListenerTest {
    private final MovementAuthority movement = new MovementAuthority();
    private final Player participant = entity(Player.class);
    private final List<String> signals = new ArrayList<>();

    private final BingoObjectiveListener listener =
            (BingoObjectiveListener)
                    Proxy.newProxyInstance(
                            BingoObjectiveListener.class.getClassLoader(),
                            new Class<?>[] {BingoObjectiveListener.class},
                            (self, method, args) -> {
                                if (method.isDefault())
                                    return InvocationHandler.invokeDefault(self, method, args);
                                return switch (method.getName()) {
                                    case "movementAuthority" -> movement;
                                    case "observes" -> participant == args[0];
                                    case "signal" -> {
                                        signals.add(
                                                ((BingoEventTrigger) args[1]).key()
                                                        + ":"
                                                        + args[2]);
                                        yield null;
                                    }
                                    default -> throw new AssertionError(method.getName());
                                };
                            });

    @Test
    void observesOnlyAcceptedEventsAtMonitorPriority() {
        for (var method : BingoObjectiveListener.class.getMethods()) {
            if (!method.isDefault()) continue;
            var registration = method.getAnnotation(EventHandler.class);
            assertNotNull(registration, method.getName());
            assertEquals(EventPriority.MONITOR, registration.priority(), method.getName());
            assertTrue(registration.ignoreCancelled(), method.getName());
        }
    }

    @Test
    void breakDispatchesBothFamilyAndExactItemForParticipantsOnly() {
        var item = item(Material.WOODEN_PICKAXE);
        listener.onEventItemBreak(new PlayerItemBreakEvent(entity(Player.class), item));
        assertTrue(signals.isEmpty());
        listener.onEventItemBreak(new PlayerItemBreakEvent(participant, item));
        assertEquals(List.of("break_item:TOOL", "break_item:WOODEN_PICKAXE"), signals);
    }

    @Test
    void fireworkRequiresBothTheMatchingSourceAndProjectile() {
        var firework = entity(Firework.class);
        shoot(participant, Material.BOW, firework);
        shoot(entity(Player.class), Material.CROSSBOW, firework);
        shoot(participant, Material.CROSSBOW, entity(Entity.class));
        assertTrue(signals.isEmpty());
        shoot(participant, Material.CROSSBOW, firework);
        assertEquals(List.of("shoot_firework_crossbow:"), signals);
    }

    @Test
    void rocketBoostOnlyGrantsFlightToAnObservedParticipant() {
        var rocket = item(Material.FIREWORK_ROCKET);
        var firework = entity(Firework.class);
        var other = entity(Player.class);
        listener.onElytraBoost(
                new PlayerElytraBoostEvent(other, rocket, firework, EquipmentSlot.HAND));
        listener.onElytraBoost(
                new PlayerElytraBoostEvent(participant, rocket, firework, EquipmentSlot.HAND));
        assertFalse(movement.isExempt(other.getUniqueId(), MovementAuthority.ExemptionKind.ELYTRA));
        assertTrue(
                movement.isExempt(
                        participant.getUniqueId(), MovementAuthority.ExemptionKind.ELYTRA));
    }

    private void shoot(Player player, Material material, Entity entity) {
        listener.onEventShoot(
                new EntityShootBowEvent(
                        player, item(material), null, entity, EquipmentSlot.HAND, 1f, true));
    }

    private static ItemStack item(Material type) {
        return new ItemStack() {
            @Override
            public Material getType() {
                return type;
            }
        };
    }

    private static <T> T entity(Class<T> type) {
        UUID id = UUID.randomUUID();
        return type.cast(
                Proxy.newProxyInstance(
                        type.getClassLoader(),
                        new Class<?>[] {type},
                        (p, m, a) -> {
                            if (m.getName().equals("getUniqueId")) return id;
                            throw new AssertionError(m.getName());
                        }));
    }
}
