package ink.ziip.championshipscore.games.frostbiteconquest.mechanics;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reversible objective beacons, bridges and boarding gangways for one match. */
public final class ConquestWorks {
    private final World world;
    private final List<BlockBox> bridges, gangways, landings;
    private final double waterY;

    /** Includes the landings where players may not place spawnfires. */
    public boolean engineeringColumn(int x, int z) {
        for (var span : landings) {
            if (span.containsColumn(x, z)) return true;
        }
        return false;
    }

    public double waterY() {
        return waterY;
    }

    public boolean blocksSpawnfire(Location location) {
        return location.getY() < Math.ceil(waterY)
                || engineeringColumn(location.getBlockX(), location.getBlockZ());
    }

    private final Map<Block, BlockState> bridgeOriginal = new LinkedHashMap<>();
    private final Map<Block, BlockState> gangwayOriginal = new LinkedHashMap<>();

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

    public ConquestWorks(World world, ConquestConfig config) {
        this.world = world;
        bridges = config.getBridges().stream().map(config::resolveRuntimeBox).toList();
        gangways = config.getGangways().stream().map(config::resolveRuntimeBox).toList();
        var margin = new Vector(1, 0, 2);
        landings =
                java.util.stream.Stream.concat(bridges.stream(), gangways.stream())
                        .map(
                                span ->
                                        new BlockBox(
                                                span.min().subtract(margin),
                                                span.max().add(margin)))
                        .toList();
        waterY = config.getWaterY();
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
        syncSpans(bridges, bridgeOriginal, openBridges, playEffects);
        syncSpans(gangways, gangwayOriginal, openGangways, playEffects);
    }

    private void syncSpans(
            List<BlockBox> spans,
            Map<Block, BlockState> snapshot,
            boolean open,
            boolean playEffects) {
        if (open == snapshot.isEmpty()) return;
        if (open) {
            restoreMap(snapshot);
            if (playEffects) playSpanDropEffects(spans);
            return;
        }
        for (var span : spans) {
            var min = span.min();
            var max = span.max();
            int deckY = min.getBlockY();
            for (int x = min.getBlockX(); x <= max.getBlockX(); x++) {
                for (int z = min.getBlockZ(); z <= max.getBlockZ(); z++) {
                    boolean edge = z == min.getBlockZ() || z == max.getBlockZ();
                    for (int y = deckY; y <= deckY + ConquestConfig.GATE_HEIGHT; y++) {
                        Block b = world.getBlockAt(x, y, z);
                        snapshot.computeIfAbsent(b, Block::getState);
                        if (edge) {
                            if (y == deckY) {
                                b.setType(
                                        ((x + z) & 1) == 0
                                                ? Material.YELLOW_CONCRETE
                                                : Material.BLACK_CONCRETE,
                                        false);
                            } else if (y == deckY + 1) {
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

    private void playSpanDropEffects(List<BlockBox> spans) {
        for (var span : spans) {
            Location mid = span.min().add(span.size().multiply(.5)).toLocation(world);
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
    }
}
