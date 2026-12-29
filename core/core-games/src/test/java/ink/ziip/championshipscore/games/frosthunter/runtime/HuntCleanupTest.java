package ink.ziip.championshipscore.games.frosthunter.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frosthunter.presentation.HuntFloorPlan;
import ink.ziip.championshipscore.games.frosthunter.presentation.HuntItems;
import ink.ziip.championshipscore.support.MessageConfigurations;

import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

@ExtendWith(ConfigurationStateExtension.class)
class HuntCleanupTest {
    enum Exit {
        THAW,
        ELIMINATE,
        QUIT,
        REMOVAL,
        SETTLE,
        ABORT,
        RESET,
        CLOSE
    }

    @ParameterizedTest
    @EnumSource(Exit.class)
    void frozenExitReleasesExactlyOwnedEffects(Exit exit) throws Exception {
        MessageConfigurations.defaults();
        try (var m = new FrostHunterSessionTest.Match(2, 2);
                var items = mockStatic(HuntItems.class);
                var messages = mockStatic(CoreMessages.class)) {
            var game = m.hunt();
            var player = m.player(0);
            var id = player.getUniqueId();
            var ally = m.online.get(new UUID(0, 1));
            var inv = player.getInventory();
            ItemStack[] original = new ItemStack[41];
            var bow = mock(ItemStack.class);
            var stored = mock(ItemStack.class);
            when(bow.clone()).thenReturn(stored);
            original[6] = bow;
            original[40] = bow;
            when(inv.getContents()).thenReturn(original);
            when(inv.getHeldItemSlot()).thenReturn(6);
            var speed = mock(AttributeInstance.class);
            var jump = mock(AttributeInstance.class);
            when(player.getAttribute(Attribute.MOVEMENT_SPEED)).thenReturn(speed);
            when(player.getAttribute(Attribute.JUMP_STRENGTH)).thenReturn(jump);
            var border = mock(WorldBorder.class);
            m.server.when(Bukkit::createWorldBorder).thenReturn(border);
            var current = new AtomicReference<WorldBorder>();
            when(player.getWorldBorder()).thenAnswer(c -> current.get());
            doAnswer(
                            c -> {
                                current.set(c.getArgument(0));
                                return null;
                            })
                    .when(player)
                    .setWorldBorder(any());
            var compass = new Location(m.world, 7, 70, 3);
            when(player.getCompassTarget()).thenReturn(compass);
            when(player.getMaxFreezeTicks()).thenReturn(140);
            var shell = mock(BlockDisplay.class);
            var pieces =
                    List.of(
                            mock(BlockDisplay.class),
                            mock(BlockDisplay.class),
                            mock(BlockDisplay.class));
            var displays = new ArrayDeque<BlockDisplay>();
            displays.add(shell);
            displays.addAll(pieces);
            for (var display : displays) {
                var entityId = UUID.randomUUID();
                when(display.getUniqueId()).thenReturn(entityId);
                m.server.when(() -> Bukkit.getEntity(entityId)).thenReturn(display);
            }
            when(m.world.spawn(
                            any(Location.class),
                            eq(BlockDisplay.class),
                            ArgumentMatchers.<Consumer<? super BlockDisplay>>any()))
                    .thenAnswer(
                            c -> {
                                var display = displays.removeFirst();
                                c.<Consumer<BlockDisplay>>getArgument(2).accept(display);
                                return display;
                            });
            var field = new HuntField(m.slot.plugin(), m.map, m.gates);
            var plan = mock(HuntFloorPlan.class);
            set(field, "plan", plan);
            set(m.session, "field", field);
            field.equip(player, m.teams.getFirst());
            field.outlines.sync(player, List.of(player, ally), List.of());
            game.coldFreeze(ally.getUniqueId());
            game.pick(id, ally.getUniqueId());
            game.advanceTo(21);
            game.coldFreeze(id);
            try (var stacks = mockConstruction(ItemStack.class)) {
                field.freeze(player);
            }
            // Clearing everything would also strip the team armour that identifies the player.
            verify(inv, never()).clear();
            verify(inv).setItemInOffHand(null);
            verify(shell).setPersistent(false);
            verify(player).hideEntity(m.slot.plugin(), shell);
            verify(player).setFreezeTicks(140);
            verify(speed).addTransientModifier(any());
            verify(jump).addTransientModifier(any());
            when(player.getFreezeTicks()).thenReturn(140);
            switch (exit) {
                case THAW -> {
                    game.pick(ally.getUniqueId(), id);
                    field.thaw(player, game, false);
                    var saved = ArgumentCaptor.forClass(ItemStack[].class);
                    verify(inv).setContents(saved.capture());
                    var expected = original.clone();
                    expected[6] = expected[40] = stored;
                    assertArrayEquals(expected, saved.getValue());
                    verify(inv).setHeldItemSlot(6);
                    verify(player).setCooldown(Material.DIAMOND_PICKAXE, 280);
                    assertSame(border, player.getWorldBorder());
                }
                case ELIMINATE -> {
                    while (m.session.clock().tick() < 21) m.session.clock().advance();
                    when(player.getY()).thenReturn(45d);
                    m.session.step();
                    assertFalse(game.alive(id));
                    verify(m.slot.recoveryMechanic()).sideline(eq(player), any(), eq(m.spawn));
                }
                case QUIT -> m.quit(player);
                case REMOVAL -> m.session.removeRuntimePlayers(Set.of(id));
                case SETTLE -> m.session.onSettlementStarted();
                case ABORT -> m.session.onPostGameSettlement(false);
                case RESET -> m.session.resetArena();
                case CLOSE -> m.session.onClose();
            }
            verify(shell).remove();
            verify(speed, times(2)).removeModifier(FrozenPlayers.LOCK);
            verify(jump, times(2)).removeModifier(FrozenPlayers.LOCK);
            verify(player, atLeastOnce()).setFreezeTicks(0);
            if (exit == Exit.THAW) field.clear(player);
            assertNull(player.getWorldBorder());
            verify(player).setCompassTarget(compass);
            verify(player).lockFreezeTicks(false);
            verify(player).setCooldown(Material.BOW, 0);
            verify(player).setCooldown(Material.DIAMOND_PICKAXE, 0);
            verify(m.slot.plugin().getGlowingEntities()).unsetGlowing(ally, player);
            verify(plan).clear(player);
            field.clear(player);
            boolean leavesIce = exit == Exit.QUIT || exit == Exit.ELIMINATE;
            assertEquals(leavesIce ? 0 : 3, displays.size());
            for (var piece : pieces) verify(piece, never()).remove();
            m.session.onClose();
            m.session.onClose();
            for (var piece : pieces) {
                verify(piece, times(leavesIce ? 1 : 0)).setPersistent(false);
                verify(piece, times(leavesIce ? 1 : 0)).remove();
            }
            verify(shell).remove();
            verify(plan).close();
            verify(player).setWorldBorder(null);
        }
    }
}
