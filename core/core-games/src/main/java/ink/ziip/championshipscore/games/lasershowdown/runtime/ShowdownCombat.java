package ink.ziip.championshipscore.games.lasershowdown.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.laser.mechanics.LaserGunMechanics;
import ink.ziip.championshipscore.games.laser.mechanics.LaserShotEngine;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.presentation.LaserBeam;
import ink.ziip.championshipscore.games.laser.presentation.LaserCombatMessages;
import ink.ziip.championshipscore.games.laser.presentation.LaserEquipmentItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserHealth;
import ink.ziip.championshipscore.games.laser.presentation.LaserHitFeedback;
import ink.ziip.championshipscore.games.laser.presentation.LaserImpact;
import ink.ziip.championshipscore.games.laser.presentation.LaserKillFeedback;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponState;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.spi.game.GameRunMode;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.util.Vector;

import java.util.*;

final class ShowdownCombat {
    private final LaserShowdownSession area;
    private final RuntimePlugin plugin;
    final LaserHealth vitals = new LaserHealth();
    final LaserHitFeedback feedback = new LaserHitFeedback();

    ShowdownCombat(LaserShowdownSession area, RuntimePlugin plugin) {
        this.area = area;
        this.plugin = plugin;
    }

    void fireGun(Player shooter, LaserGun weapon) {
        if (weapon == null || !area.active(shooter)) return;
        UUID id = shooter.getUniqueId();
        area.syncReload(shooter, weapon);
        boolean scopedShot = area.aiming(shooter);
        LaserWeaponState.FireResult result =
                area.weapons.shoot(id, weapon, area.laserTick, area.active(shooter));
        if (result == LaserWeaponState.FireResult.RELOADING) {
            area.showStatus(shooter, weapon);
            return;
        }
        if (result != LaserWeaponState.FireResult.FIRED) return;
        area.lockGunSelection(shooter);
        area.syncAmmoItem(shooter, weapon);
        if (area.weapons.reloading(id)) area.reloadStarted(shooter, weapon);
        else area.showStatus(shooter, weapon);
        Set<Player> candidates = new LinkedHashSet<>();
        for (Player viewer : area.players())
            if (area.sameArena(shooter, viewer)) candidates.add(viewer);
        for (UUID uuid : area.slot().getSpectatorUniqueIds()) {
            Player viewer = Bukkit.getPlayer(uuid);
            if (viewer != null) candidates.add(viewer);
        }
        Location eye = shooter.getEyeLocation();
        List<Player> viewers =
                LaserBeam.viewers(
                        eye.getWorld(), eye, eye.getDirection(), weapon.range(), candidates);
        LaserWeaponState shootingWeapons = area.weapons;
        long generation = area.slot().captureGameGeneration();
        LaserShotEngine.fire(
                shooter,
                weapon,
                area.weapons.burstShot(id),
                area.weapons.stance().read(shooter, area.laserTick),
                scopedShot,
                new LaserShotEngine.Context() {

                    public boolean current() {
                        return area.weapons == shootingWeapons
                                && area.slot().captureGameGeneration() == generation
                                && area.active(shooter);
                    }

                    public boolean collidable(Entity entity) {
                        return entity instanceof Player player
                                && area.active(player)
                                && area.sameArena(shooter, player);
                    }

                    public boolean enemy(Player player) {
                        return ShowdownCombat.this.enemy(shooter, player);
                    }

                    public void beam(World world, Location eye, Vector direction, double distance) {
                        LaserBeam.draw(world, eye, direction, distance, viewers);
                    }

                    public void pelletHit(Player player, LaserGun.HitRegion region) {
                        if (area.assignments.player(player.getUniqueId()).protection(area.laserTick)
                                == 0) recordEnemyHit(id, region);
                    }

                    public void damage(
                            Player player, double amount, LaserGun.HitRegion region, Vector point) {
                        if (applyHit(shooter, player, amount, weapon, region))
                            LaserImpact.draw(eye.getWorld(), point, viewers);
                    }
                });
    }

    /** Sword swings deal flat damage; the vanilla attack is cancelled, so nobody is pushed. */
    void melee(Player attacker, Player victim) {
        if (!enemy(attacker, victim)
                || !area.weapons.melee(attacker.getUniqueId(), area.laserTick, true)) return;
        area.lockGunSelection(attacker);
        if (applyHit(
                attacker, victim, LaserWeaponState.MELEE_DAMAGE, null, LaserGun.HitRegion.BODY))
            LaserGunMechanics.playMeleeSound(victim);
    }

