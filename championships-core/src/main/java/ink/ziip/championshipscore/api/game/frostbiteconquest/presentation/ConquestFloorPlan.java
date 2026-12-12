package ink.ziip.championshipscore.api.game.frostbiteconquest.presentation;

import ink.ziip.championshipscore.api.game.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapCursor;
import org.bukkit.map.MapCursorCollection;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.awt.image.BufferedImage;
import java.util.Collection;
import java.util.List;
import java.util.stream.IntStream;

/** North-up architectural cutaway, sampled before the match and shared by all its players. */
public final class ConquestFloorPlan {
    private static final int SIZE = 128;
    private MapView view;
    private ItemStack item;

    private final MapCursor[] flags = new MapCursor[13];
    private Bounds bounds;

    public void clearFlags() {
        java.util.Arrays.fill(flags, null);
    }

    public void flag(int site, Location loc, ChampionshipTeam team) {
        if (team == null) {
            flags[site] = null;
            return;
        }
        var type =
                org.bukkit.Registry.MAP_DECORATION_TYPE.get(
                        org.bukkit.NamespacedKey.minecraft(
                                "banner_"
                                        + team.getColorName().toLowerCase(java.util.Locale.ROOT)));
        flags[site] =
                new MapCursor(
                        bounds.cursorCoordinate(loc.getX(), bounds.minX, bounds.maxX),
                        bounds.cursorCoordinate(loc.getZ(), bounds.minZ, bounds.maxZ),
                        (byte) 8,
                        type == null ? MapCursor.Type.BANNER_WHITE : type,
                        true,
                        LegacyText.component(team.getColoredName()));
    }

    public record Bounds(int minX, int maxX, int minZ, int maxZ) {
        public static Bounds from(ConquestConfig config, Location core) {
            Vector a = config.getAreaPos1(), b = config.getAreaPos2();
            if (a == null || b == null) {
                // Older snapshot-only arenas have no selection. Conquest uses a 96-block
                // half-field.
                int x = core.getBlockX(), z = core.getBlockZ();
                return new Bounds(x - 96, x + 96, z - 96, z + 96);
            }
            return new Bounds(
                    Math.min(a.getBlockX(), b.getBlockX()),
                    Math.max(a.getBlockX(), b.getBlockX()),
                    Math.min(a.getBlockZ(), b.getBlockZ()),
                    Math.max(a.getBlockZ(), b.getBlockZ()));
        }

        private double span() {
            return Math.max((double) maxX - minX, (double) maxZ - minZ);
        }

        private byte cursorCoordinate(double position, int min, int max) {
            // Pixel centres sample block centres. Map cursors use two units per pixel.
            double center = ((double) min + max + 1) / 2;
            if (span() == 0) return 0;
            return (byte)
                    Math.clamp(
                            Math.round((position - center) * (2 * (SIZE - 1)) / span()), -128, 127);
        }

        private int[] samples(int min, int max) {
            double span = span();
            double start = ((double) min + max - span) / 2;
            return IntStream.range(0, SIZE)
                    .map(i -> (int) Math.round(start + i * span / (SIZE - 1)))
                    .toArray();
        }

        private int[] chunks(int min, int max) {
            return IntStream.of(samples(min, max))
                    .filter(v -> v >= min && v <= max)
                    .map(v -> v >> 4)
                    .distinct()
                    .toArray();
        }

        public void addPreloadLocations(World world, Collection<Location> locations) {
            int[] zs = chunks(minZ, maxZ);
            for (int x : chunks(minX, maxX))
                for (int z : zs) locations.add(new Location(world, x << 4, 0, z << 4));
        }
    }

