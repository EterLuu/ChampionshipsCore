package ink.ziip.championshipscore.games.laserbox.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.LaserBoxMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.laser.mechanics.LaserGunMechanics;
import ink.ziip.championshipscore.games.laser.mechanics.LaserShotEngine;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.presentation.LaserBeam;
import ink.ziip.championshipscore.games.laser.presentation.LaserCombatMessages;
import ink.ziip.championshipscore.games.laser.presentation.LaserEquipmentItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserHitFeedback;
import ink.ziip.championshipscore.games.laser.presentation.LaserImpact;
import ink.ziip.championshipscore.games.laser.presentation.LaserKillFeedback;
import ink.ziip.championshipscore.games.laser.presentation.LaserReloadFeedback;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponState;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.*;

final class LaserBoxCombat {
    private final LaserBoxSession area;
    private final RuntimePlugin plugin;
    final LaserHitFeedback feedback = new LaserHitFeedback();

    LaserBoxCombat(LaserBoxSession area, RuntimePlugin plugin) {
        this.area = area;
        this.plugin = plugin;
    }

    void fireGun(Player player, LaserGun gun) {
        if (area.round == null || gun == null || !area.active(player)) return;
        UUID id = player.getUniqueId();
        syncReload(player, gun);
        LaserWeaponState.FireResult result = area.round.shoot(id, gun);
        if (result == LaserWeaponState.FireResult.FIRED) {
            fire(player, gun, id, area.right(id), true);
            area.loadout.syncAmmoItem(player, gun);
            area.loadout.syncGunSelection(player);
            if (area.round.reloading(id)) reloadStarted(player, gun);
            else showStatus(player, gun);
        } else if (result == LaserWeaponState.FireResult.RELOADING) showStatus(player, gun);
    }

    /** Sword swings deal flat damage; the vanilla attack is cancelled, so nobody is pushed. */
    void melee(Player attacker, Player victim) {
        if (area.round == null || !area.active(attacker) || !area.active(victim)) return;
        UUID id = attacker.getUniqueId();
        boolean onRight = area.right(id);
        if (area.right(victim.getUniqueId()) == onRight || !area.round.melee(id)) return;
        area.loadout.syncGunSelection(attacker);
        if (hit(
                victim,
                id,
                onRight,
                false,
                false,
                LaserWeaponState.MELEE_DAMAGE,
                LaserEquipmentItems.name(LaserGunItems.MELEE_TYPE),
                LaserGun.HitRegion.BODY,
                false)) LaserGunMechanics.playMeleeSound(victim);
    }

    /** Keeps the reload in step with the gun in hand; {@code held} is null for anything else. */
    void syncReload(Player player, LaserGun held) {
        if (area.round == null) return;
        UUID id = player.getUniqueId();
        LaserGun reloading = area.round.reloadGun(id);
        switch (area.round.hold(id, held)) {
            case STARTED -> reloadStarted(player, held);
            case STOPPED -> LaserReloadFeedback.stopped(player, reloading);
            case COMPLETED -> {
                LaserReloadFeedback.completed(player, held);
                area.loadout.syncAmmoItem(player, held);
                showStatus(player, held);
            }
            case NONE -> {}
        }
    }

    void reloadStarted(Player player, LaserGun gun) {
        area.loadout.endAiming(player);
        LaserReloadFeedback.started(player, gun, area.round.reloadRemaining(player.getUniqueId()));
        showStatus(player, gun);
    }

    void showStatus(Player player, LaserGun gun) {
        UUID id = player.getUniqueId();
        LaserGunItems.showCombatStatus(
                player,
                gun,
                gun == null ? 0 : area.round.ammo(id, gun),
                area.round.reloadRemaining(id),
                area.round.protectionRemaining(id));
    }

    private void fire(
            Player shooter, LaserGun gun, UUID owner, boolean onRight, boolean intercept) {
        Set<UUID> ids = new LinkedHashSet<>(area.participants());
        ids.addAll(area.slot().getSpectatorUniqueIds());
        Location shotEye = shooter.getEyeLocation();
        List<Player> viewers =
                LaserBeam.viewers(
                        shotEye.getWorld(),
                        shotEye,
                        shotEye.getDirection(),
                        gun.range(),
                        ids.stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList());
        Color beamColor = teamColor(onRight);
        LaserBoxRound shootingRound = area.round;
        long generation = area.slot().captureGameGeneration();
        LaserShotEngine.fire(
                shooter,
                gun,
                area.round.burstShot(shooter.getUniqueId()),
                area.round.stance().read(shooter, area.round.tick()),
                area.loadout.aiming(shooter),
                new LaserShotEngine.Context() {

                    public boolean current() {
                        return area.round == shootingRound
                                && area.slot().captureGameGeneration() == generation
                                && area.combatLive()
                                && area.active(shooter);
                    }

                    public boolean collidable(Entity entity) {
                        return entity instanceof Player player && area.active(player)
                                || intercept && area.grenades.containsKey(entity.getUniqueId());
                    }

                    public boolean enemy(Player player) {
                        return area.active(player) && area.right(player.getUniqueId()) != onRight;
                    }

                    public void beam(World world, Location eye, Vector direction, double distance) {
                        LaserBeam.draw(world, eye, direction, distance, viewers, beamColor);
                    }

                    public void intercept(Entity entity, Vector point) {
                        LaserBoxSession.Grenade grenade =
                                area.grenades.remove(entity.getUniqueId());
                        if (grenade == null) return;
                        Location location = entity.getLocation();
                        entity.remove();
                        area.players().stream()
                                .filter(
                                        p ->
                                                area.active(p)
                                                        && area.right(p.getUniqueId()) != onRight)
                                .min(
                                        Comparator.comparingDouble(
                                                p -> p.getLocation().distanceSquared(location)))
                                .ifPresent(
                                        p ->
                                                hit(
                                                        p,
                                                        owner,
                                                        onRight,
                                                        false,
                                                        false,
                                                        LaserGun.RIFLE.damage(
                                                                LaserGun.HitRegion.BODY,
                                                                location.distance(
                                                                        p.getEyeLocation())),
                                                        LaserGunItems.gunName(gun),
                                                        LaserGun.HitRegion.BODY,
                                                        false));
                    }

                    public void damage(
                            Player player, double amount, LaserGun.HitRegion region, Vector point) {
                        if (hit(
                                player,
                                owner,
                                onRight,
                                false,
                                false,
                                amount,
                                LaserGunItems.gunName(gun),
                                region,
                                true)) LaserImpact.draw(shotEye.getWorld(), point, viewers);
                    }
                });
    }

