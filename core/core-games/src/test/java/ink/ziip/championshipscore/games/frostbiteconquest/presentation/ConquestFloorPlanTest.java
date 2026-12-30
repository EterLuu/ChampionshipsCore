package ink.ziip.championshipscore.games.frostbiteconquest.presentation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.games.frostbiteconquest.presentation.ConquestFloorPlan.SiteOverlay;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.MapColorMatcher;
import ink.ziip.championshipscore.platform.bukkit.map.*;

import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.*;

class ConquestFloorPlanTest {
    @Test
    void samplesEachChunkOnceAndRetainsNonBlockingSurface() {
        World world = mock(World.class);
        Chunk chunk = mock(Chunk.class);
        ChunkSnapshot snapshot = mock(ChunkSnapshot.class);
        BlockData surface = mock(BlockData.class);
        when(world.getMinHeight()).thenReturn(0);
        when(world.getMaxHeight()).thenReturn(80);
        when(world.getChunkAt(anyInt(), anyInt())).thenReturn(chunk);
        when(chunk.getChunkSnapshot(true, false, false)).thenReturn(snapshot);
        when(snapshot.getBlockType(anyInt(), anyInt(), anyInt())).thenReturn(Material.AIR);
        when(snapshot.getBlockType(anyInt(), eq(79), anyInt())).thenReturn(Material.SNOW);
        when(snapshot.getHighestBlockYAt(anyInt(), anyInt())).thenReturn(70);
        when(snapshot.getBlockData(anyInt(), eq(79), anyInt())).thenReturn(surface);
        when(surface.getMapColor()).thenReturn(org.bukkit.Color.WHITE);
        var pixels =
                ConquestFloorPlan.raster(
                        world,
                        new ConquestFloorPlan.Projection(
                                new BlockBox(new Vector(-1, 0, -1), new Vector(1, 0, 1))),
                        63);
        verify(chunk, times(4)).getChunkSnapshot(true, false, false);
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        byte white = MapColorMatcher.matchColor(221, 225, 231);
        for (int rgb : pixels) assertEquals(white, ConquestFloorPlan.palette(rgb));
    }

    @Test
    void skipsBarrierRoofCapsAndKeepsElevatedSpawnTerracesUnblocked() {
        World world = mock(World.class);
        Chunk chunk = mock(Chunk.class);
        ChunkSnapshot snapshot = mock(ChunkSnapshot.class);
        BlockData roofData = mock(BlockData.class);
        BlockData terraceData = mock(BlockData.class);
        when(world.getMinHeight()).thenReturn(0);
        when(world.getMaxHeight()).thenReturn(96);
        when(world.getChunkAt(anyInt(), anyInt())).thenReturn(chunk);
        when(chunk.getChunkSnapshot(true, false, false)).thenReturn(snapshot);
        when(snapshot.getBlockType(anyInt(), anyInt(), anyInt())).thenReturn(Material.AIR);

        // Column (0, 0): copper roof at Y=78 capped by BARRIER at Y=79..80 -> dark-shaded roof
        when(snapshot.getBlockType(eq(0), eq(78), eq(0))).thenReturn(Material.WAXED_CUT_COPPER);
        when(snapshot.getBlockType(eq(0), eq(79), eq(0))).thenReturn(Material.BARRIER);
        when(snapshot.getBlockType(eq(0), eq(80), eq(0))).thenReturn(Material.BARRIER);
        when(snapshot.getBlockData(eq(0), eq(78), eq(0))).thenReturn(roofData);
        when(roofData.getMapColor()).thenReturn(org.bukkit.Color.fromRGB(200, 110, 70));

        // Column (2, 0): walkable spawn terrace at Y=72 (floor=69) with AIR above -> bright terrace
        when(snapshot.getBlockType(eq(2), eq(72), eq(0))).thenReturn(Material.QUARTZ_BRICKS);
        when(snapshot.getBlockData(eq(2), eq(72), eq(0))).thenReturn(terraceData);
        when(terraceData.getMapColor()).thenReturn(org.bukkit.Color.fromRGB(200, 110, 70));

        var pixels =
                ConquestFloorPlan.raster(
                        world,
                        new ConquestFloorPlan.Projection(
                                new BlockBox(new Vector(0, 0, 0), new Vector(2, 0, 2))),
                        69);
        int roofRgb = pixels[0];
        int terraceRgb = pixels[127];
        assertTrue(
                (terraceRgb >> 16 & 255) > (roofRgb >> 16 & 255) + 40,
                "Expected walkable Y=72 terrace to render brighter than BARRIER-capped Y=78 roof");
    }

