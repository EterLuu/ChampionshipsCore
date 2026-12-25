package ink.ziip.championshipscore.games.buildmart.mechanics;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.MapColorMatcher;
import ink.ziip.championshipscore.platform.bukkit.map.*;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;
import java.util.function.Function;

/** One north-up image per round. Only loaded chunks contribute to the survey. */
public final class BuildMartArenaMap implements AutoCloseable {
    private static final int SCALE = 2;
    private final VirtualMapChannel channel;
    private final World world;
    private final int centerX, centerZ;
    private final Function<Player, List<Player>> allies;
    private final Map<String, Component> captions = new HashMap<>();

    public BuildMartArenaMap(
            World world, int centerX, int centerZ, Function<Player, List<Player>> allies) {
        this(world, centerX, centerZ, allies, PacketMapSender.PACKET_EVENTS);
    }

    BuildMartArenaMap(
            World world,
            int centerX,
            int centerZ,
            Function<Player, List<Player>> allies,
            PacketMapSender sender) {
        this.world = world;
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.allies = allies;
        var pixels = raster(world, centerX, centerZ);
        channel = new VirtualMapChannel(SCALE, sender);
        channel.updatePixels(pixels);
    }

    static byte[] raster(World world, int centerX, int centerZ) {
        byte[] pixels = new byte[16384];
        Arrays.fill(pixels, MapColorMatcher.matchColor(0x25, 0x30, 0x39));
        int min = world.getMinHeight(), max = world.getMaxHeight();
        int[] heights = new int[128];
        Arrays.fill(heights, min);
        // Sample the centre of each 4x4 cell. Traverse a chunk strip at a time in north-south
        // order.
        for (int x0 = 0; x0 < 128; ) {
            int x = centerX - 256 + 4 * x0 + 2;
            int width = Math.min(128 - x0, 4 - ((x & 15) >> 2));
            for (int z0 = 0; z0 < 128; ) {
                int z = centerZ - 256 + 4 * z0 + 2;
                int depth = Math.min(128 - z0, 4 - ((z & 15) >> 2));
                if (world.isChunkLoaded(x >> 4, z >> 4)) {
                    var snapshot =
                            world.getChunkAt(x >> 4, z >> 4).getChunkSnapshot(true, false, false);
                    for (int dz = 0; dz < depth; dz++)
                        for (int dx = 0; dx < width; dx++) {
                            int lx = (x + dx * 4) & 15, lz = (z + dz * 4) & 15;
                            int y = snapshot.getHighestBlockYAt(lx, lz);
                            if (y < min || y >= max) continue;
                            var type = snapshot.getBlockType(lx, y, lz);
                            if (type == Material.AIR
                                    || type == Material.VOID_AIR
                                    || type == Material.CAVE_AIR) continue;
                            var color = snapshot.getBlockData(lx, y, lz).getMapColor();
                            int north = heights[x0 + dx];
                            heights[x0 + dx] = y;
                            int shade =
                                    north == min ? 95 : Math.clamp(95 + (y - north) * 4, 72, 100);
                            pixels[(z0 + dz) * 128 + x0 + dx] =
                                    MapColorMatcher.matchColor(
                                            color.getRed() * shade / 100,
                                            color.getGreen() * shade / 100,
                                            color.getBlue() * shade / 100);
                        }
                }
                z0 += depth;
            }
            x0 += width;
        }
        return pixels;
    }

    public void equipSpectator(Player viewer) {
        var item = new ItemStack(Material.FILLED_MAP);
        VirtualMaps.bindMapId(item, channel.mapId());
        item.editMeta(
                meta ->
                        meta.displayName(
                                LegacyText.component(
                                        MessageConfig.codeText("spectator.map-build"))));
        viewer.getInventory().setItem(4, item);
        push(viewer);
    }

    public void clearSpectator(Player viewer) {
        forget(viewer.getUniqueId());
        if (VirtualMaps.boundTo(viewer.getInventory().getItem(4), channel.mapId()))
            viewer.getInventory().setItem(4, null);
    }

    public ItemStack item() {
        var item = new ItemStack(Material.FILLED_MAP);
        VirtualMaps.bindMapId(item, channel.mapId());
        return item;
    }

    public void equip(Player viewer) {
        viewer.getInventory().setItemInOffHand(item());
        push(viewer);
    }

    public void push(Player viewer) {
        if (!world.equals(viewer.getWorld())) {
            forget(viewer.getUniqueId());
            return;
        }
        var icons = new ArrayList<DecorationSpec>();
        for (var p : allies.apply(viewer))
            if (world.equals(p.getWorld())) icons.add(pointer(p, false));
        icons.add(pointer(viewer, true));
        channel.push(viewer, icons);
    }

    private DecorationSpec pointer(Player p, boolean self) {
        var c =
                BuildMartSelfMapRenderer.project(
                        p.getX(),
                        p.getZ(),
                        p.getYaw(),
                        centerX,
                        centerZ,
                        SCALE,
                        self,
                        self ? null : p.getName());
        return new DecorationSpec(
                !c.inBounds() ? "player_off_map" : self ? "red_marker" : "frame",
                c.x(),
                c.z(),
                c.rotation(),
                self
                        ? null
                        : captions.computeIfAbsent(
                                c.label(), n -> Component.text(n, TextColor.color(0x31E061))));
    }

    public void forget(UUID id) {
        channel.forget(id);
    }

    @Override
    public void close() {
        channel.close();
    }
}
