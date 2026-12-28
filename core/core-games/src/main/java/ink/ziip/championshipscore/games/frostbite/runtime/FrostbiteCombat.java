package ink.ziip.championshipscore.games.frostbite.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.FrostbiteMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbite.mechanics.FrostbiteFrozenEquipment;
import ink.ziip.championshipscore.games.frostbite.model.FrostbiteItem;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.potion.*;
import org.bukkit.util.Vector;

import java.util.*;

final class FrostbiteCombat {
    private final FrostbiteSession area;
    private final RuntimePlugin plugin;
    private final Map<UUID, Integer> freezeCues = new HashMap<>();

    FrostbiteCombat(FrostbiteSession area, RuntimePlugin plugin) {
        this.area = area;
        this.plugin = plugin;
    }

    void melee(Player attacker, Player victim) {
        if (!area.acting(attacker)
                || !area.playing(victim)
                || !area.round.enemies(attacker.getUniqueId(), victim.getUniqueId())) return;
        UUID id = attacker.getUniqueId();
        if (area.meleeCooldown.getOrDefault(id, 0) > area.tick) return;
        FrostbiteItem item = area.item(attacker.getInventory().getItemInMainHand());
        if (item == FrostbiteItem.AXE && attacker.getAttackCooldown() < .9F) {
            attacker.sendActionBar(
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteShowdown.axe-charge")));
            return;
        }
        area.meleeCooldown.put(id, area.tick + 8);
        reveal(attacker);
        if (item == FrostbiteItem.AXE) {
            UUID killer = area.round.instantKill(id, victim.getUniqueId(), area.tick);
            if (killer != null) {
                area.abilities().consume(attacker);
                area.handleElimination(killer, victim.getUniqueId());
            }
        } else if (freeze(id, victim) && item == FrostbiteItem.ICICLE) {
            area.abilities().consume(attacker);
            area.abilities().giveRandom(attacker, null);
            area.abilities().giveRandom(attacker, area.item(attacker.getInventory().getItem(0)));
        }
    }

    boolean freeze(UUID attacker, Player victim) {
        if (!area.playing(victim)
                || !area.round.freeze(
                        attacker,
                        victim.getUniqueId(),
                        area.tick,
                        area.slot()
                                        .getGameConfig()
                                        .games()
                                        .frostbiteShowdown()
                                        .rules()
                                        .freezeSeconds()
                                * 20)) return false;
        boolean phoenix = area.abilities().has(victim, FrostbiteItem.PHOENIX);
        FrostbiteSession.Prop camp = area.abilities().camp(victim.getUniqueId());
        Location frozenAt = victim.getLocation().clone();
        clearCombat(victim);
        if (phoenix) {
            playPhoenixEffect(victim);
            area.round.thaw(victim.getUniqueId());
            area.equipTeamArmor(victim);
            area.updateHeatState(victim);
            CoreMessages.pushToast(
                    victim,
                    "phoenix",
                    LegacyText.component(FrostbiteMessages.FROSTBITE_PHOENIX_CONSUMED));
            return true;
        }
        applyFrozenState(victim);
        if (camp != null) {
            var particles = new NearbyParticles(frozenAt);
            particles.emit(Particle.FLAME, 1, 40, .45, .7, .45, .03);
            particles.emit(Particle.LAVA, 1, 8, .35, .5, .35, .02);
            area.remove(camp);
            Location returnLocation = camp.location.clone();
            thaw(victim);
            area.teleport(victim, returnLocation);
            victim.setFallDistance(0);
            CoreMessages.pushToast(
                    victim,
                    "campfire",
                    LegacyText.component(FrostbiteMessages.FROSTBITE_CAMPFIRE_RETURNED));
            return true;
        }
        Player attackerPlayer = Bukkit.getPlayer(attacker);
        if (attackerPlayer != null) {
            // An area item may freeze several rivals in one tick.
            if (!Objects.equals(freezeCues.put(attacker, area.tick), area.tick))
                attackerPlayer.playSound(
                        attackerPlayer.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, .5F, 1.25F);
            CoreMessages.pushToast(
                    attackerPlayer,
                    "freeze",
                    LegacyText.component(
                            FrostbiteMessages.FROSTBITE_FREEZE_SUCCESS.replace(
                                    "%player%", CoreMessages.formatPlayerName(plugin, victim))));
        }
        return true;
    }

    private void playPhoenixEffect(Player player) {
        player.playEffect(EntityEffect.TOTEM_RESURRECT);
    }

    void applyFrozenState(Player victim) {
        FrostbiteFrozenEquipment.apply(victim.getInventory());
        area.freezeLocations.put(victim.getUniqueId(), victim.getLocation());
        victim.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.SLOWNESS,
                        PotionEffect.INFINITE_DURATION,
                        255,
                        true,
                        false));
        victim.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.WEAKNESS,
                        PotionEffect.INFINITE_DURATION,
                        255,
                        true,
                        false));
        plugin.getMovementAuthority().setVelocity(victim, new Vector(), 5);
        victim.setFreezeTicks(130);
        new NearbyParticles(victim.getWorld(), victim.getX(), victim.getY(), victim.getZ())
                .emit(Particle.SNOWFLAKE, 1, 25, .4, .7, .4, .02);
        victim.playSound(victim.getLocation(), Sound.BLOCK_GLASS_BREAK, .5F, .7F);
        victim.sendActionBar(LegacyText.component(FrostbiteMessages.FROSTBITE_FROZEN));
    }

    private void thaw(Player p) {
        area.round.thaw(p.getUniqueId());
        area.freezeLocations.remove(p.getUniqueId());
        p.setFreezeTicks(0);
        FrostbiteFrozenEquipment.clear(p.getInventory());
        area.equipTeamArmor(p);
        area.updateHeatState(p);
        p.removePotionEffect(PotionEffectType.SLOWNESS);
        p.removePotionEffect(PotionEffectType.WEAKNESS);
    }

    void clearCombat(Player p) {
        area.freezeLocations.remove(p.getUniqueId());
        p.setFreezeTicks(0);
        FrostbiteFrozenEquipment.clear(p.getInventory());
        p.setFireTicks(0);
        area.supplyHints.clear(p.getUniqueId());
        for (PotionEffect effect : p.getActivePotionEffects())
            p.removePotionEffect(effect.getType());
        reveal(p);
    }

    void reveal(Player p) {
        area.invisibleUntil.remove(p.getUniqueId());
        p.removePotionEffect(PotionEffectType.INVISIBILITY);
    }
}