    private static final ConquestFloorPlan.Projection BOUNDS =
            new ConquestFloorPlan.Projection(
                    new BlockBox(new Vector(0, 0, 0), new Vector(255, 0, 255)));

    private static SiteOverlay site(boolean open, ChampionshipTeam team, boolean contested) {
        return SiteOverlay.project(
                BOUNDS, 12, new Location(null, 128, 60, 128), open, false, team, contested, "+5/s");
    }

    private byte[] paint(SiteOverlay site) {
        int[] base = new int[16384];
        Arrays.fill(base, 0xD8D8D8);
        byte[] pixels = new byte[16384];
        Arrays.fill(pixels, ConquestFloorPlan.palette(base[0]));
        site.paint(base, pixels);
        return pixels;
    }

    @Test
    void residentRosterPrefixesPaintDifferentTerritories() {
        var orange = mock(ChampionshipTeam.class);
        var magenta = mock(ChampionshipTeam.class);
        when(orange.getColorCode()).thenReturn("&6");
        when(magenta.getColorCode()).thenReturn("&d");
        var first = site(true, orange, false);
        var second = site(true, magenta, false);
        assertEquals(0xffaa00, first.teamRgb());
        assertEquals(0xff55ff, second.teamRgb());
        assertFalse(Arrays.equals(paint(first), paint(second)));
    }

    @Test
    void objectivesRestoreTerrainAndDistinguishContestsAndOwnership() {
        var red = mock(ChampionshipTeam.class);
        when(red.getColorName()).thenReturn("RED");
        when(red.getColorCode()).thenReturn("#FF0000");
        when(red.getColoredName()).thenReturn("Red");
        var blue = mock(ChampionshipTeam.class);
        when(blue.getColorName()).thenReturn("BLUE");
        when(blue.getColorCode()).thenReturn("#0000ff");
        var closed = site(false, null, false);
        var vacant = site(true, null, false);
        var tied = site(true, null, true);
        var held = site(true, red, false);
        var flipped = site(true, blue, false);
        assertEquals(64, held.pixelX());
        assertEquals(64, held.pixelZ());
        assertEquals(6, held.pixelRadius());
        int center = 64 * 128 + 64, ring = center + 6;
        assertNull(closed.icon());
        assertNull(vacant.icon());
        assertEquals("target_x", tied.icon().type());
        assertEquals("banner_red", held.icon().type());
        assertEquals("banner_blue", flipped.icon().type());
        assertTrue(
                net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                        .serialize(held.icon().name())
                        .contains("Red +5/s"));
        assertEquals(
                5,
                java.util.stream.Stream.of(closed, vacant, tied, held, flipped)
                        .map(s -> paint(s)[ring])
                        .distinct()
                        .count());
        assertEquals(ConquestFloorPlan.palette(0xD8D8D8), paint(closed)[center]);
        assertEquals(ConquestFloorPlan.palette(0xFFB830), paint(tied)[ring]);
        for (int i : new int[] {center, ring}) {
            var r = MapColorMatcher.color(paint(held)[i]);
            var b = MapColorMatcher.color(paint(flipped)[i]);
            assertTrue(r.getRed() > r.getBlue());
            assertTrue(b.getBlue() > b.getRed());
        }
        assertNotEquals(paint(held)[center], paint(held)[ring]);
        var attacked = paint(site(true, red, true));
        assertEquals(paint(held)[ring], attacked[ring]);
        assertNotEquals(paint(held)[ring - 128], attacked[ring - 128]);
        assertEquals(paint(closed)[ring + 1], attacked[ring + 1]);
    }

