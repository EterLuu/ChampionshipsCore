package ink.ziip.championshipscore.api.game.frostbiteconquest.mechanics;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The pit, temporary safety cordon and lifting tower belong to one live arena. */
public final class ConquestWorks {
    private final Location center;
    private final Map<Block, BlockState> original = new LinkedHashMap<>();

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

    public void showBeacon(int site, Location objective, ChampionshipTeam owner) {
        SiteBeacon beacon = beacons.get(site);
        if (beacon == null) {
            var world = objective.getWorld();
            int y = objective.getBlockY();
            int surface = world.getHighestBlockYAt(objective, HeightMap.WORLD_SURFACE);
            // The central tower rises around a transparent shaft above the pit floor.
            int filterY = site == 12 && surface <= y + 15 ? y - 3 : Math.max(y - 1, surface);
            Block filter = world.getBlockAt(objective.getBlockX(), filterY, objective.getBlockZ());
            beacon = new SiteBeacon(filter, new ArrayList<>());
            beacons.put(site, beacon);
            for (int x = -1; x <= 1; x++)
                for (int z = -1; z <= 1; z++)
                    beacon.place(filter.getRelative(x, -2, z), Material.IRON_BLOCK);
            beacon.place(filter.getRelative(0, -1, 0), Material.BEACON);
            beacon.place(filter, Material.GLASS);
        }
        Material color =
                owner == null
                        ? Material.GLASS
                        : Material.getMaterial(
                                owner.getColorName().toUpperCase(Locale.ROOT) + "_STAINED_GLASS");
        if (color == null) color = Material.GLASS;
        if (beacon.filter().getType() != color) beacon.filter().setType(color, false);
    }

    public void closeBeacon(int site) {
        var beacon = beacons.remove(site);
        if (beacon != null) beacon.restore();
    }

    public ConquestWorks(Location center) {
        this.center = center.clone();
    }

    private void put(int x, int y, int z, Material material) {
        Block b = center.getBlock().getRelative(x, y, z);
        if (b.getType() == material) return;
        original.computeIfAbsent(b, Block::getState);
        b.setType(material, false);
    }

    public void closePit() {
        for (int x = -9; x <= 9; x++)
            for (int z = -9; z <= 9; z++) {
                int distance = x * x + z * z;
                if (distance > 92) continue;
                int axis = Math.min(Math.abs(x), Math.abs(z));
                for (int y = 0; y <= 15; y++) put(x, y, z, Material.AIR);
                if (distance < 64) {
                    put(x, -1, z, Material.AIR);
                    put(x, -2, z, Material.AIR);
                    Material floor =
                            axis == 0
                                    ? Material.SEA_LANTERN
                                    : (x + z) % 2 == 0
                                            ? Material.POLISHED_DEEPSLATE
                                            : Material.ANDESITE;
                    if (Math.abs(x) <= 2 && Math.abs(z) <= 2)
                        floor = Material.WAXED_WEATHERED_COPPER_GRATE;
                    put(x, -3, z, floor);
                    if (distance >= 46 && axis <= 2) put(x, -2, z, Material.POLISHED_ANDESITE);
                }
                if (distance >= 64 && distance < 85) {
                    put(x, -1, z, Material.POLISHED_DEEPSLATE);
                    for (int y = 0; y <= 4; y++)
                        put(
                                x,
                                y,
                                z,
                                y == 1
                                        ? ((x + z) % 2 == 0
                                                ? Material.YELLOW_CONCRETE
                                                : Material.BLACK_CONCRETE)
                                        : Material.BARRIER);
                }
                if (Math.abs(x) == 5 && Math.abs(z) == 4) {
                    put(x, -2, z, Material.POLISHED_BASALT);
                    put(x, -1, z, Material.ANVIL);
                    put(x, 0, z, Material.LIGHTNING_ROD);
                }
                if (Math.abs(x) <= 2 && Math.abs(z) <= 2)
                    for (int y = -2; y <= 13; y++) put(x, y, z, Material.BARRIER);
            }
    }

    public void advance(int elapsed) {
        if (elapsed < 0 || elapsed > 60 || elapsed % 4 != 0) return;
        int y = elapsed / 4 - 2;
        if (elapsed == 0) {
            for (int x = -9; x <= 9; x++)
                for (int z = -9; z <= 9; z++) {
                    int d = x * x + z * z;
                    if (d < 64 || d >= 85) continue;
                    for (int h = 0; h <= 4; h++) put(x, h, z, Material.AIR);
                    put(
                            x,
                            -1,
                            z,
                            Math.min(Math.abs(x), Math.abs(z)) <= 2
                                    ? Material.POLISHED_ANDESITE
                                    : Material.WAXED_CUT_COPPER);
                }
            center.getWorld().playSound(center, Sound.BLOCK_BEACON_ACTIVATE, 2, .8f);
        }
        for (int x = -2; x <= 2; x++)
            for (int z = -2; z <= 2; z++) {
                int ax = Math.abs(x), az = Math.abs(z);
                Material m = Material.AIR;
                if (y <= 1 && ax + az <= 3)
                    m = (ax == 2 || az == 2) ? Material.POLISHED_BASALT : Material.DEEPSLATE_BRICKS;
                else if (y >= 2 && y <= 5 && ax + az <= 2)
                    m =
                            ax + az == 0
                                    ? Material.BLUE_ICE
                                    : ax == az
                                            ? Material.WAXED_OXIDIZED_COPPER_GRATE
                                            : Material.LIGHT_BLUE_STAINED_GLASS;
                else if (y >= 6 && y <= 9 && ax <= 1 && az <= 1 && ax == az)
                    m = ax == 0 ? Material.POLISHED_BASALT : Material.IRON_BARS;
                else if (y >= 10 && y <= 11 && ax + az <= 1)
                    m = ax + az == 0 ? Material.SEA_LANTERN : Material.WAXED_CUT_COPPER;
                else if (y >= 12 && ax + az == 0) m = Material.END_ROD;
                if (ax + az == 0 && y <= 11) m = Material.GLASS;
                put(x, y, z, m);
            }
        center.getWorld()
                .spawnParticle(
                        Particle.CLOUD, center.clone().add(0, y + .5, 0), 12, 1.4, .2, 1.4, .02);
    }

    public void restore() {
        beacons.values().forEach(SiteBeacon::restore);
        beacons.clear();
        original.values().forEach(state -> state.update(true, false));
        original.clear();
    }
}
