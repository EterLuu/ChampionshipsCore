package ink.ziip.championshipscore.games.frosthunter.presentation;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.MapColorMatcher;
import ink.ziip.championshipscore.platform.bukkit.map.*;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/** A single north-up raster at the entry floor. Only ally cursors vary by viewer. */
public final class HuntFloorPlan implements AutoCloseable {
    private static final byte WALL = color(0x28344c);
    private static final byte FLOOR = color(0xcee7e9);
    private static final byte VOID = color(0x536785);
    // Exact palette entries. The perceptual match would turn a bright cyan into the floor's grey.
    private static final byte RING = color(0x4040ff);
    private static final byte NEXT_RING = color(0xd87f33);

    private final double x, z, scale;
    private final List<BlockBox> outer, center;
    private final byte[] terrain = new byte[128 * 128];
    private final VirtualMapChannel channel;
    private final ItemStack item;
    private int lastRadius = -1, lastNext = -1;
    private boolean lastOuter, lastCenter;

    public HuntFloorPlan(FrostHunterConfig map) {
        var origin = map.getBorderCenter();
        x = origin.getX();
        z = origin.getZ();
        scale = 122 / map.getInitialSize();
        outer = map.gates(FrostHunterConfig.GateList.OUTER);
        center = map.gates(FrostHunterConfig.GateList.CENTER);
        var world = origin.getWorld();
        int y = map.getGameSpawnPoint().getBlockY();
        var min = map.getAreaPos1();
        var max = map.getAreaPos2();
        Arrays.fill(terrain, VOID);
        for (int row = 0; row < 128; row++)
            for (int col = 0; col < 128; col++) {
                int bx = (int) Math.floor(x + (col - 63.5) / scale),
                        bz = (int) Math.floor(z + (row - 63.5) / scale);
                if (bx < min.getBlockX()
                        || bz < min.getBlockZ()
                        || bx > max.getBlockX()
                        || bz > max.getBlockZ()
                        || !world.isChunkLoaded(bx >> 4, bz >> 4)) continue;
                terrain[row * 128 + col] = sample(world, bx, y, bz);
            }
        item = new ItemStack(Material.FILLED_MAP);
        item.editMeta(
                meta ->
                        meta.displayName(
                                LegacyText.component(
                                        MessageConfig.codeText("games.FrostHunter.map"))));
        channel = new VirtualMapChannel(0);
        try {
            VirtualMaps.bindMapId(item, channel.mapId());
        } catch (RuntimeException failure) {
            channel.close();
            throw failure;
        }
    }

    private static byte sample(World world, int x, int y, int z) {
        Block feet = world.getBlockAt(x, y, z);
        boolean headClear = clear(world.getBlockAt(x, y + 1, z));
        if (!clear(feet)) {
            return headClear && isStep(feet) && clear(world.getBlockAt(x, y + 2, z)) ? FLOOR : WALL;
        }

        boolean belowClear = clear(world.getBlockAt(x, y - 1, z));
        if (headClear && !belowClear) return FLOOR;
        if (belowClear && !world.getBlockAt(x, y - 2, z).isPassable()) return FLOOR;
        return headClear ? VOID : WALL;
    }

    private static boolean clear(Block block) {
        return block.isPassable() || block.getType().name().endsWith("_CARPET");
    }

    private static boolean isStep(Block block) {
        // One layer of these still separates routes: too tall to jump, or see-through.
        Material type = block.getType();
        String name = type.name();
        return type != Material.BARRIER
                && !name.endsWith("_FENCE")
                && !name.endsWith("_WALL")
                && !name.endsWith("_PANE");
    }

    public ItemStack item() {
        return item.clone();
    }

    private static byte color(int rgb) {
        return MapColorMatcher.matchColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255);
    }

    private int pixel(double offset) {
        return Math.clamp((int) Math.floor(64 + offset * scale), 0, 127);
    }

    private byte cursor(double offset) {
        return (byte) Math.clamp(Math.round(offset * scale * 2), -128, 127);
    }

    public void draw(double size, double next, boolean outerOpen, boolean centerOpen) {
        int radius = Math.max(1, (int) Math.round(size * scale / 2)),
                upcoming = (int) Math.round(next * scale / 2);
        if (radius == lastRadius
                && upcoming == lastNext
                && outerOpen == lastOuter
                && centerOpen == lastCenter) return;
        byte[] pixels = terrain.clone();
        gates(pixels, outer, outerOpen);
        gates(pixels, center, centerOpen);
        if (upcoming > 0 && upcoming < radius) square(pixels, upcoming, NEXT_RING, 2);
        square(pixels, radius, RING, 1);
        channel.updatePixels(pixels);
        lastRadius = radius;
        lastNext = upcoming;
        lastOuter = outerOpen;
        lastCenter = centerOpen;
    }

    private void gates(byte[] pixels, List<BlockBox> gates, boolean open) {
        byte ink = color(open ? 0x40cf47 : 0xed3939);
        for (var gate : gates) {
            var lo = gate.min();
            var hi = gate.max();
            int start = pixel(lo.getX() - x), end = pixel(hi.getX() + 1 - x);
            for (int r = pixel(lo.getZ() - z); r <= pixel(hi.getZ() + 1 - z); r++)
                Arrays.fill(pixels, r * 128 + start, r * 128 + end + 1, ink);
        }
    }

    private static void square(byte[] pixels, int radius, byte ink, int step) {
        int lo = 64 - radius, hi = 63 + radius;
        for (int i = lo; i <= hi; i += step) {
            pixels[i * 128 + lo] =
                    pixels[i * 128 + hi] = pixels[lo * 128 + i] = pixels[hi * 128 + i] = ink;
        }
    }

    private DecorationSpec pointer(Player p, boolean own) {
        return new DecorationSpec(
                own ? "player" : "frame",
                cursor(p.getX() - x),
                cursor(p.getZ() - z),
                (byte) Math.floorMod(Math.round(p.getYaw() / 22.5f), 16),
                own ? null : Component.text(p.getName()));
    }

    public void push(Player viewer, List<Player> allies) {
        var icons = new ArrayList<DecorationSpec>();
        for (var ally : allies)
            if (ally != viewer && ally.getWorld() == viewer.getWorld())
                icons.add(pointer(ally, false));
        icons.add(pointer(viewer, true));
        channel.push(viewer, icons);
    }

    public void clear(Player player) {
        channel.forget(player.getUniqueId());
    }

    @Override
    public void close() {
        channel.close();
    }
}
