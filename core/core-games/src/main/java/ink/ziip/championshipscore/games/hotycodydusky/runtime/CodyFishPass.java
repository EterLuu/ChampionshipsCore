package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.HotyCodyDuskyMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.*;

final class CodyFishPass {
    private final HotyCodyDuskySession area;
    private final RuntimePlugin plugin;

    CodyFishPass(HotyCodyDuskySession area, RuntimePlugin plugin) {
        this.area = area;
        this.plugin = plugin;
    }

    boolean breakVest(Player player) {
        boolean broken =
                area.appearance != null
                        && area.appearance.hotbar.breakVest(
                                player, area.isStealthed(player.getUniqueId()));
        if (broken) area.invalidatePlayerSidebar(player);
        return broken;
    }

    void passFish(Player from, Player to) {
        passFish(from, to, from.getLocation(), true);
    }

    void passFish(Player from, Player to, Location impactOrigin) {
        passFish(from, to, impactOrigin, true);
    }

    void passFish(Player from, Player to, Location impactOrigin, boolean directManualPass) {
        UUID source = from.getUniqueId(), target = to.getUniqueId();
        if (area.stage() != GameStageEnum.PROGRESS
                || !area.isGameplayParticipant(from)
                || !area.isGameplayParticipant(to)
                || area.deathPlayer.contains(source)
                || area.deathPlayer.contains(target)
                || area.arenaOf(source) != area.arenaOf(target)
                || !area.isInsideAssignedArena(from)
                || !area.isInsideAssignedArena(to)) return;
        if (area.wave.isImmune() && area.wave.holds(source) && !area.wave.holds(target)) {
            if (area.runTicks - area.shieldHintTicks.getOrDefault(source, -20) >= 8) {
                area.shieldHintTicks.put(source, area.runTicks);
                from.playSound(from.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.8f, 1.1f);
                to.playSound(to.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.8f, 1.1f);
                CoreMessages.sendActionBar(
                        from,
                        MessageConfig.codeText(
                                "games.HotyCodyDusky.items.immune", area.wave.immunityRemaining()));
            }
            return;
        }
        boolean duel =
                area.playerArenas.entrySet().stream()
                        .noneMatch(
                                e ->
                                        e.getValue() == area.arenaOf(source)
                                                && !e.getKey().equals(source)
                                                && !e.getKey().equals(target)
                                                && !area.deathPlayer.contains(e.getKey())
                                                && area.isGameplayParticipant(e.getKey()));
        if (area.wave.active() && area.wave.holds(source) && !area.wave.holds(target)) {
            int tagBackTicks = area.wave.tagBackRemainingTicks(source, target);
            if (tagBackTicks > 0) {
                if (area.runTicks - area.shieldHintTicks.getOrDefault(source, -20) >= 8) {
                    area.shieldHintTicks.put(source, area.runTicks);
                    from.playSound(from.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.75f, 1.35f);
                    String seconds = String.format(Locale.ROOT, "%.1f", tagBackTicks / 20.0);
                    CoreMessages.sendActionBar(
                            from,
                            MessageConfig.codeText(
                                    duel
                                            ? "games.HotyCodyDusky.items.tagback-blocked-duel"
                                            : "games.HotyCodyDusky.items.tagback-blocked",
                                    seconds));
                }
                return;
            }
        }
        if (!area.wave.canPass(source, target, duel)) return;
        Location origin = impactOrigin != null ? impactOrigin : from.getLocation();
        if (breakVest(to)) {
            applyKnockback(to, origin, 0.25);
            CoreMessages.sendActionBar(
                    from, MessageConfig.codeText("games.HotyCodyDusky.vest-broken-passer"));
            CoreMessages.sendActionBar(
                    to, MessageConfig.codeText("games.HotyCodyDusky.vest-broken-defender"));
            return;
        }
        var fromTeam = plugin.getTeamManager().getTeamByPlayer(source);
        var toTeam = plugin.getTeamManager().getTeamByPlayer(target);
        boolean opposingTeam = fromTeam == null || !fromTeam.equals(toTeam);
        if (!area.wave.pass(source, target, duel, directManualPass && opposingTeam)) return;
        if (area.terrain != null) area.terrain.dismount(target);
        if (to.isInsideVehicle()) to.leaveVehicle();
        boolean melee = from.getLocation().distanceSquared(origin) < 0.01;
        applyPassImpact(from, to, origin, melee && from.isSprinting() ? 0.55 : 0.4);
        removeFish(from);
        from.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.SPEED,
                        HotyCodyDuskySession.PASSER_ESCAPE_SPEED_TICKS,
                        1,
                        false,
                        false));
        // The receiver gets the holder prompt, and the sidebar lists holders for everyone else.
        String passed =
                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_GIVE_CODY_TO_PLAYER
                        .replace("%from%", CoreMessages.formatPlayerName(plugin, from))
                        .replace("%to%", CoreMessages.formatPlayerName(plugin, to));
        CoreMessages.sendActionBar(from, passed);
        area.slot().audience().spectatorActionBar(passed);
        equipFish(to, true);
        area.invalidateSidebar();
    }

    private void applyPassImpact(Player from, Player to, Location origin, double knockback) {
        Location targetLoc = to.getLocation();
        to.playHurtAnimation(
                HotyCodyDuskySession.hurtAnimationYaw(
                        origin.getX(),
                        origin.getZ(),
                        targetLoc.getX(),
                        targetLoc.getZ(),
                        targetLoc.getYaw()));
        applyKnockback(to, origin, knockback);
        to.getWorld().playSound(targetLoc, Sound.ENTITY_PLAYER_HURT, 0.9f, 1.0f);
        from.playSound(from.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.9f, 1.15f);
        to.getWorld()
                .spawnParticle(
                        Particle.CRIT, targetLoc.clone().add(0, 1.1, 0), 6, 0.3, 0.35, 0.3, 0.15);
    }

    private void applyKnockback(Player target, Location origin, double strength) {
        if (area.items != null && area.items.tools.isJailed(target)) return;
        Location targetLoc = target.getLocation();
        area.movement()
                .knockback(
                        target,
                        strength,
                        origin.getX() - targetLoc.getX(),
                        origin.getZ() - targetLoc.getZ(),
                        10);
    }

    void equipFish(Player player, boolean fromPass) {
        if (area.appearance == null) area.appearance = new BasinAppearance();
        UUID id = player.getUniqueId();
        area.terrain.clearExposure(id);
        PurpleArenaRun.Ability skill = area.terrain.selected(player);
        area.showSkill(player, skill);
        area.appearance.mark(player, plugin.getTeamManager().getTeamByPlayer(id));
        player.getWorld()
                .spawnParticle(
                        Particle.DUST,
                        player.getLocation().add(0, 1.8, 0),
                        10,
                        0.25,
                        0.2,
                        0.25,
                        0,
                        BasinParticles.COD);
        if (fromPass) {
            area.pendingHolderSpeedTicks.put(
                    id, area.runTicks + HotyCodyDuskySession.RECEIVER_SPEED_DELAY_TICKS);
        } else {
            area.pendingHolderSpeedTicks.remove(id);
            area.applyHolderSpeed(player);
        }
        player.playSound(player, Sound.ENTITY_COD_FLOP, 1, 1);
        CoreMessages.sendActionBar(
                player,
                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_PLAYER_RECEIVED_CODY.replace(
                                "%player%", CoreMessages.formatPlayerName(plugin, player))
                        + " "
                        + MessageConfig.codeText(
                                "games.HotyCodyDusky.items.ability-controls", skill.title()));
    }

    void removeFish(Player player) {
        UUID id = player.getUniqueId();
        area.pendingHolderSpeedTicks.remove(id);
        area.showSkill(player, null);
        if (area.terrain != null) area.terrain.releaseSource(player);
        if (area.items != null) area.items.tools.clearRevealsForViewer(id);
        if (area.appearance != null) area.appearance.release(id);
        area.equipTeam(player);
        player.removePotionEffect(PotionEffectType.SPEED);
    }
}
