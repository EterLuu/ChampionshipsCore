package ink.ziip.championshipscore.games.buildmart.runtime;

import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.buildmart.mechanics.BuildMartJumpPads;
import ink.ziip.championshipscore.games.buildmart.mechanics.BuildMartMaterialRefillScheduler;
import ink.ziip.championshipscore.games.buildmart.model.BuildMartMaterialZone;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

final class BuildMartResources {
    private final World world;
    private final List<BuildMartMaterialZone> zones;
    private final BuildMartMaterialRefillScheduler refills;
    private final BuildMartJumpPads pads;

    BuildMartResources(
            MovementAuthority movement,
            World world,
            BuildMartConfig config,
            java.util.function.Consumer<BuildMartMaterialZone> refill) {
        this.world = world;
        zones = List.copyOf(config.getMaterialZones());
        refills = new BuildMartMaterialRefillScheduler(refill);
        for (var zone : zones) refills.restore(zone, Bukkit.getCurrentTick());
        var layout = config.getJumpPads();
        pads =
                layout.isEmpty()
                        ? null
                        : new BuildMartJumpPads(
                                movement, world, layout, config.getJumpPadTargetY());
    }

    void harvest(org.bukkit.block.Block block) {
        if (!world.equals(block.getWorld())) return;
        for (var zone : zones)
            if (contains(zone, block)) refills.onHarvest(zone, Bukkit.getCurrentTick());
    }

    void tick(java.util.Collection<UUID> players, java.util.function.Predicate<Player> spectator) {
        refills.tick(Bukkit.getCurrentTick());
        if (pads == null) return;
        for (UUID id : players) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || spectator.test(player)) pads.forget(id);
            else if (pads.sample(player))
                player.playSound(
                        player.getLocation(),
                        org.bukkit.Sound.ENTITY_FIREWORK_ROCKET_LAUNCH,
                        .8F,
                        1.35F);
        }
    }

    static boolean contains(BuildMartMaterialZone zone, org.bukkit.block.Block block) {
        return block.getX() >= zone.minX()
                && block.getX() <= zone.maxX()
                && block.getY() >= zone.minY()
                && block.getY() <= zone.maxY()
                && block.getZ() >= zone.minZ()
                && block.getZ() <= zone.maxZ();
    }
}
