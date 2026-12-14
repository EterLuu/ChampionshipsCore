package ink.ziip.championshipscore.api.game.battlebox.runtime;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.BaseListener;
import ink.ziip.championshipscore.api.game.battlebox.model.BBWeaponKitEnum;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.BattleBoxMessages;

import lombok.Getter;
import lombok.Setter;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.projectiles.ProjectileSource;
import org.jetbrains.annotations.Nullable;

@Getter
@Setter
public class BattleBoxHandler extends BaseListener {
    private BattleBoxArea battleBoxArea;

    public BattleBoxHandler(CorePlugin championshipsCore) {
        super(championshipsCore);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerChooseWeaponKit(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (battleBoxArea.notAreaPlayer(player)) {
            return;
        }
        if (battleBoxArea.isIntroductionPhase()) {
            return;
        }

        Location location = player.getLocation();
        if (battleBoxArea.notInArea(location)) {
            return;
        }

        Block block = event.getClickedBlock();

        if (battleBoxArea.getGameStageEnum() == GameStageEnum.PREPARATION) {
            if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
                if (block != null) {
                    if (block.getType() == Material.BIRCH_WALL_SIGN) {
                        Sign sign = (Sign) block.getState();
                        String kit =
                                PlainTextComponentSerializer.plainText()
                                        .serialize(sign.getSide(Side.FRONT).line(0));
                        BBWeaponKitEnum type = getBbWeaponKitEnum(kit);
                        if (type != null) {
                            if (battleBoxArea.setPlayerWeaponKit(player, type)) {
                                player.playSound(
                                        player.getLocation(),
                                        Sound.BLOCK_NOTE_BLOCK_PLING,
                                        0.7F,
                                        1.3F);
                                player.sendMessage(
                                        BattleBoxMessages.BATTLE_BOX_KIT_CHOOSE.replace(
                                                "%kit%", type.toString()));
                                ChampionshipTeam team =
                                        plugin.getTeamManager().getTeamByPlayer(player);
                                if (team != null) {
                                    String teamNotice =
                                            ink.ziip.championshipscore.configuration.config.message
                                                    .MessageConfig.codeText(
                                                    "ux-p3.battlebox-kit-team-claim",
                                                    ink.ziip.championshipscore.presentation.text
                                                            .CoreMessages.formatPlayerName(
                                                            plugin, player),
                                                    type.toString());
                                    for (Player mate : team.getOnlinePlayers()) {
                                        if (!mate.getUniqueId().equals(player.getUniqueId())) {
                                            mate.sendMessage(
                                                    ink.ziip.championshipscore.platform.bukkit.text
                                                            .LegacyText.component(teamNotice));
                                        }
                                    }
                                }
                            } else {
                                player.playSound(
                                        player.getLocation(),
                                        Sound.BLOCK_NOTE_BLOCK_BASS,
                                        0.55F,
                                        0.75F);
                                player.sendMessage(
                                        BattleBoxMessages.BATTLE_BOX_KIT_ALREADY_CHOOSE.replace(
                                                "%kit%", type.toString()));
                            }
                        }
                    }
                }
            }
            event.setCancelled(true);
        }
    }

