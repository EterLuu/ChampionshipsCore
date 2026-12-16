package ink.ziip.championshipscore.games.skyisland.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.games.skyisland.mechanics.SkyIslandHappyGhastSpeed;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

final class SkyBlockleMounts {
    private final Map<ChampionshipTeam, HappyGhast> teamHappyGhasts = new HashMap<>();

    /** Short-lived kill attribution for players thrown off a happy ghast. */
    private final Map<UUID, HappyGhastKillCredit> happyGhastKillCredits = new ConcurrentHashMap<>();

    private final SkyIslandSession area;

    SkyBlockleMounts(SkyIslandSession area) {
        this.area = area;
    }

    boolean spawn(ChampionshipTeam team, Location baseLocation, Material harnessMaterial) {
        World world = baseLocation.getWorld();
        Location spawnLocation = baseLocation.clone().add(0, 2, 0);
        HappyGhast happyGhast =
                (HappyGhast) world.spawnEntity(spawnLocation, EntityType.HAPPY_GHAST);
        if (happyGhast == null || !happyGhast.isValid()) return false;
        happyGhast.setAI(true);
        // Keep team mounts until the game's end/reset/dispose cleanup removes them.
        happyGhast.setPersistent(true);
        happyGhast.setRemoveWhenFarAway(false);
        happyGhast.setAdult();
        happyGhast.setGravity(true);
        SkyIslandHappyGhastSpeed.update(happyGhast);
        EntityEquipment equipment = happyGhast.getEquipment();
        if (equipment == null) {
            happyGhast.remove();
            return false;
        }
        equipment.setItem(EquipmentSlot.BODY, new ItemStack(harnessMaterial));

        // 50 HP: raise max health first so setHealth(50) is not capped.
        AttributeInstance maxHealth = happyGhast.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.setBaseValue(50.0);
            happyGhast.setHealth(50.0);
        }

        HappyGhast previousHappyGhast = teamHappyGhasts.put(team, happyGhast);
        if (previousHappyGhast != null && !previousHappyGhast.isDead()) {
            previousHappyGhast.remove();
        }

        return true;
    }

    boolean belongsTo(ChampionshipTeam team, HappyGhast mount) {
        return mount.equals(teamHappyGhasts.get(team));
    }

    void tick() {
        for (var ghast : teamHappyGhasts.values())
            if (ghast.isValid() && !ghast.isDead()) SkyIslandHappyGhastSpeed.update(ghast);
    }

    boolean eliminate(ChampionshipTeam team) {
        var ghast = teamHappyGhasts.remove(team);
        if (ghast == null || ghast.isDead()) return false;
        ghast.setHealth(0);
        return true;
    }

    boolean isTeamHappyGhast(HappyGhast happyGhast) {
        return teamHappyGhasts.containsValue(happyGhast);
    }

    /**
     * Records players carried by or standing on a team happy ghast when it is killed. A player
     * standing on its collision box is not a Bukkit passenger, but will fall for exactly the same
     * reason once the ghast dies.
     */
    void recordHappyGhastKill(@NotNull HappyGhast happyGhast, @NotNull UUID killerUuid) {
        long expiresAt = ServerTickClock.currentTick() + 200L;
        for (Entity passenger : happyGhast.getPassengers()) {
            if (passenger instanceof Player player) {
                recordHappyGhastKillCredit(player, killerUuid, expiresAt);
            }
        }
        BoundingBox happyGhastBounds = happyGhast.getBoundingBox();
        for (UUID playerUuid : area.participants()) {
            Player player = Bukkit.getPlayer(playerUuid);
            if (player != null && isStandingOnHappyGhast(player, happyGhastBounds)) {
                recordHappyGhastKillCredit(player, killerUuid, expiresAt);
            }
        }
    }

    private void recordHappyGhastKillCredit(
            @NotNull Player player, @NotNull UUID killerUuid, long expiresAt) {
        UUID playerUuid = player.getUniqueId();
        if (area.isGameplayParticipant(player) && !area.eliminated(playerUuid)) {
            happyGhastKillCredits.put(playerUuid, new HappyGhastKillCredit(killerUuid, expiresAt));
        }
    }

    private boolean isStandingOnHappyGhast(
            @NotNull Player player, @NotNull BoundingBox happyGhastBounds) {
        BoundingBox playerBounds = player.getBoundingBox();
        boolean horizontalOverlap =
                playerBounds.getMaxX() > happyGhastBounds.getMinX()
                        && playerBounds.getMinX() < happyGhastBounds.getMaxX()
                        && playerBounds.getMaxZ() > happyGhastBounds.getMinZ()
                        && playerBounds.getMinZ() < happyGhastBounds.getMaxZ();
        double feetY = playerBounds.getMinY();
        return horizontalOverlap
                && feetY >= happyGhastBounds.getMaxY() - 0.25
                && feetY <= happyGhastBounds.getMaxY() + 1.5;
    }

    /** Consumes a pending happy-ghast kill credit, if the fall happened soon enough. */
    UUID consumeHappyGhastKiller(@NotNull Player player) {
        HappyGhastKillCredit credit = happyGhastKillCredits.remove(player.getUniqueId());
        if (credit == null || ServerTickClock.currentTick() > credit.expiresAt()) {
            return null;
        }
        return credit.killerUuid();
    }

    private record HappyGhastKillCredit(UUID killerUuid, long expiresAt) {}

    /** Shared cleanup for match end, map reset and instance disposal. */
    void clear() {
        for (HappyGhast happyGhast : teamHappyGhasts.values()) {
            if (happyGhast != null && !happyGhast.isDead()) {
                happyGhast.remove();
            }
        }
        teamHappyGhasts.clear();
        happyGhastKillCredits.clear();
    }
}