    private Player player(World world, String name) {
        var p = mock(Player.class);
        when(p.getWorld()).thenReturn(world);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.getName()).thenReturn(name);
        when(p.isOnline()).thenReturn(true);
        return p;
    }

    @Test
    void sharedTerrainRestoresOnSealAndAlliesStayViewerSpecific() {
        var world = mock(World.class);
        var viewer = player(world, "Viewer");
        var ally = player(world, "Ally");
        var frozen = player(world, "Frozen");
        when(viewer.getX()).thenReturn(128d);
        when(viewer.getZ()).thenReturn(255.5);
        when(viewer.getYaw()).thenReturn(-90f);
        var plan = new ConquestFloorPlan();
        var patches = new ArrayList<PacketMapSender.Patch>();
        var decorations = new ArrayList<List<DecorationSpec>>();
        var base = new int[16384];
        Arrays.fill(base, 0xd8d8d8);
        plan.initialize(
                world,
                BOUNDS,
                base,
                p ->
                        p == viewer
                                ? List.of(
                                        new ConquestFloorPlan.AllyMarker(ally, false),
                                        new ConquestFloorPlan.AllyMarker(frozen, true))
                                : List.of(),
                (p, id, scale, icons, patch) -> {
                    patches.add(patch);
                    decorations.add(icons);
                });
        var red = mock(ChampionshipTeam.class);
        when(red.getColorName()).thenReturn("RED");
        when(red.getColorCode()).thenReturn("");
        when(red.getColoredName()).thenReturn("Red");
        var center = new Location(world, 128, 60, 128);
        plan.setSite(12, center, true, false, red, false, "+5/s");
        plan.update();
        plan.push(viewer);
        plan.update();
        plan.push(viewer);
        assertEquals(1, patches.size());
        assertEquals(
                List.of("banner_red", "frame", "blue_marker", "red_marker"),
                decorations.getFirst().stream().map(DecorationSpec::type).toList());
        var self = decorations.getFirst().getLast();
        assertEquals(0, self.x());
        assertEquals(127, self.z());
        assertEquals(12, self.direction());
        plan.push(ally);
        assertEquals(2, decorations.getLast().size());
        plan.setSite(12, center, false, false, null, false, "");
        plan.update();
        plan.push(viewer);
        var patch = patches.getLast();
        assertEquals(13, patch.columns());
        assertEquals(13, patch.rows());
        for (byte pixel : patch.pixels()) assertEquals(ConquestFloorPlan.palette(base[0]), pixel);
        assertEquals(3, decorations.getLast().size());
        plan.forget(viewer.getUniqueId());
        plan.push(viewer);
        assertEquals(16384, patches.getLast().pixels().length);
        plan.dispose();
        plan.push(viewer);
        assertEquals(4, patches.size());
    }

    @Test
    void boundsCursorCoordinateCentersAndClampsAtMapEdges() {
        var bounds =
                new ConquestFloorPlan.Projection(
                        new BlockBox(new Vector(-100, 0, -100), new Vector(100, 0, 100)));
        var player = mock(Player.class);
        when(player.getX()).thenReturn(0.5, 100.5, -99.5, 500.0, -500.0);
        for (int x : new int[] {0, 127, -127, 127, -128})
            assertEquals(x, ConquestFloorPlan.pointer(bounds, player, "frame", null).x());
    }

    @Test
    void singleColumnMapCentersItsPointer() {
        var point = new Vector(10, 0, 20);
        var bounds = new ConquestFloorPlan.Projection(new BlockBox(point, point));
        var pointer = ConquestFloorPlan.pointer(bounds, mock(Player.class), "frame", null);
        assertEquals(0, pointer.x());
        assertEquals(0, pointer.z());
    }
}