    @Nullable
    private static BBWeaponKitEnum getBbWeaponKitEnum(String kit) {
        BBWeaponKitEnum type = null;
        if (kit.contains(BBWeaponKitEnum.ARMOR.toString())) {
            type = BBWeaponKitEnum.ARMOR;
        }
        if (kit.contains(BBWeaponKitEnum.SPEED.toString())) {
            type = BBWeaponKitEnum.SPEED;
        }
        if (kit.contains(BBWeaponKitEnum.HEAL.toString())) {
            type = BBWeaponKitEnum.HEAL;
        }
        if (kit.contains(BBWeaponKitEnum.PULL.toString())) {
            type = BBWeaponKitEnum.PULL;
        }
        return type;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFoodLevelChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (battleBoxArea.notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (battleBoxArea.notInArea(location)) {
                return;
            }

            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamagePlayer(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof ThrownPotion) {
            Projectile projectile = (Projectile) event.getDamager();
            ProjectileSource projectileSource = projectile.getShooter();
            if (!(projectileSource instanceof Player assailant)) return;

            if (battleBoxArea.notAreaPlayer(assailant)) {
                return;
            }

            Location location = assailant.getLocation();
            if (battleBoxArea.notInArea(location)) {
                return;
            }

            ChampionshipTeam assailantChampionshipTeam =
                    plugin.getTeamManager().getTeamByPlayer(assailant);
            if (assailantChampionshipTeam != null) {
                if (assailantChampionshipTeam.equals(
                        plugin.getTeamManager().getTeamByPlayer((Player) event.getEntity()))) {
                    event.setCancelled(true);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerRegainHealth(EntityRegainHealthEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (battleBoxArea.notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (battleBoxArea.notInArea(location)) {
                return;
            }

            if (event.getRegainReason() == EntityRegainHealthEvent.RegainReason.MAGIC_REGEN
                    || event.getRegainReason() == EntityRegainHealthEvent.RegainReason.MAGIC) {
                return;
            }

            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerPlaceBlock(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (battleBoxArea.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (battleBoxArea.notInArea(location)) {
            return;
        }

        if (battleBoxArea.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }

        BattleBoxMatch match = battleBoxArea.matchOf(player);
        if (match == null || !match.isInWool(event.getBlock().getLocation().toVector())) {
            event.setCancelled(true);
            return;
        }

        player.playSound(event.getBlock().getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6F, 1.35F);
        event.getItemInHand().setAmount(64);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerBreakBlock(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (battleBoxArea.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (battleBoxArea.notInArea(location)) {
            return;
        }

        if (battleBoxArea.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }

        BattleBoxMatch match = battleBoxArea.matchOf(player);
        if (match == null || !match.isInWool(event.getBlock().getLocation().toVector())) {
            event.setCancelled(true);
        }

        event.setDropItems(false);
    }

    @Override
    public void handleRoutedPlayerMoveLow(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (battleBoxArea.notAreaPlayer(player)) {
            return;
        }
        if (battleBoxArea.isIntroductionPhase()) {
            return;
        }

        Location location = player.getLocation();
        if (battleBoxArea.notInArea(location)) {
            if (battleBoxArea.getGameStageEnum() == GameStageEnum.PREPARATION) {
                player.teleport(
                        battleBoxArea.getPreparationTeleportLocation(
                                battleBoxArea.getSpectatorSpawnLocation()));
            }
            if (battleBoxArea.getGameStageEnum() == GameStageEnum.PROGRESS) {
                if (battleBoxArea.isManagedSpectator(player)) {
                    if (location.getY() < -64) {
                        player.teleport(battleBoxArea.getSpectatorSpawnLocation());
                    }
                    return;
                }
                event.setCancelled(true);
            }
            return;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDropItem(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        if (battleBoxArea.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (battleBoxArea.notInArea(location)) {
            return;
        }

        if (battleBoxArea.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerShootBow(EntityShootBowEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (battleBoxArea.notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (battleBoxArea.notInArea(location)) {
                return;
            }

            if (battleBoxArea.getGameStageEnum() != GameStageEnum.PROGRESS) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerItemConsume(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        if (battleBoxArea.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (battleBoxArea.notInArea(location)) {
            return;
        }

        if (battleBoxArea.getGameStageEnum() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerHarvest(PlayerHarvestBlockEvent event) {
        Player player = event.getPlayer();
        if (battleBoxArea.notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (battleBoxArea.notInArea(location)) {
            return;
        }

        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDamagedByFall(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (battleBoxArea.notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (battleBoxArea.notInArea(location)) {
                return;
            }

            if (event.getCause() == EntityDamageEvent.DamageCause.FALL) event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerChangeSign(SignChangeEvent event) {
        Player player = event.getPlayer();
        if (battleBoxArea.notAreaPlayer(player)) {
            return;
        }
        Location location = player.getLocation();
        if (battleBoxArea.notInArea(location)) {
            return;
        }

        event.setCancelled(true);
    }
}
