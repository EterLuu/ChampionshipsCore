package ink.ziip.championshipscore.games.frostbiteconquest.mechanics;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.games.frostbiteconquest.geometry.HarborLayout;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Manages reversible planar harbor engineering works for one live match: flush floor-embedded
 * Hardpoint beacons, E-W canal drawbridges (opened at Phase 2), and Icebreaker boarding gangways
 * (opened at Phase 3).
 */
public final class ConquestWorks {
    public record PlanarSpan(int minX, int maxX, int minZ, int maxZ, int deckY, boolean alongZ) {}

    /** Drawbridges span the whole canal, so each unsigned plan rectangle is mirrored in X only. */
    public static final List<PlanarSpan> HARBOR_CANAL_BRIDGES = canalBridges();

    /** Boarding gangways exist on both flanks of both ships. */
    public static final List<PlanarSpan> HARBOR_DECK_GANGWAYS = deckGangways();

    private static List<PlanarSpan> canalBridges() {
        List<PlanarSpan> out = new ArrayList<>();
        for (int sign = -1; sign <= 1; sign += 2) {
            for (HarborLayout.Rect r : HarborLayout.BRIDGES)
                out.add(span(sign, r, -r.maxB(), r.maxB()));
        }
        return List.copyOf(out);
    }

    private static List<PlanarSpan> deckGangways() {
        List<PlanarSpan> out = new ArrayList<>();
        for (int sign = -1; sign <= 1; sign += 2) {
            for (HarborLayout.Rect r : HarborLayout.GANGWAYS) {
                out.add(span(sign, r, -r.maxB(), -r.minB()));
                out.add(span(sign, r, r.minB(), r.maxB()));
            }
        }
        return List.copyOf(out);
    }

    private static PlanarSpan span(int sign, HarborLayout.Rect r, int minZ, int maxZ) {
        return new PlanarSpan(
                sign < 0 ? -r.maxA() : r.minA(),
                sign < 0 ? -r.minA() : r.maxA(),
                minZ,
                maxZ,
                HarborLayout.STREET_Y,
                true);
    }

    /** Whether a column belongs to a movable span or its landing, where nothing may be placed. */
    public static boolean isEngineeringColumn(int x, int z) {
        for (List<PlanarSpan> spans : List.of(HARBOR_CANAL_BRIDGES, HARBOR_DECK_GANGWAYS)) {
            for (PlanarSpan s : spans) {
                if (x >= s.minX() - 1
                        && x <= s.maxX() + 1
                        && z >= s.minZ() - 2
                        && z <= s.maxZ() + 2) return true;
            }
        }
        return false;
    }

    private final World world;
    private final int dx, dz;
    private final List<PlanarSpan> bridges, gangways;

    public boolean engineeringColumn(int x, int z) {
        return dualHarbor && isEngineeringColumn(x - dx, z - dz);
    }

    public boolean sameHalf(double a, double b) {
        return (a < dx) == (b < dx);
    }

    List<PlanarSpan> translated(List<PlanarSpan> spans) {
        return spans.stream()
                .map(
                        s ->
                                new PlanarSpan(
                                        s.minX + dx,
                                        s.maxX + dx,
                                        s.minZ + dz,
                                        s.maxZ + dz,
                                        s.deckY,
                                        s.alongZ))
                .toList();
    }

    private final boolean dualHarbor;

    private final Map<Block, BlockState> bridgeOriginal = new LinkedHashMap<>();
    private final Map<Block, BlockState> gangwayOriginal = new LinkedHashMap<>();
    private boolean bridgesClosed;
    private boolean gangwaysClosed;

    private record SiteBeacon(Block filter, List<BlockState> original) {
        private void place(Block block, Material material) {
            original.add(block.getState());
            block.setType(material, false);
        }

        private void restore() {
            original.reversed().forEach(state -> state.update(true, false));
        }
    }

    private final Map<Integer, SiteBeacon> beacons = new HashMap<>();

    public ConquestWorks(Location reference, boolean dualHarbor) {
        this(reference, dualHarbor, new org.bukkit.util.Vector());
    }

    public ConquestWorks(Location reference, boolean dualHarbor, org.bukkit.util.Vector offset) {
        this.world = reference.getWorld();
        dx = offset.getBlockX();
        dz = offset.getBlockZ();
        bridges = translated(HARBOR_CANAL_BRIDGES);
        gangways = translated(HARBOR_DECK_GANGWAYS);
        this.dualHarbor = dualHarbor;
    }

