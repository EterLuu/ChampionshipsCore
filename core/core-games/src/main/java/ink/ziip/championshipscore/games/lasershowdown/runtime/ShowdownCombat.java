package ink.ziip.championshipscore.games.lasershowdown.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.laser.mechanics.LaserShotEngine;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.presentation.LaserBeam;
import ink.ziip.championshipscore.games.laser.presentation.LaserCombatMessages;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserImpact;
import ink.ziip.championshipscore.games.laser.presentation.LaserKillFeedback;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponState;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.util.Vector;

import java.util.*;

final class ShowdownCombat {
    private final LaserShowdownSession area;
    private final RuntimePlugin plugin;

    ShowdownCombat(LaserShowdownSession area, RuntimePlugin plugin) {
        this.area = area;
        this.plugin = plugin;
    }

    void fireGun(Player shooter, LaserGun weapon) {
        if (weapon == null || !area.active(shooter)) return;
        UUID id = shooter.getUniqueId();
        area.cancelReloadIfNotHolding(shooter);
        if (area.weapons.reloading(id) && area.weapons.reloadRemaining(id, area.laserTick) == 0)
            completeReload(shooter);
        boolean scopedShot = area.aiming(shooter);
        boolean wasReloading = area.weapons.reloading(id);
        LaserWeaponState.FireResult result =
                area.weapons.shoot(id, weapon, area.laserTick, area.active(shooter));
        if (result == LaserWeaponState.FireResult.RELOADING) {
            if (!wasReloading) area.showReloadStarted(shooter, weapon);
            else area.showReload(shooter, weapon);
            return;
        }
        if (result != LaserWeaponState.FireResult.FIRED) return;
        area.lockGunSelection(shooter);
        area.syncAmmoItem(shooter, weapon);
        if (!wasReloading && area.weapons.reloading(id)) area.showReloadStarted(shooter, weapon);
        else {
            LaserGunItems.showCombatStatus(
                    shooter,
                    weapon,
                    area.weapons.ammo(id, weapon),
                    0,
                    area.assignments.player(id).protection(area.laserTick));
        }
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
                        if (applyLaserHit(shooter, player, amount, weapon, region))
                            LaserImpact.draw(eye.getWorld(), point, viewers);
                    }
                });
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

    private boolean applyLaserHit(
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
        double health = victimState.takeHit(area.laserTick, damage);
        area.syncMovementEffects(victim, area.gun(victim.getInventory().getItemInMainHand()));
        area.lockGunSelection(victim);
        if (health > 0) {
            victim.setLevel((int) Math.ceil(health));
            victim.setExp((float) Math.clamp(health / 100.0, 0.0, 1.0));
            victim.playHurtAnimation(0F);
            victim.playSound(victim.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.7F, 1.0F);
            return true;
        }
        victim.playHurtAnimation(0F);
        Location deathLoc = victim.getLocation();
        if (deathLoc != null && deathLoc.getWorld() != null) {
            deathLoc.getWorld().playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.7F, 1.0F);
            if (region == LaserGun.HitRegion.HEAD) {
                victim.playSound(deathLoc, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.7F, 0.95F);
            }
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
        victim.setLevel(0);
        victim.setExp(0F);
        area.slot().recoveryMechanic().eliminate(victim, null);
        if (victimState.respawnAt() != null) {
            LaserCombatMessages.showDeathBeat(
                    victim,
                    CoreMessages.formatPlayerName(plugin, attacker),
                    region == LaserGun.HitRegion.HEAD,
                    Math.max(1, victimState.respawnAt() - area.laserTick));
        }
        ChampionshipTeam killerTeam = attackerTeam;
        if (killerTeam != null)
            LaserKillFeedback.burst(
                    victim,
                    TeamColors.fromHex(killerTeam.getColorCode()),
                    area.laserItemKey,
                    region == LaserGun.HitRegion.HEAD);
        int kills = area.scores.elimination(attacker.getUniqueId(), killerTeam);
        area.addPlayerPoints(
                attacker.getUniqueId(),
                area.slot().getGameConfig().games().laserShowdown().scoring().kill());
        long feedbackGeneration = area.slot().captureGameGeneration();
        UUID attackerId = attacker.getUniqueId();
        LaserKillFeedback.play(
                attacker,
                kills,
                plugin,
                () -> isKillFeedbackCurrent(feedbackGeneration, attackerId));
        area.slot()
                .audience()
                .message(
                        LaserCombatMessages.elimination(
                                area.slot().getGameTypeEnum().toString(),
                                region,
                                CoreMessages.formatPlayerName(plugin, attacker),
                                CoreMessages.formatPlayerName(plugin, victim),
                                LaserGunItems.gunName(weapon)));
        if (reachedKillTarget(kills, area.getTeamScore(attackerTeam))) area.finishBout();
        return true;
    }

    boolean isKillFeedbackCurrent(long generation, UUID player) {
        GameStageEnum stage = area.stage();
        return area.slot().captureGameGeneration() == generation
                && !area.slot().isDisposed()
                && (stage == GameStageEnum.PROGRESS || stage == GameStageEnum.END)
                && area.participants().contains(player);
    }

    boolean reachedKillTarget(int individualKills, int teamKills) {
        return area.slot().getRunMode() == GameRunMode.DAILY
                ? individualKills >= LaserShowdownSession.DAILY_KILL_TARGET
                : teamKills >= 100;
    }

    void completeReload(Player player) {
        UUID id = player.getUniqueId();
        LaserGun gun = area.weapons.reloadGun(id);
        if (!area.active(player)
                || gun == null
                || gun != area.gun(player.getInventory().getItemInMainHand())
                || !area.weapons.completeReload(id, gun, area.laserTick)) return;
        player.setCooldown(gun.material(), 0);
        area.syncAmmoItem(player, gun);
        World world = player.getWorld();
        if (world != null)
            world.playSound(player.getLocation(), Sound.ITEM_CROSSBOW_LOADING_END, 0.28F, 1.05F);
        LaserCombatMessages.showReloadComplete(player, gun);
    }
}