    boolean enemy(Player attacker, Player victim) {
        if (!area.active(attacker) || !area.active(victim) || !area.sameArena(attacker, victim))
            return false;
        ChampionshipTeam attackerTeam = plugin.getTeamManager().getTeamByPlayer(attacker);
        ChampionshipTeam victimTeam = plugin.getTeamManager().getTeamByPlayer(victim);
        return attackerTeam != null && victimTeam != null && !attackerTeam.equals(victimTeam);
    }

    private void recordEnemyHit(UUID attacker, LaserGun.HitRegion region) {
        area.scores.hit(attacker, region == LaserGun.HitRegion.HEAD);
    }

    /** {@code weapon} is null for the sword. */
    private boolean applyHit(
            Player attacker,
            Player victim,
            double damage,
            LaserGun weapon,
            LaserGun.HitRegion region) {
        if (!enemy(attacker, victim)) return false;
        ChampionshipTeam attackerTeam = plugin.getTeamManager().getTeamByPlayer(attacker);
        UUID victimId = victim.getUniqueId();
        var victimState = area.assignments.player(victimId);
        if (victimState.protection(area.laserTick) > 0) return false;
        double health =
                weapon == null
                        ? victimState.takeDamage(damage)
                        : victimState.takeHit(area.laserTick, damage);
        area.syncMovementEffects(victim, area.gun(victim.getInventory().getItemInMainHand()));
        area.lockGunSelection(victim);
        feedback.hit(victim, weapon != null);
        if (health > 0) {
            vitals.sync(victim, health);
            victim.playSound(victim.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.7F, 1.0F);
            return true;
        }
        Location deathLoc = victim.getLocation();
        if (deathLoc != null && deathLoc.getWorld() != null) {
            deathLoc.getWorld().playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.7F, 1.0F);
            deathLoc.getWorld()
                    .spawnParticle(
                            Particle.CLOUD,
                            deathLoc.clone().add(0, 1, 0),
                            10,
                            0.3,
                            0.45,
                            0.3,
                            0.03);
        }
        area.spawnSelector.died(victimId, victim.getLocation());
        area.finishLife(victimId);
        area.clearLaserEffects(victim);
        victimState.die(area.deathTick());
        victim.getInventory().clear();
        vitals.sync(victim, 0);
        area.slot().recoveryMechanic().sideline(victim, SidelineReason.RESPAWNING, null);
        if (victimState.respawnAt() != null) {
            LaserCombatMessages.showDeathBeat(
                    victim,
                    LaserCombatMessages.combatant(plugin, attacker.getUniqueId()),
                    region == LaserGun.HitRegion.HEAD,
                    Math.max(1, victimState.respawnAt() - area.laserTick));
        }
        ChampionshipTeam killerTeam = attackerTeam;
        if (killerTeam != null)
            LaserKillFeedback.burst(
                    victim,
                    TeamColors.fromHex(killerTeam.getColorCode()),
                    region == LaserGun.HitRegion.HEAD);
        int kills = area.scores.elimination(attacker.getUniqueId(), killerTeam);
        CoreMessages.killCue(attacker);
        area.addPlayerPoints(
                attacker.getUniqueId(),
                area.slot().getGameConfig().games().laserShowdown().scoring().kill());
        area.slot()
                .audience()
                .message(
                        LaserCombatMessages.elimination(
                                area.slot().getGameTypeEnum().toString(),
                                region,
                                LaserCombatMessages.combatant(plugin, attacker.getUniqueId()),
                                LaserCombatMessages.combatant(plugin, victimId),
                                weapon == null
                                        ? LaserEquipmentItems.name(LaserGunItems.MELEE_TYPE)
                                        : LaserGunItems.gunName(weapon)));
        if (reachedKillTarget(kills, area.getTeamScore(attackerTeam))) area.finishBout();
        return true;
    }

    boolean reachedKillTarget(int individualKills, int teamKills) {
        return area.slot().getRunMode() == GameRunMode.DAILY
                ? individualKills >= LaserShowdownSession.DAILY_KILL_TARGET
                : teamKills >= 100;
    }
}