    public void showBeacon(int site, Location objective, ChampionshipTeam owner) {
        SiteBeacon beacon = beacons.get(site);
        if (beacon == null) {
            int floorY = objective.getBlockY() - 1;
            Block filter = world.getBlockAt(objective.getBlockX(), floorY, objective.getBlockZ());
            beacon = new SiteBeacon(filter, new ArrayList<>());
            beacons.put(site, beacon);
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    beacon.place(filter.getRelative(x, -2, z), Material.IRON_BLOCK);
                }
            }
            beacon.place(filter.getRelative(0, -1, 0), Material.BEACON);
            beacon.place(filter, Material.WHITE_STAINED_GLASS);
        }
        Material color = teamGlassMaterial(owner);
        if (beacon.filter().getType() != color) {
            beacon.filter().setType(color, false);
        }
    }

    private static Material teamGlassMaterial(ChampionshipTeam owner) {
        if (owner == null || owner.getColorName() == null) return Material.WHITE_STAINED_GLASS;
        String normalized = owner.getColorName().trim().toUpperCase(Locale.ROOT);
        if (normalized.equals("AQUA")) normalized = "LIGHT_BLUE";
        if (normalized.equals("DARK_AQUA")) normalized = "CYAN";
        Material resolved = Material.getMaterial(normalized + "_STAINED_GLASS");
        return resolved == null ? Material.WHITE_STAINED_GLASS : resolved;
    }

    public void emitPreviewPulse(Location objective) {
        var particles = new NearbyParticles(objective);
        particles.emit(
                Particle.DUST,
                0.8,
                14,
                1.4,
                1.8,
                1.4,
                0,
                new Particle.DustOptions(Color.fromRGB(0x5E, 0xE7, 0xFF), 1.35f));
        particles.emit(Particle.END_ROD, 1.6, 5, 0.4, 1.6, 0.4, 0.02);
    }

    public void closeBeacon(int site) {
        var beacon = beacons.remove(site);
        if (beacon != null) beacon.restore();
    }

    public void syncHarborGates(boolean openBridges, boolean openGangways, boolean playEffects) {
        if (!dualHarbor) return;
        if (!openBridges && !bridgesClosed) {
            closeSpans(bridges, bridgeOriginal);
            bridgesClosed = true;
        } else if (openBridges && bridgesClosed) {
            restoreMap(bridgeOriginal);
            bridgesClosed = false;
            if (playEffects) {
                playSpanDropEffects(bridges);
            }
        }

        if (!openGangways && !gangwaysClosed) {
            closeSpans(gangways, gangwayOriginal);
            gangwaysClosed = true;
        } else if (openGangways && gangwaysClosed) {
            restoreMap(gangwayOriginal);
            gangwaysClosed = false;
            if (playEffects) {
                playSpanDropEffects(gangways);
            }
        }
    }

    private void closeSpans(List<PlanarSpan> spans, Map<Block, BlockState> snapshot) {
        for (PlanarSpan span : spans) {
            for (int x = span.minX(); x <= span.maxX(); x++) {
                for (int z = span.minZ(); z <= span.maxZ(); z++) {
                    boolean edge = z == span.minZ() || z == span.maxZ();
                    for (int y = span.deckY(); y <= span.deckY() + 3; y++) {
                        Block b = world.getBlockAt(x, y, z);
                        snapshot.computeIfAbsent(b, Block::getState);
                        if (edge) {
                            if (y == span.deckY()) {
                                b.setType(
                                        ((x + z) & 1) == 0
                                                ? Material.YELLOW_CONCRETE
                                                : Material.BLACK_CONCRETE,
                                        false);
                            } else if (y == span.deckY() + 1) {
                                b.setType(Material.IRON_BARS, false);
                            } else {
                                b.setType(Material.BARRIER, false);
                            }
                        } else {
                            b.setType(Material.AIR, false);
                        }
                    }
                }
            }
        }
    }

    private void playSpanDropEffects(List<PlanarSpan> spans) {
        for (PlanarSpan span : spans) {
            Location mid =
                    new Location(
                            world,
                            (span.minX() + span.maxX()) * 0.5 + 0.5,
                            span.deckY() + 0.5,
                            (span.minZ() + span.maxZ()) * 0.5 + 0.5);
            world.playSound(mid, Sound.BLOCK_IRON_TRAPDOOR_OPEN, 1.6f, 0.75f);
            world.playSound(mid, Sound.BLOCK_ANVIL_PLACE, 0.7f, 0.85f);
            new NearbyParticles(mid).emit(Particle.CLOUD, 0.5, 22, 2.6, 0.35, 2.2, 0.03);
        }
    }

    private static void restoreMap(Map<Block, BlockState> map) {
        var states = new ArrayList<>(map.values());
        states.reversed().forEach(state -> state.update(true, false));
        map.clear();
    }

    public void restore() {
        beacons.values().forEach(SiteBeacon::restore);
        beacons.clear();
        restoreMap(bridgeOriginal);
        restoreMap(gangwayOriginal);
        bridgesClosed = false;
        gangwaysClosed = false;
    }
}
