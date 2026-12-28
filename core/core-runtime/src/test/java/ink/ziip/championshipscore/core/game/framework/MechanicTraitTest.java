package ink.ziip.championshipscore.core.game.framework;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.instance.GameAudience;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

class MechanicTraitTest {
    @Test
    void countdownOnlyConstrainsParticipantsUntilPhaseExit() {
        var trait = new RoundCountdownTrait();
        var graph =
                new PhaseGraph<GameStageEnum>()
                        .attach(trait)
                        .phase(GameStageEnum.COUNTDOWN, () -> {}, () -> {}, () -> {});
        var audience = mock(GameAudience.class);
        var sound = mock(Runnable.class);
        graph.next();
        assertTrue(trait.frozen(true, true));
        assertFalse(trait.frozen(false, true));
        assertFalse(trait.frozen(true, false));
        trait.tick(audience, "3", "wait", "3", sound, () -> true);
        verify(audience).title("3", "wait");
        verify(audience).actionBar("3");
        verify(sound).run();
        graph.reset();
        assertFalse(trait.frozen(true, true));
        trait.tick(audience, "2", "wait", "2", sound, () -> true);
        verifyNoMoreInteractions(audience, sound);
    }

    @Test
    void triggerEdgesAndFirstOverlappingCheckpoint() {
        var trigger = new SpatialTriggerTrait();
        var at = new Location(null, 2, 3, 4);
        assertTrue(trigger.inside(at, new Vector(0, 0, 0), new Vector(2, 3, 4)));
        assertFalse(trigger.below(at, 3));
        assertTrue(trigger.atOrBelow(at, 3));
        assertEquals("first", trigger.first(at, List.of("first", "second"), (pad, loc) -> true));
        assertNull(trigger.first(at, List.of(1, 2), (pad, loc) -> loc.getY() < pad));
    }

    @Test
    void kitClonesItemsAndRespectsLockedSlots() {
        var player = mock(Player.class);
        var inv = mock(PlayerInventory.class);
        var stack = mock(ItemStack.class);
        var copy = mock(ItemStack.class);
        var team = mock(ChampionshipTeam.class);
        when(player.getInventory()).thenReturn(inv);
        when(stack.clone()).thenReturn(copy);
        when(team.getHelmet()).thenReturn(stack);
        var kit =
                new KitAndEquipmentTrait.Kit(
                        KitAndEquipmentTrait.Armor.HELMET, Map.of(1, stack), Set.of(1), true);
        new KitAndEquipmentTrait().equip(player, team, kit);
        verify(inv).clear();
        verify(inv).setHelmet(copy);
        verify(inv).setItem(1, copy);
        assertFalse(kit.canDrop(1));
        assertFalse(kit.canMove(1));
        assertTrue(kit.canDrop(2));
    }

    @Test
    void bootsOnlyArmorLeavesEveryOtherPieceEmpty() {
        var player = mock(Player.class);
        var inv = mock(PlayerInventory.class);
        var boots = mock(ItemStack.class);
        var copy = mock(ItemStack.class);
        var team = mock(ChampionshipTeam.class);
        when(player.getInventory()).thenReturn(inv);
        when(boots.clone()).thenReturn(copy);
        when(team.getBoots()).thenReturn(boots);
        new KitAndEquipmentTrait().armor(player, team, KitAndEquipmentTrait.Armor.BOOTS);
        verify(inv).setHelmet(null);
        verify(inv).setChestplate(null);
        verify(inv).setLeggings(null);
        verify(inv).setBoots(copy);
    }

    @Test
    void respawnRechecksConnectionAfterSynchronousListeners() {
        var area = mock(ArenaSlot.class);
        var player = mock(Player.class);
        var spigot = mock(Player.Spigot.class);
        when(player.spigot()).thenReturn(spigot);
        var after = mock(Runnable.class);
        var trait = new RespawnAndSpectateTrait(area, mock(RuntimePlugin.class));
        trait.respawn(player, 40, after);
        var action = ArgumentCaptor.forClass(Runnable.class);
        verify(area).scheduleParticipantRecovery(eq(player), action.capture(), eq(40L));
        action.getValue().run();
        verify(spigot).respawn();
        verifyNoInteractions(after);
        when(area.isCurrentParticipantConnection(0, player)).thenReturn(true);
        action.getValue().run();
        verify(after).run();
    }

    @Test
    void sidelineUsesManagedSpectatingAndTeleportRequiresAdmission() {
        var plugin = mock(RuntimePlugin.class);
        var games = mock(GameManager.class);
        var spectators = mock(SpectatorManager.class);
        var movement = mock(MovementAuthority.class);
        when(plugin.getGameManager()).thenReturn(games);
        when(games.getSpectatorManager()).thenReturn(spectators);
        when(plugin.getMovementAuthority()).thenReturn(movement);
        var player = mock(Player.class);
        var area = mock(ArenaSlot.class);
        var at = new Location(null, 1, 2, 3);
        var trait = new RespawnAndSpectateTrait(area, plugin);
        trait.sideline(player, SidelineReason.FINISHED, at);
        verify(spectators).sideline(player, area, SidelineReason.FINISHED, at);
        trait.deferSideline(player, SidelineReason.ELIMINATED, at, true);
        verify(spectators).scheduleSideline(player, area, SidelineReason.ELIMINATED, at, true);
        assertFalse(trait.teleport(player, at));
        verifyNoInteractions(movement);
        when(area.isGameplayParticipant(player)).thenReturn(true);
        trait.teleport(player, at);
        var order = inOrder(movement, player);
        order.verify(movement).notifyServerTeleport(player, 10);
        order.verify(player).teleport(at);
    }
}
