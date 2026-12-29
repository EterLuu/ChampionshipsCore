package ink.ziip.championshipscore.games.frosthunter.presentation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.frosthunter.config.*;
import ink.ziip.championshipscore.platform.bukkit.map.*;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

class HuntFloorPlanTest {
    @Test
    void redrawsOnlyChangedGateAndBorderPixelsAndUsesLocalAllyCursors() {
        var map = mock(FrostHunterConfig.class);
        var world = mock(World.class);
        var spawn = new Location(world, 1000, 70, -500);
        when(map.getBorderCenter()).thenReturn(spawn);
        when(map.getGameSpawnPoint()).thenReturn(spawn);
        when(map.getAreaPos1()).thenReturn(new Vector(930, 40, -570));
        when(map.getAreaPos2()).thenReturn(new Vector(1070, 90, -430));
        when(map.getInitialSize()).thenReturn(122d);
        var gate = new Vector(1000, 70, -500);
        when(map.gates(FrostHunterConfig.GateList.OUTER)).thenReturn(List.of(new Gate(gate, gate)));
        var player = mock(Player.class);
        when(player.getWorld()).thenReturn(world);
        when(player.getX()).thenReturn(1000d);
        when(player.getZ()).thenReturn(-500d);
        var ally = mock(Player.class);
        when(ally.getWorld()).thenReturn(world);
        when(ally.getX()).thenReturn(1002d);
        when(ally.getZ()).thenReturn(-506d);
        when(ally.getName()).thenReturn("Ally");
        try (var maps = mockStatic(VirtualMaps.class);
                var items = mockConstruction(ItemStack.class);
                var channels = mockConstruction(VirtualMapChannel.class)) {
            var plan = new HuntFloorPlan(map);
            var channel = channels.constructed().getFirst();
            plan.draw(122, 34, false, false);
            plan.draw(122, 34, false, false);
            plan.draw(122, 34, true, false);
            var data = ArgumentCaptor.forClass(byte[].class);
            verify(channel, times(2)).updatePixels(data.capture());
            var closed = data.getAllValues().getFirst();
            var opened = data.getValue();
            assertNotEquals(closed[64 * 128 + 64], opened[64 * 128 + 64]);
            assertNotEquals(opened[0], opened[3 * 128 + 3]);
            assertNotEquals(opened[0], opened[47 * 128 + 47]);
            assertNotEquals(opened[3 * 128 + 3], opened[47 * 128 + 47]);
            plan.push(player, List.of(player, ally));
            verify(channel)
                    .push(
                            player,
                            List.of(
                                    new DecorationSpec(
                                            "frame",
                                            (byte) 4,
                                            (byte) -12,
                                            (byte) 0,
                                            Component.text("Ally")),
                                    new DecorationSpec(
                                            "player", (byte) 0, (byte) 0, (byte) 0, null)));
            plan.close();
            verify(channel).close();
        }
    }
}
