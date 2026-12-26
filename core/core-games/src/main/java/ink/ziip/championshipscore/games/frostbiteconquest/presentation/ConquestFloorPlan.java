package ink.ziip.championshipscore.games.frostbiteconquest.presentation;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.MapColorMatcher;
import ink.ziip.championshipscore.platform.bukkit.map.*;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;

/** North-up architectural tactical map, supporting both half-harbor and full-harbor views. */
public final class ConquestFloorPlan {
    public record AllyMarker(Player player, boolean frozen) {}

    private static final int SIZE = 128;
    private static final Function<Player, List<AllyMarker>> NO_ALLIES = ignored -> List.of();

    private static final int AMBER = 0xFFB830;
    private static final int ICE = 0x8CD4FF;
    private static final int PREVIEW_CYAN = 0x35F2FF;

    private VirtualMapChannel channel;
    private ItemStack item;
    private World world;
    private Bounds bounds;
    private Function<Player, List<AllyMarker>> alliesProvider = NO_ALLIES;
    private final Map<String, Component> captions = new HashMap<>(),
            frozenCaptions = new HashMap<>();
    private int[] baseRgb;
    private byte[] basePixels;
    private SiteOverlay[] previous;
    private List<DecorationSpec> flags = List.of();

    public record SiteOverlay(
            boolean open,
            boolean preview,
            int pixelX,
            int pixelZ,
            int pixelRadius,
            byte cursorX,
            byte cursorZ,
            @Nullable ChampionshipTeam owner,
            int teamRgb,
            boolean contested,
            String rateLabel) {
        public SiteOverlay(
                boolean open,
                int pixelX,
                int pixelZ,
                int pixelRadius,
                byte cursorX,
                byte cursorZ,
                @Nullable ChampionshipTeam owner,
                int teamRgb,
                boolean contested,
                String rateLabel) {
            this(
                    open,
                    false,
                    pixelX,
                    pixelZ,
                    pixelRadius,
                    cursorX,
                    cursorZ,
                    owner,
                    teamRgb,
                    contested,
                    rateLabel);
        }

        static SiteOverlay project(
                Bounds bounds,
                int site,
                Location loc,
                boolean open,
                ChampionshipTeam owner,
                boolean contested,
                String rate) {
            return project(bounds, site, loc, open, false, owner, contested, rate);
        }

        static SiteOverlay project(
                Bounds bounds,
                int site,
                Location loc,
                boolean open,
                boolean preview,
                ChampionshipTeam owner,
                boolean contested,
                String rate) {
            int radius =
                    Math.clamp(
                            Math.round(
                                    (float) ConquestRound.radius(site)
                                            * (SIZE - 1)
                                            / (float) bounds.span()),
                            site >= 12 ? 6 : site >= 8 ? 5 : 4,
                            14);
            return new SiteOverlay(
                    open,
                    preview,
                    bounds.pixel(loc.getX(), bounds.minX, bounds.maxX),
                    bounds.pixel(loc.getZ(), bounds.minZ, bounds.maxZ),
                    radius,
                    bounds.cursorCoordinate(loc.getX(), bounds.minX, bounds.maxX),
                    bounds.cursorCoordinate(loc.getZ(), bounds.minZ, bounds.maxZ),
                    owner,
                    owner == null ? 0 : color(owner),
                    contested,
                    rate);
        }

        private static String dye(ChampionshipTeam owner) {
            String name = Objects.toString(owner.getColorName(), "").toLowerCase(Locale.ROOT);
            if (name.equals("aqua")) return "cyan";
            return Arrays.asList(TeamColors.names()).contains(name) ? name : "white";
        }

        private static int color(ChampionshipTeam team) {
            var code = team.getColorCode();
            if (code != null && !code.isBlank()) return TeamColors.fromHex(code).asRGB();
            return org.bukkit.DyeColor.valueOf(dye(team).toUpperCase(Locale.ROOT))
                    .getColor()
                    .asRGB();
        }

        DecorationSpec icon() {
            if (!open) return null;
            if (owner != null)
                return new DecorationSpec(
                        "banner_" + dye(owner),
                        cursorX,
                        cursorZ,
                        (byte) 8,
                        LegacyText.component(owner.getColoredName() + " " + rateLabel));
            return contested
                    ? new DecorationSpec("target_x", cursorX, cursorZ, (byte) 8, null)
                    : null;
        }

        void paint(int[] base, byte[] output) {
            if (!open && !preview) return;
            int r = pixelRadius;
            for (int z = Math.max(0, pixelZ - r); z <= Math.min(127, pixelZ + r); z++) {
                for (int x = Math.max(0, pixelX - r); x <= Math.min(127, pixelX + r); x++) {
                    int dx = x - pixelX, dz = z - pixelZ, i = z * 128 + x;
                    double distance = Math.sqrt(dx * dx + dz * dz);
                    if (preview && !open) {
                        if (distance > r + .4 || distance < r - 1.2) continue;
                        if (((x + z) & 1) != 0) continue;
                        output[i] = palette(blend(base[i], PREVIEW_CYAN, 85));
                        continue;
                    }
                    int ink, opacity;
                    if (owner != null) {
                        if (distance > r + .45) continue;
                        boolean border = distance > r - 1.1;
                        ink = teamRgb;
                        opacity = border ? 90 : 58;
                        if (border) {
                            if (contested
                                    && (((int) Math.floor(Math.atan2(dz, dx) * 4 / Math.PI)) & 1)
                                            != 0) ink = AMBER;
                            else ink = blend(ink, (base[i] >> 8 & 255) > 150 ? 0 : 0xFFFFFF, 15);
                        }
                    } else {
                        if (distance > r + .4) continue;
                        boolean ring = distance >= r - 1.2;
                        if (contested) {
                            if (!ring && (x + z) % 3 != 0) continue;
                            ink = AMBER;
                            opacity = ring ? 100 : 35;
                        } else {
                            ink = ICE;
                            opacity = ring ? 75 : distance == 0 ? 100 : 15;
                        }
                    }
                    output[i] = palette(blend(base[i], ink, opacity));
                }
            }
        }
    }

