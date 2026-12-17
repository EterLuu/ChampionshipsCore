package ink.ziip.championshipscore.games.frostbiteconquest.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.PlayerDecoy;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound.State;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestSupply;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.NearbyParticles;

import org.bukkit.*;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.*;

final class ConquestPowerUps {
    private final ConquestSession area;
    private final RuntimePlugin plugin;

    ConquestPowerUps(ConquestSession area, RuntimePlugin plugin) {
        this.area = area;
        this.plugin = plugin;
    }

    void use(Player p) {
        if (!area.acting(p)) return;
        var supply = area.supplies.held(p);
        if (supply == ConquestSupply.EMBER) {
            p.sendActionBar(
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.passive-item")));
            return;
        }
        if (supply == null || supply == ConquestSupply.ICE_BOW || supply == ConquestSupply.HOT_SHOT)
            return;
        if (p.hasCooldown(supply.material)) return;
        boolean used =
                switch (supply) {
                    case ICE_BOW, HOT_SHOT, EMBER -> false;
                    case SPEED -> {
                        p.addPotionEffect(
                                new PotionEffect(PotionEffectType.SPEED, 240, 2, true, false));
                        p.playSound(p.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 0.8f, 1.4f);
                        yield true;
                    }
                    case WHOABALL -> {
                        var ball =
                                p.launchProjectile(
                                        org.bukkit.entity.Snowball.class,
                                        p.getEyeLocation().getDirection().multiply(1.4));
                        area.shots.put(ball.getUniqueId(), p.getUniqueId());
                        p.getWorld()
                                .playSound(
                                        p.getLocation(), Sound.ENTITY_SNOWBALL_THROW, 0.8f, 1.1f);
                        yield true;
                    }
                    case MYSTERY -> {
                        area.supplies.giveRandom(p, ConquestSupply.MYSTERY);
                        yield true;
                    }
                    case HOT_ROD -> {
                        area.round.warm(p.getUniqueId(), area.tick + 70);
                        p.setFreezeTicks(0);
                        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1, .75f);
                        yield true;
                    }
                    case SCOUT -> {
                        boolean ok = scout(p);
                        if (ok)
                            p.playSound(
                                    p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.9f, 1.25f);
                        yield ok;
                    }
                    case PHOENIX -> phoenix(p);
                    case DECOY -> {
                        boolean ok = deployDecoy(p);
                        if (ok)
                            p.getWorld()
                                    .playSound(
                                            p.getLocation(),
                                            Sound.ENTITY_ILLUSIONER_MIRROR_MOVE,
                                            0.8f,
                                            1.1f);
                        yield ok;
                    }
                };
        if (used && (supply == ConquestSupply.PHOENIX || supply == ConquestSupply.MYSTERY)) return;
        if (used) area.supplies.consume(p);
        else
            p.sendActionBar(
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.no-target")));
        p.setCooldown(supply.material, used ? 12 : 6);
    }

    boolean useRangedSupply(Player p) {
        if (!area.acting(p)) return false;
        var supply = area.supplies.held(p);
        if (supply == ConquestSupply.HOT_SHOT)
            area.supplies.prepareHotShot(p.getInventory().getItemInMainHand());
        return supply == ConquestSupply.ICE_BOW || supply == ConquestSupply.HOT_SHOT;
    }

    void bowShot(EntityShootBowEvent event, Player p) {
        if (!area.acting(p)
                || event.getHand() != EquipmentSlot.HAND
                || p.getInventory().getHeldItemSlot() != 0) {
            event.setCancelled(true);
            return;
        }
        var supply = area.supplies.kind(event.getBow());
        var projectile = event.getProjectile();
        if (supply == ConquestSupply.ICE_BOW && projectile instanceof AbstractArrow arrow) {
            arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        } else if (supply != ConquestSupply.HOT_SHOT || !(projectile instanceof Firework)) {
            event.setCancelled(true);
            return;
        }
        area.shots.put(projectile.getUniqueId(), p.getUniqueId());
    }

    boolean ownsShot(Entity projectile) {
        return area.shots.containsKey(projectile.getUniqueId());
    }

    void impact(Entity projectile, Entity target) {
        UUID owner = area.shots.remove(projectile.getUniqueId());
        if (owner == null) return;
        Player p = Bukkit.getPlayer(owner);
        if (p != null && area.acting(p)) {
            if (projectile instanceof org.bukkit.entity.Firework) {
                Location end = projectile.getLocation();
                for (Player other : area.onlineParticipants())
                    if (area.team(other) == area.team(p)
                            && other.getLocation().distanceSquared(end) <= 25) area.thaw(other);
                new NearbyParticles(end).emit(Particle.FIREWORK, 0, 55, .7, .6, .7, .1);
            } else if (projectile instanceof org.bukkit.entity.Snowball) {
                var end = projectile.getLocation();
                new NearbyParticles(end).emit(Particle.SNOWFLAKE, 0, 100, 2.5, .5, 2.5, .05);
                for (var other : area.onlineParticipants())
                    if (area.team(other) != area.team(p)
                            && other.getLocation().distanceSquared(end) <= 25) area.hit(p, other);
            } else if (target instanceof Player other && area.eligible(other)) {
                if (area.team(other) == area.team(p)) area.thaw(other);
                else area.hit(p, other);
            }
        }
        projectile.remove();
    }

    private boolean phoenix(Player p) {
        int thawed = 0;
        for (var other : area.onlineParticipants()) {
            if (other != p
                    && area.team(p) == area.team(other)
                    && area.round.seat(other.getUniqueId()).state() == State.FROZEN
                    && p.getLocation().distanceSquared(other.getLocation()) <= 256) {
                area.thaw(other);
                thawed++;
            }
        }
        if (thawed == 0) return false;
        Location loc = p.getLocation();
        World world = loc.getWorld();
        p.playHurtAnimation(0F);
        var particles = new NearbyParticles(loc);
        particles.emit(Particle.FLAME, 1, 24, 0.8, 0.6, 0.8, 0.05);
        particles.emit(Particle.SMOKE, 1, 10, 0.4, 0.5, 0.4, 0.02);
        world.playSound(loc, Sound.ENTITY_BLAZE_DEATH, 0.7f, 1.0f);
        area.supplies.consume(p);
        area.round.lose(p.getUniqueId(), area.tick);
        boolean returning = area.round.seat(p.getUniqueId()).state() == State.ACTIVE;
        area.slot()
                .audience()
                .message(
                        MessageConfig.codeText(
                                "games.FrostbiteConquest.phoenix-sacrifice",
                                CoreMessages.formatPlayerName(plugin, p),
                                thawed));
        p.sendTitle(
                LegacyText.translateColorCodes(
                        MessageConfig.codeText(
                                returning
                                        ? "games.FrostbiteConquest.phoenix-title"
                                        : "games.FrostbiteConquest.phoenix-out-title")),
                LegacyText.translateColorCodes(
                        MessageConfig.codeText(
                                returning
                                        ? "games.FrostbiteConquest.phoenix-respawn-sub"
                                        : "games.FrostbiteConquest.phoenix-out-sub",
                                thawed)),
                0,
                35,
                10);
        area.enterDeathBeatOrSpectate(p, loc);
        return true;
    }

    private boolean scout(Player p) {
        int nearest = -1;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < area.objectives.size(); i++)
            if (area.round.open(i, area.tick)) {
                double d = p.getLocation().distanceSquared(area.objectives.get(i));
                if (d < best) {
                    nearest = i;
                    best = d;
                }
            }
        if (nearest < 0) return false;
        int found = 0;
        for (var other : area.onlineParticipants())
            if (area.team(other) != area.team(p)
                    && area.objectivesFlow.onSite(other.getLocation(), nearest)) {
                found++;
                other.addPotionEffect(
                        new PotionEffect(PotionEffectType.GLOWING, 200, 0, false, false));
                area.scoutUntil.put(other.getUniqueId(), area.tick + 200);
            }
        String label = area.objectivesFlow.siteName(nearest);
        String report =
                MessageConfig.codeText("games.FrostbiteConquest.scout-report", label, found);
        for (var other : area.onlineParticipants())
            if (area.team(other) == area.team(p)) other.sendMessage(report);
        // An empty scan is still information.
        return true;
    }

    private boolean deployDecoy(Player p) {
        var name = LegacyText.component(area.teams.get(area.team(p)).getColorCode() + p.getName());
        var model = PlayerDecoy.spawn(p, e -> PlayerDecoy.copyAppearance(p, e, name));
        area.decoys.put(
                model.getUniqueId(),
                new ConquestSession.Decoy(
                        model, p.getUniqueId(), area.tick + PlayerDecoy.LIFETIME_TICKS));
        return true;
    }
}
