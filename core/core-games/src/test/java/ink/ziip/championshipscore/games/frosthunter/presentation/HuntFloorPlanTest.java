package ink.ziip.championshipscore.games.frosthunter.presentation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.games.frosthunter.config.*;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.MapColorMatcher;
import ink.ziip.championshipscore.platform.bukkit.map.*;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

class HuntFloorPlanTest {
    private static Block block(Material type, boolean passable) {
        var block = mock(Block.class);
        when(block.getType()).thenReturn(type);
        when(block.isPassable()).thenReturn(passable);
        return block;
    }

    @Test
    void mapsWalkableStepsAndDecorationsWithoutResamplingOrLoadingChunks() {
        var map = mock(FrostHunterConfig.class);
        var world = mock(World.class);
        when(map.getBorderCenter()).thenReturn(new Location(world, 0, -34, 0));
        when(map.getGameSpawnPoint()).thenReturn(new Location(world, 0, -50, 0));
        when(map.getAreaPos1()).thenReturn(new Vector(0, -52, 0));
        when(map.getAreaPos2()).thenReturn(new Vector(32, -30, 0));
        when(map.getInitialSize()).thenReturn(122d);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.isChunkLoaded(1, 0)).thenReturn(true);

        var air = block(Material.AIR, true);
        var stone = block(Material.STONE, false);
        var light = block(Material.LIGHT, true);
        var sign = block(Material.OAK_WALL_SIGN, true);
        var carpet = block(Material.GRAY_CARPET, false);
        var banner = block(Material.WHITE_BANNER, true);
        var button = block(Material.OAK_BUTTON, true);
        var fence = block(Material.OAK_FENCE, false);
        var pane = block(Material.GLASS_PANE, false);
        var barrier = block(Material.BARRIER, false);
        var masonry = block(Material.ANDESITE_WALL, false);
        byte floor = MapColorMatcher.matchColor(0xce, 0xe7, 0xe9);
        byte wall = MapColorMatcher.matchColor(0x28, 0x34, 0x4c);
        byte empty = MapColorMatcher.matchColor(0x53, 0x67, 0x85);

        // Layers start two blocks below the first spawn. Unspecified layers are air.
        record Column(String name, byte expected, Block... layers) {}
        var columns =
                List.of(
                        new Column("flat floor", floor, air, stone),
                        new Column("raised platform", floor, air, stone, stone),
                        new Column("lower platform", floor, stone),
                        new Column("two-high cover", wall, air, stone, stone, stone),
                        new Column("wall sign", floor, air, stone, air, sign),
                        new Column("lit doorway", floor, air, stone, light, air, stone),
                        new Column("void", empty),
                        new Column("fence", wall, air, stone, fence),
                        new Column("pane", wall, air, stone, pane),
                        new Column("barrier", wall, air, stone, barrier),
                        new Column("masonry wall", wall, air, stone, masonry),
                        new Column("carpet on step", floor, air, stone, stone, carpet),
                        new Column("low ceiling above step", wall, air, stone, stone, air, stone),
                        new Column("banner", floor, air, stone, banner, air, stone),
                        new Column("button", floor, air, stone, air, button),
                        new Column("lower floor under overhang", floor, stone, air, air, stone),
                        new Column("head obstruction", wall, air, stone, air, stone));
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(air);
        for (int x = 0; x < columns.size(); x++) {
            var layers = columns.get(x).layers();
            for (int i = 0; i < layers.length; i++)
                when(world.getBlockAt(x, -52 + i, 0)).thenReturn(layers[i]);
        }

        try (var maps = mockStatic(VirtualMaps.class);
                var items = mockConstruction(ItemStack.class);
                var channels = mockConstruction(VirtualMapChannel.class);
                var plan = new HuntFloorPlan(map)) {
            verify(world, never()).getBlockAt(eq(32), anyInt(), anyInt());
            clearInvocations(world);
            plan.draw(122, 0, false, false);
            plan.draw(100, 0, true, false);
            verifyNoInteractions(world);
            var data = ArgumentCaptor.forClass(byte[].class);
            verify(channels.constructed().getFirst(), times(2)).updatePixels(data.capture());
            var pixels = data.getValue();
            int start = 64 * 128 + 64;
            for (int x = 0; x < columns.size(); x++) {
                var column = columns.get(x);
                assertEquals(column.expected(), pixels[start + x], column.name());
            }
            assertEquals(empty, pixels[start + 32], "unloaded chunk");
        }
    }

    /** Distance between the colours a player sees, after palette matching. */
    private static double contrast(byte ink, int rgb) {
        var a = MapColorMatcher.color(ink);
        var b =
                MapColorMatcher.color(
                        MapColorMatcher.matchColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255));
        return Math.sqrt(
                Math.pow(a.getRed() - b.getRed(), 2)
                        + Math.pow(a.getGreen() - b.getGreen(), 2)
                        + Math.pow(a.getBlue() - b.getBlue(), 2));
    }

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
        when(map.gates(FrostHunterConfig.GateList.OUTER))
                .thenReturn(List.of(new BlockBox(gate, gate)));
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
            for (byte ring : new byte[] {opened[3 * 128 + 3], opened[47 * 128 + 47]})
                for (int ground : new int[] {0xcee7e9, 0x28344c, 0x536785})
                    assertTrue(contrast(ring, ground) > 100, "ring stands out from the terrain");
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
