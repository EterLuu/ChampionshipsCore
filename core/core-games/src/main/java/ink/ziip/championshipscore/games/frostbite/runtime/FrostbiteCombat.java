package ink.ziip.championshipscore.games.frostbite.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.FrostbiteMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbite.mechanics.FrostbiteFrozenEquipment;
import ink.ziip.championshipscore.games.frostbite.model.FrostbiteItem;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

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
                            MessageConfig.codeText("games.FrostbiteFrenzy.axe-charge")));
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
                                        .frostbiteFrenzy()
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
            victim.sendActionBar(
                    LegacyText.component(FrostbiteMessages.FROSTBITE_PHOENIX_CONSUMED));
            return true;
        }
        applyFrozenState(victim);
        if (camp != null) {
            frozenAt.getWorld()
                    .spawnParticle(
                            Particle.FLAME, frozenAt.clone().add(0, 1, 0), 40, .45, .7, .45, .03);
            frozenAt.getWorld()
                    .spawnParticle(
                            Particle.LAVA, frozenAt.clone().add(0, 1, 0), 8, .35, .5, .35, .02);
            area.remove(camp);
            Location returnLocation = camp.location.clone();
            thaw(victim);
            area.teleport(victim, returnLocation);
            victim.setFallDistance(0);
            victim.sendActionBar(
                    LegacyText.component(FrostbiteMessages.FROSTBITE_CAMPFIRE_RETURNED));
            return true;
        }
        Player attackerPlayer = Bukkit.getPlayer(attacker);
        if (attackerPlayer != null) {
            attackerPlayer.playSound(
                    attackerPlayer.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1F, 1.25F);
            attackerPlayer.sendActionBar(
                    LegacyText.component(
                            FrostbiteMessages.FROSTBITE_FREEZE_SUCCESS.replace(
                                    "%player%", CoreMessages.formatPlayerName(plugin, victim))));
        }
        area.slot()
                .audience()
                .message(
                        FrostbiteMessages.FROSTBITE_FREEZE
                                .replace(
                                        "%attacker%",
                                        CoreMessages.formatPlayerName(plugin, attacker))
                                .replace(
                                        "%victim%", CoreMessages.formatPlayerName(plugin, victim)));
        return true;
    }

    private void playPhoenixEffect(Player player) {
        player.playEffect(EntityEffect.TOTEM_RESURRECT);
        player.getWorld()
                .spawnParticle(
                        Particle.TOTEM_OF_UNDYING,
                        player.getLocation().add(0, 1, 0),
                        80,
                        .7,
                        1,
                        .7,
                        .1);
        player.playSound(player.getLocation(), Sound.ITEM_TOTEM_USE, 1F, 1F);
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
        victim.getWorld()
                .spawnParticle(
                        Particle.SNOWFLAKE, victim.getLocation().add(0, 1, 0), 25, .4, .7, .4, .02);
        victim.playSound(victim.getLocation(), Sound.BLOCK_GLASS_BREAK, 1, .7F);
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
