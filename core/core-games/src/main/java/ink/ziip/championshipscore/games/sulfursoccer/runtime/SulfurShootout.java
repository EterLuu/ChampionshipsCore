package ink.ziip.championshipscore.games.sulfursoccer.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.SulfurSoccerMessages;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.sulfursoccer.geometry.SulfurSoccerGeometry;
import ink.ziip.championshipscore.games.sulfursoccer.geometry.SulfurSoccerPenaltyLayout;
import ink.ziip.championshipscore.games.sulfursoccer.mechanics.SulfurSoccerShootout;
import ink.ziip.championshipscore.games.sulfursoccer.model.SulfurSoccerSide;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.*;

final class SulfurShootout {
    private final SulfurSoccerSession area;

    SulfurShootout(SulfurSoccerSession area) {
        this.area = area;
    }

    static void validatePenaltySpace(World world, SulfurSoccerPenaltyLayout layout) {
        for (Vector point : List.of(layout.ball(), layout.shooter(), layout.keeper())) {
            for (int y = point.getBlockY(); y <= point.getBlockY() + 1; y++)
                if (!world.getBlockAt(point.getBlockX(), y, point.getBlockZ()).isPassable())
                    throw new IllegalArgumentException(
                            MessageConfig.codeText(
                                    "games.SulfurSoccer.penalty.positions-obstructed"));
        }
        for (int slot = 0; slot < 3; slot++)
            for (Vector point : layout.paneBlocks(slot))
                if (!world.getBlockAt(point.getBlockX(), point.getBlockY(), point.getBlockZ())
                        .getType()
                        .isAir())
                    throw new IllegalArgumentException(
                            MessageConfig.codeText("games.SulfurSoccer.penalty.panes-obstructed"));
    }

    SulfurSoccerPenaltyLayout penaltyLayout() {
        return area.shootout.shootingSide() == SulfurSoccerSide.RIGHT
                ? area.leftPenalty
                : area.rightPenalty;
    }

    void beginShootout() {
        // The spawn map preserves the official player order, including the fourth keeper spawn.
        List<UUID> right =
                area.spawns.keySet().stream()
                        .filter(area.rightTeam().getMembers()::contains)
                        .toList();
        List<UUID> left =
                area.spawns.keySet().stream()
                        .filter(area.leftTeam().getMembers()::contains)
                        .toList();
        area.shootout =
                new SulfurSoccerShootout(
                        right,
                        left,
                        area.slot()
                                .getGameConfig()
                                .games()
                                .sulfurSoccer()
                                .rules()
                                .shootoutAttempts());
        if (area.stage() != GameStageEnum.PROGRESS) {
            area.startShootoutClock();
        }
        area.slot()
                .audience()
                .message(area.scoreText(SulfurSoccerMessages.SULFUR_SOCCER_SHOOTOUT_START));
        preparePenalty();
    }

    private void preparePenalty() {
        area.removeBall();
        area.penaltyBarrier.clear();
        area.keeperSlot = 1;
        for (Player player : area.players()) area.restorePlayer(player);
        SulfurSoccerPenaltyLayout layout = penaltyLayout();
        area.penaltyBarrier.select(
                Bukkit.getWorld(area.slot().getWorldName()), layout, area.keeperSlot);
        area.spawnBall(layout.ball().toLocation(Bukkit.getWorld(area.slot().getWorldName())));
        // An unstruck cube stays still throughout preparation and aiming.
        area.ball.setGravity(false);
        area.slot()
                .audience()
                .message(area.penaltyText(SulfurSoccerMessages.SULFUR_SOCCER_PENALTY_TURN));
        Player shooter = Bukkit.getPlayer(area.shootout.shooter());
        if (shooter != null && shooter.isOnline()) {
            shooter.sendTitle(
                    ink.ziip.championshipscore.platform.bukkit.text.LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.SulfurSoccer.shooter-title")),
                    ink.ziip.championshipscore.platform.bukkit.text.LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.SulfurSoccer.shooter-sub")),
                    0,
                    40,
                    10);
        }
        Player keeper = Bukkit.getPlayer(area.shootout.keeper());
        if (keeper != null && keeper.isOnline()) {
            keeper.sendTitle(
                    ink.ziip.championshipscore.platform.bukkit.text.LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.SulfurSoccer.keeper-title")),
                    ink.ziip.championshipscore.platform.bukkit.text.LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.SulfurSoccer.keeper-sub")),
                    0,
                    40,
                    10);
        }
        area.updateScore();
    }

