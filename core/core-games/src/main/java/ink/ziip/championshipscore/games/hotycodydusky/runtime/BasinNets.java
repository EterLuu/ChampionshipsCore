package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/** Temporary fishing nets that snag chasers and dissolve in the sea breeze after seven seconds. */
final class BasinNets {
    static final int DURATION_TICKS = 140;
    static final int MAX_CHARGES = 2;

    private record NetCell(BlockData original, int expires) {}

    private final Map<Block, NetCell> nets = new HashMap<>();
    private final BiConsumer<Location, Boolean> effects;

    BasinNets() {
        this(BasinNets::playDefaultEffects);
    }

    BasinNets(BiConsumer<Location, Boolean> effects) {
        this.effects = effects;
    }

    private static boolean isAirBlock(Material type) {
        return type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR;
    }

    private static void playDefaultEffects(Location center, boolean placed) {
        var world = center.getWorld();
        if (world == null) return;
        if (placed) {
            world.playSound(center, Sound.ENTITY_FISHING_BOBBER_THROW, 0.9f, 1.15f);
            world.playSound(center, Sound.BLOCK_COBWEB_PLACE, 0.95f, 1.05f);
            world.spawnParticle(Particle.SPLASH, center, 10, 0.35, 0.25, 0.35);
        } else {
            world.playSound(center, Sound.BLOCK_COBWEB_BREAK, 0.75f, 1.2f);
        }
        world.spawnParticle(
                Particle.DUST_COLOR_TRANSITION,
                center,
                8,
                0.3,
                0.25,
                0.3,
                0,
                BasinParticles.SEA_FOAM);
    }

    boolean cast(
            Player caster,
            Block clickedBlock,
            BlockFace clickedFace,
            int now,
            Location arenaSpawn,
            Predicate<Location> insideArena) {
        Block target = resolveTarget(caster, clickedBlock, clickedFace);
        if (target == null) return false;
        Location center = target.getLocation().add(0.5, 0.5, 0.5);
        if (!insideArena.test(center)) return false;
        if (arenaSpawn != null
                && arenaSpawn.getWorld() == center.getWorld()
                && arenaSpawn.distanceSquared(center) <= 6.25) {
            return false;
        }
        NetCell existing = nets.get(target);
        if (existing != null) {
            nets.put(target, new NetCell(existing.original(), now + DURATION_TICKS));
        } else {
            if (!isAirBlock(target.getType())) return false;
            BlockData original = target.getBlockData();
            target.setType(Material.COBWEB, false);
            nets.put(target, new NetCell(original, now + DURATION_TICKS));
        }
        effects.accept(center, true);
        return true;
    }

    private Block resolveTarget(Player caster, Block clickedBlock, BlockFace clickedFace) {
        if (clickedBlock != null && clickedFace != null) {
            Block candidate =
                    isAirBlock(clickedBlock.getType())
                            ? clickedBlock
                            : clickedBlock.getRelative(clickedFace);
            if (isAirBlock(candidate.getType()) || nets.containsKey(candidate)) return candidate;
        }
        RayTraceResult hit = caster.rayTraceBlocks(4.0, FluidCollisionMode.NEVER);
        if (hit != null && hit.getHitBlock() != null && hit.getHitBlockFace() != null) {
            Block candidate = hit.getHitBlock().getRelative(hit.getHitBlockFace());
            if (isAirBlock(candidate.getType()) || nets.containsKey(candidate)) return candidate;
        }
        Location loc = caster.getLocation();
        if (loc == null) return null;
        Block feet = loc.getBlock();
        if (isAirBlock(feet.getType()) || nets.containsKey(feet)) return feet;
        Block head = feet.getRelative(BlockFace.UP);
        if (isAirBlock(head.getType()) || nets.containsKey(head)) return head;
        return null;
    }

    void tick(int now) {
        if (nets.isEmpty()) return;
        for (Block block : List.copyOf(nets.keySet())) {
            NetCell cell = nets.get(block);
            if (cell != null && now >= cell.expires()) {
                release(block, true);
            }
        }
    }

    private void release(Block block, boolean playEffects) {
        NetCell cell = nets.remove(block);
        if (cell == null) return;
        if (block.getType() == Material.COBWEB) {
            block.setBlockData(cell.original(), false);
            if (playEffects) {
                effects.accept(block.getLocation().add(0.5, 0.5, 0.5), false);
            }
        }
    }

    int activeCount() {
        return nets.size();
    }

    void close() {
        for (Block block : List.copyOf(nets.keySet())) {
            release(block, false);
        }
    }
}