    private Color teamColor(boolean right) {
        ChampionshipTeam team = right ? area.rightTeam() : area.leftTeam();
        return TeamColors.fromHex(team.getColorCode());
    }

    void hit(Player victim, UUID owner, boolean onRight, boolean gas, boolean strike) {
        hit(victim, owner, onRight, gas, strike, 100.0D, null, LaserGun.HitRegion.BODY, false);
    }

    boolean hit(
            Player victim,
            UUID owner,
            boolean onRight,
            boolean gas,
            boolean strike,
            double amount,
            String weapon,
            LaserGun.HitRegion hitRegion,
            boolean bullet) {
        boolean introduction = area.isIntroductionCombat();
        if (!area.combatLive()
                || !area.isGameplayParticipant(victim)
                || victim.getGameMode() != GameMode.ADVENTURE
                || !area.round.ready(victim.getUniqueId())
                || !introduction && !gas && area.slot().notInArea(victim.getLocation())
                || area.right(victim.getUniqueId()) == onRight
                || owner != null && !area.slot().isGameplayParticipant(owner)) return false;
        UUID id = victim.getUniqueId();
        if (area.round.protectedFromHits(id)) return false;
        if (gas && area.smoke.contains(victim)) return false;
        if (strike && area.round.shield(id) > 0) {
            area.round.destroyShield(id);
            area.syncChestplate(victim);
            victim.setLevel((int) Math.ceil(area.round.health(id)));
            return false;
        }
        UUID killer = owner != null && area.participants().contains(owner) ? owner : null;
        LaserBoxRound.DamageResult result =
                area.round.damage(
                        id, area.right(id), gas || introduction, killer, amount, !introduction);
        if (result == LaserBoxRound.DamageResult.IGNORED) return false;
        area.loadout.syncGunSelection(victim);
        if (result == LaserBoxRound.DamageResult.SHIELD) {
            area.syncChestplate(victim);
            victim.setLevel((int) Math.ceil(area.round.health(id)));
            victim.playSound(victim.getLocation(), Sound.ITEM_SHIELD_BLOCK, 1, 1);
            return false;
        }
        if (bullet) {
            area.loadout.slow(id, area.round.tick());
            area.loadout.syncMovementSpeed(victim);
        }
        feedback.hit(victim, bullet);
        if (result == LaserBoxRound.DamageResult.DAMAGED) {
            area.syncChestplate(victim);
            double hp = area.round.health(id);
            victim.setLevel((int) Math.ceil(hp));
            victim.setExp((float) Math.clamp(hp / 100.0, 0.0, 1.0));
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
        if (killer != null && !introduction) {
            LaserKillFeedback.burst(
                    victim, teamColor(area.right(killer)), hitRegion == LaserGun.HitRegion.HEAD);
        }
        if (!introduction) {
            for (ItemStack stack : victim.getInventory().getContents())
                if (area.loadout.consumable(area.loadout.type(stack)))
                    area.supplies.drop(victim.getLocation(), stack.clone());
        }
        area.pickupHints.clear(id);
        victim.getInventory().clear();
        area.loadout.endAiming(victim);
        victim.setLevel(0);
        victim.setExp(0F);
        victim.removePotionEffect(PotionEffectType.GLOWING);
        area.slot().recoveryMechanic().sideline(victim, SidelineReason.RESPAWNING, null);
        area.loadout.clearMovementSpeed(victim);
        if (area.round.respawning(id)) {
            LaserCombatMessages.showDeathBeat(
                    victim,
                    killer == null ? null : LaserCombatMessages.combatant(plugin, killer),
                    hitRegion == LaserGun.HitRegion.HEAD,
                    Math.max(1, area.round.respawnRemaining(id)));
        }
        if (killer != null && !introduction) {
            CoreMessages.killCue(Bukkit.getPlayer(killer));
            area.addPlayerPoints(
                    killer, area.slot().getGameConfig().games().laserBox().scoring().kill());
        }
        String weaponName =
                weapon == null
                        ? strike
                                ? LaserEquipmentItems.name("strike")
                                : owner == null
                                        ? MessageConfig.logText("logs.games.LaserBox.session.venue")
                                        : LaserBoxMessages.LASER_BOX_SPECIAL_ATTACK_NAME
                        : weapon;
        String attackerName =
                owner == null
                        ? MessageConfig.logText("logs.games.LaserBox.session.venue")
                        : LaserCombatMessages.combatant(plugin, owner);
        area.slot()
                .audience()
                .message(
                        LaserCombatMessages.elimination(
                                hitRegion,
                                attackerName,
                                LaserCombatMessages.combatant(plugin, id),
                                weaponName));
        if (!introduction && (area.round.right() == 0 || area.round.left() == 0)) area.finishBout();
        return true;
    }
}
