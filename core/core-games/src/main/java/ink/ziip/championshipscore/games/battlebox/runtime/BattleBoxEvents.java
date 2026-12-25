package ink.ziip.championshipscore.games.battlebox.runtime;

import ink.ziip.championshipscore.core.config.message.BattleBoxMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.battlebox.model.BBWeaponKitEnum;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.*;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

record BattleBoxEvents(BattleBoxSession session) {
    void open(EventScope events) {
        events.on(FoodLevelChangeEvent.class, EventPriority.LOWEST, false, this::onFoodLevelChange);
        events.on(
                EntityDamageByEntityEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerDamagePlayer);
        events.on(
                EntityRegainHealthEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerRegainHealth);
        events.on(
                BlockPlaceEvent.class,
                EventPriority.LOWEST,
                false,
                event -> protectArena(event, event.getPlayer()));
        events.on(
                BlockBreakEvent.class,
                EventPriority.LOWEST,
                false,
                event -> protectArena(event, event.getPlayer()));
        events.onMove(EventPriority.LOW, this::move);
        events.on(PlayerDropItemEvent.class, EventPriority.LOWEST, false, this::onPlayerDropItem);
        events.on(EntityShootBowEvent.class, EventPriority.LOWEST, false, this::onPlayerShootBow);
        events.on(
                PlayerItemConsumeEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerItemConsume);
        events.on(
                PlayerHarvestBlockEvent.class, EventPriority.LOWEST, false, this::onPlayerHarvest);
        events.on(
                EntityDamageEvent.class, EventPriority.LOWEST, false, this::onPlayerDamagedByFall);
        events.on(SignChangeEvent.class, EventPriority.LOWEST, false, this::onPlayerChangeSign);
    }

    void progress(EventScope events) {
        events.on(
                EntityDamageByEntityEvent.class,
                EventPriority.MONITOR,
                true,
                event -> {
                    if (event.isCancelled()
                            || event.getFinalDamage() <= 0
                            || !(event.getEntity() instanceof Player victim)) return;
                    if (event.getDamageSource().getCausingEntity() instanceof Player enemy)
                        session.enemyHit(victim, enemy);
                });

        events.on(BlockPlaceEvent.class, EventPriority.LOWEST, false, this::onPlayerPlaceBlock);
        events.on(
                BlockPlaceEvent.class,
                EventPriority.MONITOR,
                true,
                event -> {
                    if (event.canBuild())
                        session.woolPlaced(event.getPlayer(), event.getBlockPlaced());
                });
        events.on(BlockBreakEvent.class, EventPriority.LOWEST, false, this::onPlayerBreakBlock);
    }

    private void protectArena(Cancellable event, Player player) {
        if (session.stage() != GameStageEnum.PROGRESS
                && session.isGameplayParticipant(player)
                && session.inside(player.getLocation())) event.setCancelled(true);
    }

    void preparation(EventScope events) {
        events.on(
                PlayerInteractEvent.class,
                EventPriority.LOWEST,
                false,
                this::onPlayerChooseWeaponKit);
    }