    void tickShootout() {
        if (area.paused) {
            area.holdPausedBall();
            return;
        }
        if (area.ball == null || !area.ball.isValid() || area.ball.isDead()) {
            finishPenalty(false);
            return;
        }
        if (!area.shootout.struck()) {
            area.ball.teleport(penaltyLayout().ball().toLocation(area.ball.getWorld()));
            area.ball.setVelocity(new Vector());
            area.previousBallCenter = area.ball.getBoundingBox().getCenter();
        } else {
            area.ball.setGravity(true);
            BoundingBox bounds = area.ball.getBoundingBox();
            Vector center = bounds.getCenter();
            BoundingBox target =
                    area.shootout.shootingSide() == SulfurSoccerSide.RIGHT
                            ? area.leftGoal
                            : area.rightGoal;
            double goalEntry = SulfurSoccerGeometry.entry(target, area.previousBallCenter, center);
            double blockEntry = area.penaltyBarrier.entry(area.previousBallCenter, center, bounds);
            area.previousBallCenter = center;
            if (Double.isFinite(blockEntry) && blockEntry <= goalEntry) {
                finishPenalty(false);
                return;
            }
            if (Double.isFinite(goalEntry)) {
                finishPenalty(true);
                return;
            }
            if (area.slot().notInArea(area.ball.getLocation())) {
                finishPenalty(false);
                return;
            }
        }
        boolean wasPreparing = area.shootout.preparing();
        if (area.shootout.tick()) finishPenalty(false);
        else {
            if (wasPreparing && !area.shootout.preparing()) {
                area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_PLING, 0.85F, 1.5F);
                Player shooter = Bukkit.getPlayer(area.shootout.shooter());
                if (shooter != null && shooter.isOnline()) {
                    CoreMessages.sendActionBar(
                            shooter, MessageConfig.codeText("games.SulfurSoccer.aim-open"));
                }
                area.updateScore();
            } else if (area.ticks % 20 == 0) area.updateScore();
        }
    }

    private void finishPenalty(boolean scored) {
        String result =
                area.penaltyText(
                        scored
                                ? SulfurSoccerMessages.SULFUR_SOCCER_PENALTY_GOAL
                                : SulfurSoccerMessages.SULFUR_SOCCER_PENALTY_MISS);
        area.shootout.finishAttempt(scored);
        area.slot().audience().message(result);
        area.slot()
                .audience()
                .message(area.penaltyText(SulfurSoccerMessages.SULFUR_SOCCER_PENALTY_SCORE));
        area.slot()
                .audience()
                .title(
                        MessageConfig.codeText(
                                scored
                                        ? "games.SulfurSoccer.penalty-goal-title"
                                        : "games.SulfurSoccer.penalty-miss-title"),
                        "");
        area.slot()
                .audience()
                .participantSound(
                        scored ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS,
                        0.9F,
                        scored ? 1.25F : 0.75F);
        if (area.ball != null && area.ball.isValid() && area.ball.getWorld() != null) {
            area.ball
                    .getWorld()
                    .spawnParticle(
                            scored ? Particle.FIREWORK : Particle.SMOKE,
                            area.ball.getLocation().add(0, 0.5, 0),
                            scored ? 30 : 18,
                            0.5,
                            0.5,
                            0.5,
                            scored ? 0.12 : 0.04);
        }
        if (area.shootout.winner() != null) area.finishWithWinner(area.shootout.winner());
        else preparePenalty();
    }

    boolean selectPenaltyDirection(Player player, int slot) {
        if (!area.isShootout()
                || area.shootout.winner() != null
                || area.paused
                || slot < 0
                || slot > 2
                || !area.shootout.keeper().equals(player.getUniqueId())) return false;
        if (area.keeperSlot != slot) {
            area.keeperSlot = slot;
            area.penaltyBarrier.select(
                    Bukkit.getWorld(area.slot().getWorldName()), penaltyLayout(), slot);
            area.refreshKeeperItems(player);
            player.playSound(
                    player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7F, 0.9F + slot * 0.15F);
        }
        return true;
    }

    boolean isShootoutPreparingShooter(Player player) {
        return area.isShootout()
                && !area.paused
                && area.shootout.preparing()
                && area.shootout.shooter().equals(player.getUniqueId());
    }

    Location penaltyMoveDestination(Player player, Location from, Location to) {
        if (!area.isShootout()) return to;
        Location anchor;
        SulfurSoccerPenaltyLayout layout = penaltyLayout();
        if (area.shootout.shooter().equals(player.getUniqueId())) {
            if (to.getWorld() != null
                    && area.slot().getWorldName().equals(to.getWorld().getName())
                    && layout.allowsShooter(to)) return to;
            anchor = from.clone();
        } else {
            anchor =
                    area.shootout.keeper().equals(player.getUniqueId())
                            ? layout.keeperLocation(Bukkit.getWorld(area.slot().getWorldName()))
                            : area.spectatorSpawn();
        }
        anchor.setYaw(to.getYaw());
        anchor.setPitch(to.getPitch());
        return anchor;
    }
}