    public void prepare(Location core, Bounds bounds) {
        this.bounds = bounds;
        clearFlags();
        World world = core.getWorld();
        int floor = core.getBlockY() - 1;
        int[] xs = bounds.samples(bounds.minX, bounds.maxX),
                zs = bounds.samples(bounds.minZ, bounds.maxZ);
        var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int wx = xs[x], wz = zs[z];
                int color =
                        wx < bounds.minX || wx > bounds.maxX || wz < bounds.minZ || wz > bounds.maxZ
                                ? 0x253039
                                : column(world, wx, wz, floor);
                image.setRGB(x, z, color);
            }
        }
        if (view == null) view = Bukkit.createMap(world);
        view.setWorld(world);
        view.setTrackingPosition(false);
        view.setUnlimitedTracking(false);
        view.setLocked(true);
        List.copyOf(view.getRenderers()).forEach(view::removeRenderer);
        view.addRenderer(new PlanRenderer(image));
        view.addRenderer(new HolderRenderer(bounds));
        item = new ItemStack(Material.FILLED_MAP);
        item.editMeta(
                MapMeta.class,
                meta -> {
                    meta.setMapView(view);
                    meta.displayName(
                            LegacyText.component(MessageConfig.codeText("conquest.floor-plan")));
                });
    }

    private static int column(World world, int x, int z, int floor) {
        Block ground = world.getBlockAt(x, floor, z);
        int top = world.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE);
        if (top < world.getMinHeight()
                || (top == world.getMinHeight() && world.getBlockAt(x, top, z).isEmpty()))
            return 0x253039;
        boolean blocked =
                !world.getBlockAt(x, floor + 1, z).isPassable()
                        || !world.getBlockAt(x, floor + 2, z).isPassable();
        // Reveal the paths under roofs. For walls and cliffs retain the surface material.
        Block material = blocked || ground.isEmpty() ? world.getBlockAt(x, top, z) : ground;
        var color = material.getBlockData().getMapColor();
        double shade = blocked ? .52 : .72;
        int light = blocked ? 0 : 66;
        return ((int) (shade * color.getRed()) + light) << 16
                | ((int) (shade * color.getGreen()) + light) << 8
                | ((int) (shade * color.getBlue()) + light);
    }

    public void equip(Player player) {
        if (item != null) player.getInventory().setItemInOffHand(item.clone());
    }

    public void remove(Player player) {
        if (item != null && item.isSimilar(player.getInventory().getItemInOffHand()))
            player.getInventory().setItemInOffHand(null);
    }

    public void dispose() {
        if (view != null) List.copyOf(view.getRenderers()).forEach(view::removeRenderer);
        view = null;
        item = null;
    }

    private static final class PlanRenderer extends MapRenderer {
        private final BufferedImage image;
        private MapCanvas drawn;

        private PlanRenderer(BufferedImage image) {
            super(false);
            this.image = image;
        }

        @Override
        public void render(
                @NotNull MapView view, @NotNull MapCanvas canvas, @NotNull Player ignored) {
            if (drawn == canvas) return;
            canvas.drawImage(0, 0, image);
            drawn = canvas;
        }
    }

    /** A separate contextual layer keeps each holder's arrow off everyone else's map. */
    private final class HolderRenderer extends MapRenderer {
        private final Bounds bounds;

        private HolderRenderer(Bounds bounds) {
            super(true);
            this.bounds = bounds;
        }

        @Override
        public void render(
                @NotNull MapView view, @NotNull MapCanvas canvas, @NotNull Player holder) {
            var cursors = new MapCursorCollection();
            for (var flag : flags) if (flag != null) cursors.addCursor(flag);
            if (holder.getWorld().equals(view.getWorld())) {
                var position = holder.getLocation();
                byte x = bounds.cursorCoordinate(position.getX(), bounds.minX, bounds.maxX);
                byte z = bounds.cursorCoordinate(position.getZ(), bounds.minZ, bounds.maxZ);
                byte direction = (byte) Math.floorMod(Math.round(position.getYaw() / 22.5F), 16);
                cursors.addCursor(new MapCursor(x, z, direction, MapCursor.Type.PLAYER, true));
            }
            canvas.setCursors(cursors);
        }
    }
}
