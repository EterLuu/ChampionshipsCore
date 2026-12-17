package ink.ziip.championshipscore.games.laserbox.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.LaserBoxMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.laser.mechanics.LaserShotEngine;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.presentation.LaserBeam;
import ink.ziip.championshipscore.games.laser.presentation.LaserCombatMessages;
import ink.ziip.championshipscore.games.laser.presentation.LaserEquipmentItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserImpact;
import ink.ziip.championshipscore.games.laser.presentation.LaserKillFeedback;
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

    LaserBoxCombat(LaserBoxSession area, RuntimePlugin plugin) {
        this.area = area;
        this.plugin = plugin;
    }

    void fireGun(Player player, LaserGun gun) {
        if (area.round == null || gun == null || !area.active(player)) return;
        UUID id = player.getUniqueId();
        cancelReloadIfNotHolding(player);
        boolean wasReloading = area.round.reloading(id);
        LaserWeaponState.FireResult result = area.round.shoot(id, gun);
        if (result == LaserWeaponState.FireResult.FIRED) {
            fire(player, gun, id, area.right(id), true);
            area.loadout.syncAmmoItem(player, gun);
            area.loadout.syncGunSelection(player);
            showAmmo(player, gun);
            if (!wasReloading && area.round.reloading(id)) playReloadStartSound(player);
        } else if (result == LaserWeaponState.FireResult.RELOADING) {
            if (!wasReloading) playReloadStartSound(player);
            startReload(player, gun);
        }
    }

    void playReloadStartSound(Player player) {
        area.loadout.endAiming(player);
        World world = player.getWorld();
        if (world != null)
            world.playSound(player.getLocation(), Sound.ITEM_CROSSBOW_LOADING_START, 0.85F, 0.9F);
    }

    void startReload(Player player, LaserGun gun) {
        area.loadout.endAiming(player);
        int remaining = area.round.reloadRemaining(player.getUniqueId());
        player.setCooldown(gun.material(), remaining);
        LaserGunItems.showCombatStatus(
                player,
                gun,
                area.round.ammo(player.getUniqueId(), gun),
                remaining,
                area.round.protectionRemaining(player.getUniqueId()));
    }

    /** Reloads are interrupted as soon as the reloading gun leaves the player's main hand. */
    void cancelReloadIfNotHolding(Player player) {
        if (area.round == null) return;
        UUID id = player.getUniqueId();
        LaserGun reloadingGun = area.round.reloadGun(id);
        if (reloadingGun == null
                || reloadingGun == area.loadout.gun(player.getInventory().getItemInMainHand()))
            return;
        area.round.cancelReload(id);
        player.setCooldown(reloadingGun.material(), 0);
        CoreMessages.sendActionBar(
                player, MessageConfig.codeText("games.LaserBox.reload-cancelled"));
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.45F, 0.75F);
    }

    private void showAmmo(Player player, LaserGun gun) {
        if (area.round.reloading(player.getUniqueId())) {
            startReload(player, gun);
            return;
        }
        LaserGunItems.showCombatStatus(
                player,
                gun,
                area.round.ammo(player.getUniqueId(), gun),
                0,
                area.round.protectionRemaining(player.getUniqueId()));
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
        LaserBoxRound shootingRound = area.round;
        long generation = area.slot().captureGameGeneration();
        LaserShotEngine.fire(
                shooter,
                gun,
                area.round.burstShot(shooter.getUniqueId()),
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
                        LaserBeam.draw(world, eye, direction, distance, viewers);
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
                                                        gun,
                                                        LaserGun.HitRegion.BODY,
                                                        false));
                    }

                    public void damage(
                            Player player, double amount, LaserGun.HitRegion region, Vector point) {
                        if (hit(player, owner, onRight, false, false, amount, gun, region, true))
                            LaserImpact.draw(shotEye.getWorld(), point, viewers);
                    }
                });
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
            LaserGun weapon,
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
        if (bullet) {
            area.loadout.slow(id, area.round.tick());
            area.loadout.syncMovementSpeed(victim);
        }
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
        if (result == LaserBoxRound.DamageResult.DAMAGED) {
            area.syncChestplate(victim);
            double hp = area.round.health(id);
            victim.setLevel((int) Math.ceil(hp));
            victim.setExp((float) Math.clamp(hp / 100.0, 0.0, 1.0));
            victim.playHurtAnimation(0F);
            victim.playSound(victim.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.7F, 1.0F);
            return true;
        }
        victim.playHurtAnimation(0F);
        Location deathLoc = victim.getLocation();
        if (deathLoc != null && deathLoc.getWorld() != null) {
            deathLoc.getWorld().playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.7F, 1.0F);
            if (hitRegion == LaserGun.HitRegion.HEAD) {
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
        if (killer != null && !introduction) {
            ChampionshipTeam killerTeam = area.right(killer) ? area.rightTeam() : area.leftTeam();
            LaserKillFeedback.burst(
                    victim,
                    TeamColors.fromHex(killerTeam.getColorCode()),
                    area.itemKey,
                    hitRegion == LaserGun.HitRegion.HEAD);
        }
        if (!introduction) {
            for (ItemStack stack : victim.getInventory().getContents()) {
                String kind = area.loadout.type(stack);
                if (kind != null
                        && !kind.equals("ammo")
                        && !area.loadout.selector(kind)
                        && stack.getType() != Material.SPECTRAL_ARROW
                        && area.loadout.gun(stack) == null)
                    area.supplies.drop(victim.getLocation(), stack.clone());
            }
        }
        area.pickupHints.clear(id);
        victim.getInventory().clear();
        area.loadout.endAiming(victim);
        victim.setLevel(0);
        victim.setExp(0F);
        victim.removePotionEffect(PotionEffectType.GLOWING);
        area.slot().recoveryMechanic().eliminate(victim, null);
        area.loadout.clearMovementSpeed(victim);
        if (area.round.respawning(id)) {
            LaserCombatMessages.showDeathBeat(
                    victim,
                    killer == null ? null : CoreMessages.formatPlayerName(plugin, killer),
                    hitRegion == LaserGun.HitRegion.HEAD,
                    Math.max(1, area.round.respawnRemaining(id)));
        }
        if (killer != null && !introduction) {
            area.addPlayerPoints(
                    killer, area.slot().getGameConfig().games().laserBox().scoring().kill());
            Player player = Bukkit.getPlayer(killer);
            LaserBoxRound feedbackRound = area.round;
            long feedbackGeneration = area.slot().captureGameGeneration();
            if (player != null)
                LaserKillFeedback.play(
                        player,
                        feedbackRound.kills(killer),
                        plugin,
                        () ->
                                area.slot().captureGameGeneration() == feedbackGeneration
                                        && area.current()
                                        && area.round == feedbackRound
                                        && !area.slot().notAreaPlayer(player));
        }
        String weaponName =
                weapon == null
                        ? strike
                                ? LaserEquipmentItems.name("strike")
                                : owner == null
                                        ? MessageConfig.logText("logs.games.LaserBox.session.venue")
                                        : LaserBoxMessages.LASER_BOX_SPECIAL_ATTACK_NAME
                        : LaserGunItems.gunName(weapon);
        String attackerName =
                owner == null
                        ? MessageConfig.logText("logs.games.LaserBox.session.venue")
                        : CoreMessages.formatPlayerName(plugin, owner);
        area.slot()
                .audience()
                .message(
                        LaserCombatMessages.elimination(
                                hitRegion,
                                attackerName,
                                CoreMessages.formatPlayerName(plugin, victim),
                                weaponName));
        if (!introduction && (area.round.right() == 0 || area.round.left() == 0)) area.finishBout();
        return true;
    }
}