    private static int blend(int base, int ink, int percent) {
        int rgb = 0;
        for (int shift = 0; shift <= 16; shift += 8)
            rgb |=
                    (((base >> shift & 255) * (100 - percent) + (ink >> shift & 255) * percent + 50)
                                    / 100)
                            << shift;
        return rgb;
    }

    static byte palette(int rgb) {
        return MapColorMatcher.matchColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255);
    }

    public boolean insideBounds(Location loc) {
        if (bounds == null || loc == null) return true;
        int x = loc.getBlockX(), z = loc.getBlockZ();
        return x >= bounds.minX && x <= bounds.maxX && z >= bounds.minZ && z <= bounds.maxZ;
    }

    public SiteOverlay site(
            int site,
            Location loc,
            boolean open,
            ChampionshipTeam owner,
            boolean contested,
            String rate) {
        return site(site, loc, open, false, owner, contested, rate);
    }

    public SiteOverlay site(
            int site,
            Location loc,
            boolean open,
            boolean preview,
            ChampionshipTeam owner,
            boolean contested,
            String rate) {
        boolean visible = insideBounds(loc);
        return SiteOverlay.project(
                bounds, site, loc, open && visible, preview && visible, owner, contested, rate);
    }

    public void update(SiteOverlay[] sites) {
        if (Arrays.equals(previous, sites)) return;
        byte[] composed = basePixels.clone();
        var icons = new ArrayList<DecorationSpec>();
        for (var site : sites) {
            site.paint(baseRgb, composed);
            var icon = site.icon();
            if (icon != null) icons.add(icon);
        }
        channel.updatePixels(composed);
        flags = List.copyOf(icons);
        previous = sites.clone();
    }

    public record Bounds(int minX, int maxX, int minZ, int maxZ) {
        public static Bounds from(ConquestConfig config, Location core) {
            Vector a = config.getAreaPos1(), b = config.getAreaPos2();
            if (a == null || b == null) {
                int x = core.getBlockX(), z = core.getBlockZ();
                return new Bounds(x - 96, x + 96, z - 96, z + 96);
            }
            return new Bounds(
                    Math.min(a.getBlockX(), b.getBlockX()),
                    Math.max(a.getBlockX(), b.getBlockX()),
                    Math.min(a.getBlockZ(), b.getBlockZ()),
                    Math.max(a.getBlockZ(), b.getBlockZ()));
        }

        public Bounds halfHarbor(int half) {
            int midX = (minX + maxX) / 2;
            return half == 0
                    ? new Bounds(minX, midX + 6, minZ, maxZ)
                    : new Bounds(midX - 6, maxX, minZ, maxZ);
        }

        private double span() {
            return Math.max((double) maxX - minX, (double) maxZ - minZ);
        }

        int pixel(double position, int min, int max) {
            if (span() == 0) return 64;
            return Math.clamp(
                    Math.round(63.5 + (position - ((double) min + max + 1) / 2) * 127 / span()),
                    0,
                    127);
        }

        byte cursorCoordinate(double position, int min, int max) {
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
        prepare(core, bounds, NO_ALLIES);
    }

    public void prepare(
            Location core, Bounds bounds, Function<Player, List<AllyMarker>> alliesProvider) {
        prepare(core, bounds, alliesProvider, false);
    }

    public void prepare(
            Location core,
            Bounds bounds,
            Function<Player, List<AllyMarker>> alliesProvider,
            boolean fullHarborOverview) {
        var world = core.getWorld();
        initialize(
                world,
                bounds,
                raster(world, bounds, core.getBlockY() - 1),
                alliesProvider,
                PacketMapSender.PACKET_EVENTS);
        item = new ItemStack(Material.FILLED_MAP);
        VirtualMaps.bindMapId(item, channel.mapId());
        String titleKey =
                fullHarborOverview
                        ? "games.FrostbiteConquest.floor-plan-full"
                        : "games.FrostbiteConquest.floor-plan";
        item.editMeta(
                MapMeta.class,
                meta -> meta.displayName(LegacyText.component(MessageConfig.codeText(titleKey))));
    }

    void initialize(
            World world,
            Bounds bounds,
            int[] terrain,
            Function<Player, List<AllyMarker>> alliesProvider,
            PacketMapSender sender) {
        dispose();
        this.world = world;
        this.bounds = bounds;
        this.alliesProvider = alliesProvider == null ? NO_ALLIES : alliesProvider;
        baseRgb = terrain;
        basePixels = new byte[16384];
        for (int i = 0; i < basePixels.length; i++) basePixels[i] = palette(baseRgb[i]);
        channel = new VirtualMapChannel(0, sender);
        channel.updatePixels(basePixels);
    }

    private static int endOfChunk(int[] axis, int start) {
        int end = start + 1;
        while (end < SIZE && (axis[end] >> 4) == (axis[start] >> 4)) end++;
        return end;
    }

    static int[] raster(World world, Bounds bounds, int floor) {
        int[] xs = bounds.samples(bounds.minX, bounds.maxX),
                zs = bounds.samples(bounds.minZ, bounds.maxZ);
        int min = world.getMinHeight(), max = world.getMaxHeight();
        int[] pixels = new int[SIZE * SIZE];
        int empty = 0x253039;
        java.util.Arrays.fill(pixels, empty);
        Location scratch = new Location(world, 0, 0, 0);
        for (int z0 = 0, z1; z0 < SIZE; z0 = z1) {
            z1 = endOfChunk(zs, z0);
            if (zs[z1 - 1] < bounds.minZ || zs[z0] > bounds.maxZ) continue;
            for (int x0 = 0, x1; x0 < SIZE; x0 = x1) {
                x1 = endOfChunk(xs, x0);
                if (xs[x1 - 1] < bounds.minX || xs[x0] > bounds.maxX) continue;
                var chunk =
                        world.getChunkAt(xs[x0] >> 4, zs[z0] >> 4)
                                .getChunkSnapshot(true, false, false);
                int ceiling = max - 1;
                while (ceiling >= min && chunk.isSectionEmpty((ceiling - min) >> 4)) ceiling -= 16;
                if (ceiling < min) continue;
                for (int z = z0; z < z1; z++) {
                    if (zs[z] < bounds.minZ || zs[z] > bounds.maxZ) continue;
                    for (int x = x0; x < x1; x++) {
                        if (xs[x] < bounds.minX || xs[x] > bounds.maxX) continue;
                        int index = z * SIZE + x;
                        if (z > z0 && zs[z] == zs[z - 1]) pixels[index] = pixels[index - SIZE];
                        else if (x > x0 && xs[x] == xs[x - 1]) pixels[index] = pixels[index - 1];
                        else
                            pixels[index] =
                                    column(
                                            chunk, scratch, xs[x], zs[z], floor, min, ceiling,
                                            empty);
                    }
                }
            }
        }
        return pixels;
    }

    private static boolean air(Material type) {
        return type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR;
    }

    private static boolean mapTransparent(Material type) {
        if (air(type) || type == Material.BARRIER || type == Material.LIGHT) return true;
        String name = type.name();
        return name.endsWith("CHAIN")
                || (name.endsWith("LANTERN")
                        && type != Material.SEA_LANTERN
                        && type != Material.JACK_O_LANTERN);
    }

    private static boolean blocked(ChunkSnapshot chunk, Location scratch, int x, int y, int z) {
        Material type = chunk.getBlockType(x & 15, y, z & 15);
        if (air(type)) return false;
        if (type == Material.BARRIER) return true;
        scratch.setX(x);
        scratch.setY(y);
        scratch.setZ(z);
        return !chunk.getBlockData(x & 15, y, z & 15)
                .getCollisionShape(scratch)
                .getBoundingBoxes()
                .isEmpty();
    }

    private static int column(
            ChunkSnapshot chunk,
            Location scratch,
            int x,
            int z,
            int floor,
            int min,
            int ceiling,
            int empty) {
        int lx = x & 15, lz = z & 15;
        int y = ceiling;
        while (y >= min && mapTransparent(chunk.getBlockType(lx, y, lz))) y--;
        if (y < min) return empty;
        Material surfaceType = chunk.getBlockType(lx, y, lz);
        boolean blocked =
                (y + 1 <= ceiling && blocked(chunk, scratch, x, y + 1, z))
                        || (y + 2 <= ceiling && blocked(chunk, scratch, x, y + 2, z))
                        || (y > floor + 5
                                && surfaceType != Material.SNOW
                                && surfaceType != Material.WATER);
        var color = chunk.getBlockData(lx, y, lz).getMapColor();
        double shade = blocked ? .48 : .68;
        int light = blocked ? 0 : 48;
        int r = Math.min(235, (int) (shade * color.getRed()) + light);
        int g = Math.min(242, (int) (shade * color.getGreen()) + light + (blocked ? 0 : 4));
        int b = Math.min(250, (int) (shade * color.getBlue()) + light + (blocked ? 0 : 10));
        return r << 16 | g << 8 | b;
    }

    public void equipSpectator(Player player) {
        if (item == null) return;
        var tool = item.clone();
        tool.editMeta(
                meta ->
                        meta.displayName(
                                LegacyText.component(
                                        MessageConfig.codeText("spectator.map-conquest"))));
        player.getInventory().setItem(4, tool);
        push(player);
    }

    public void clearSpectator(Player player) {
        forget(player.getUniqueId());
        var current = player.getInventory().getItem(4);
        if (channel != null && VirtualMaps.boundTo(current, channel.mapId()))
            player.getInventory().setItem(4, null);
    }

    public void equip(Player player) {
        if (item == null) return;
        player.getInventory().setItemInOffHand(item.clone());
        push(player);
    }

    public void forget(UUID id) {
        if (channel != null) channel.forget(id);
    }

    public void remove(Player player) {
        forget(player.getUniqueId());
        if (channel != null
                && VirtualMaps.boundTo(player.getInventory().getItemInOffHand(), channel.mapId()))
            player.getInventory().setItemInOffHand(null);
    }

    public void push(Player holder) {
        if (channel == null) return;
        if (!world.equals(holder.getWorld())) {
            forget(holder.getUniqueId());
            return;
        }
        var icons = new ArrayList<>(flags);
        for (var ally : alliesProvider.apply(holder)) {
            var p = ally.player();
            if (!p.isOnline()
                    || !world.equals(p.getWorld())
                    || p.getUniqueId().equals(holder.getUniqueId())) continue;
            var name =
                    ally.frozen()
                            ? frozenCaptions.computeIfAbsent(
                                    p.getName(),
                                    n -> Component.text("❄ " + n, TextColor.color(0x5EE7FF)))
                            : captions.computeIfAbsent(
                                    p.getName(), n -> Component.text(n, TextColor.color(0x31E061)));
            icons.add(pointer(bounds, p, ally.frozen() ? "blue_marker" : "frame", name));
        }
        icons.add(pointer(bounds, holder, "red_marker", null));
        channel.push(holder, icons);
    }

    static DecorationSpec pointer(Bounds bounds, Player p, String type, Component caption) {
        return new DecorationSpec(
                type,
                bounds.cursorCoordinate(p.getX(), bounds.minX, bounds.maxX),
                bounds.cursorCoordinate(p.getZ(), bounds.minZ, bounds.maxZ),
                (byte) Math.floorMod(Math.round(p.getYaw() / 22.5f), 16),
                caption);
    }

    public void dispose() {
        if (channel != null) channel.close();
        channel = null;
        item = null;
        world = null;
        previous = null;
        flags = List.of();
        basePixels = null;
        baseRgb = null;
        captions.clear();
        frozenCaptions.clear();
        alliesProvider = NO_ALLIES;
    }
}