    private void onPlayerChooseWeaponKit(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!session.isGameplayParticipant(player)
                || session.slot().notInArea(player.getLocation())) return;
        event.setCancelled(true);
        var block = event.getClickedBlock();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK
                || block == null
                || block.getType() != Material.BIRCH_WALL_SIGN
                || !(block.getState() instanceof Sign sign)) return;
        String kit =
                PlainTextComponentSerializer.plainText()
                        .serialize(sign.getSide(Side.FRONT).line(0));
        var type = getBbWeaponKitEnum(kit);
        if (type == null) return;
        if (!session.setPlayerWeaponKit(player, type)) {
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, .18f, 1.05f);
            player.sendMessage(
                    BattleBoxMessages.BATTLE_BOX_KIT_ALREADY_CHOOSE.replace(
                            "%kit%", type.toString()));
            return;
        }
        CoreMessages.pushToast(
                player,
                "kit",
                CoreMessages.pill(
                        "games.BattleBox.kit-confirmed",
                        Map.of("kit", LegacyText.component(type.toString()))));
        player.playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, .24f, 1.15f);
        var plugin = session.slot().plugin();
        var team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return;
        var notice =
                LegacyText.component(
                        MessageConfig.codeText(
                                "games.BattleBox.kit-team-claim",
                                CoreMessages.formatPlayerName(plugin, player),
                                type.toString()));
        for (Player mate : team.getOnlinePlayers())
            if (!mate.getUniqueId().equals(player.getUniqueId())) mate.sendMessage(notice);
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

    private void onFoodLevelChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            event.setCancelled(true);
        }
    }

    private void onPlayerDamagePlayer(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof ThrownPotion potion)
                || !(potion.getShooter() instanceof Player assailant)
                || !(event.getEntity() instanceof Player target)
                || !session.isGameplayParticipant(assailant)
                || !session.inside(assailant.getLocation())) return;
        var teams = session.slot().plugin().getTeamManager();
        var team = teams.getTeamByPlayer(assailant);
        if (team != null && team.equals(teams.getTeamByPlayer(target))) event.setCancelled(true);
    }

    private void onPlayerRegainHealth(EntityRegainHealthEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            if (event.getRegainReason() == EntityRegainHealthEvent.RegainReason.MAGIC_REGEN
                    || event.getRegainReason() == EntityRegainHealthEvent.RegainReason.MAGIC) {
                return;
            }

            event.setCancelled(true);
        }
    }

    private void onPlayerPlaceBlock(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (!session.isGameplayParticipant(player) || !session.inside(player.getLocation())) return;
        BattleBoxMatch match = session.matchOf(player);
        if (match == null
                || match.isFinished()
                || !match.isInWool(event.getBlock().getLocation().toVector())) {
            event.setCancelled(true);
            return;
        }

        event.getItemInHand().setAmount(64);
    }

    private void onPlayerBreakBlock(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (!session.isGameplayParticipant(player) || !session.inside(player.getLocation())) return;
        BattleBoxMatch match = session.matchOf(player);
        if (match == null
                || match.isFinished()
                || !match.isInWool(event.getBlock().getLocation().toVector())) {
            event.setCancelled(true);
        }

        event.setDropItems(false);
    }

    private void move(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }
        if (session.slot().isIntroductionPhase()) {
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            if (session.stage() == GameStageEnum.PREPARATION) {
                player.teleport(
                        session.slot().getPreparationTeleportLocation(session.spectatorSpawn()));
            }
            if (session.stage() == GameStageEnum.PROGRESS) {
                if (session.slot().isManagedSpectator(player)) {
                    if (location.getY() < -64) {
                        player.teleport(session.spectatorSpawn());
                    }
                    return;
                }
                // Cancelling a move with an invalid origin traps the player below the map.
                if (event.getFrom().getY() < player.getWorld().getMinHeight()
                        && session.isGameplayParticipant(player)) {
                    var match = session.matchOf(player);
                    if (match != null && !match.isFinished()) {
                        player.setFallDistance(0);
                        event.setTo(
                                match.getRight().getMembers().contains(player.getUniqueId())
                                        ? match.getRightSpawn()
                                        : match.getLeftSpawn());
                    }
                } else event.setCancelled(true);
            }
            return;
        }
    }

    private void onPlayerDropItem(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        if (session.stage() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }
    }

    private void onPlayerShootBow(EntityShootBowEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            if (session.stage() != GameStageEnum.PROGRESS) {
                event.setCancelled(true);
                return;
            }
        }
    }

    private void onPlayerItemConsume(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        if (session.stage() != GameStageEnum.PROGRESS) {
            event.setCancelled(true);
            return;
        }
    }

    private void onPlayerHarvest(PlayerHarvestBlockEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }

        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        event.setCancelled(true);
    }

    private void onPlayerDamagedByFall(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            if (session.slot().notAreaPlayer(player)) {
                return;
            }

            Location location = player.getLocation();
            if (session.slot().notInArea(location)) {
                return;
            }

            if (event.getCause() == EntityDamageEvent.DamageCause.FALL) event.setCancelled(true);
        }
    }

    private void onPlayerChangeSign(SignChangeEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) {
            return;
        }
        Location location = player.getLocation();
        if (session.slot().notInArea(location)) {
            return;
        }

        event.setCancelled(true);
    }
}
