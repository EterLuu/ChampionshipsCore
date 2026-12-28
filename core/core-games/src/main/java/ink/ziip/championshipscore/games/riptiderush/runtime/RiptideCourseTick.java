package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.RiptideRushMessages;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideDifficulty;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideRaftBlocks;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;

final class RiptideCourseTick {
    private final RiptideRushSession area;
    private final ink.ziip.championshipscore.core.player.PlayerManager playerManager;
    private final RuntimePlugin plugin;

    RiptideCourseTick(
            RiptideRushSession area,
            ink.ziip.championshipscore.core.player.PlayerManager playerManager,
            RuntimePlugin plugin) {
        this.area = area;
        this.playerManager = playerManager;
        this.plugin = plugin;
    }

    private final Random random = new Random();
    private String departureText;

    void checkFallenPlayers() {
        if (area.stage() != GameStageEnum.PROGRESS || area.geometry == null) return;
        for (UUID uuid : List.copyOf(area.participants())) {
            if (area.roundLedger.out(uuid)
                    || plugin.getGameManager().getSpectatorManager().isExcludedFromGameplay(uuid))
                continue;
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                area.eliminateBatch(List.of(uuid), EliminationCause.DISCONNECTED, false);
                continue;
            }
            Location current = player.getLocation();
            if (fallenFromRaft(player, current))
                area.eliminateBatch(List.of(uuid), EliminationCause.LEFT_BEHIND, true);
        }
    }

    private boolean fallenFromRaft(Player player, Location location) {
        return area.fallChecks
                .computeIfAbsent(player.getUniqueId(), key -> new RiptideFallCheck())
                .sample(
                        area.geometry,
                        location,
                        area.completedSteps,
                        area.slot().getGameConfig().getHorizontalPadding(),
                        area.slot().getGameConfig().getFallDistance(),
                        player.isInWater() || player.isInLava(),
                        RiptideFallCheck.deckPresent(area.geometry, location, area.completedSteps),
                        Bukkit.getCurrentTick());
    }

    void flushEliminations() {
        area.roundLedger.retainEligible(
                id -> {
                    Player player = Bukkit.getPlayer(id);
                    return player != null
                            && player.isOnline()
                            && area.isGameplayParticipant(player);
                });
        area.roundLedger.flush().forEach(area::addPlayerPoints);
    }

    void tickCourseStep() {
        if (area.stage() != GameStageEnum.PROGRESS || area.geometry == null) return;
        if (area.courseReveal != null) area.courseReveal.tick(area.completedSteps);
        // Drain accepted movement segments, with server-position sampling as a fallback.
        // Evaluate everyone before any elimination can end the round.
        area.math.resolve();
        if (area.stage() != GameStageEnum.PROGRESS) return;
        boolean waitingToDepart = area.departure.tick();
        if (waitingToDepart) {
            // Continue player checks and presentation while the raft remains stationary.
        } else if (area.passRun != null && area.passRun.active()) {
            var answers = area.passRun.tick(area.coursePlayers());
            var wrong = new ArrayList<UUID>();
            for (var answer : answers) {
                if (!answer.correct()) wrong.add(answer.player());
                else {
                    var player = Bukkit.getPlayer(answer.player());
                    if (player != null) {
                        CoreMessages.sendActionBar(
                                player, RiptideRushMessages.RIPTIDE_RUSH_MATH_CORRECT);
                        player.playSound(
                                player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.35F, 1.3F);
                    }
                }
            }
            area.eliminateBatch(wrong, EliminationCause.WRONG_ANSWER, true);
            if (area.stage() != GameStageEnum.PROGRESS) return;
            if (!area.passRun.active()) area.departure.begin();
        } else if (area.stops.active()) {
            area.stops.tick();
        } else {
            double speed = currentSpeed();
            area.movementBudget += speed / 20D;
            while (area.movementBudget >= 1D
                    && area.completedSteps < area.geometry.totalSteps()
                    && area.stage() == GameStageEnum.PROGRESS) {
                shiftRaftOneBlock();
                area.completedSteps++;
                area.advanceStage();
                if (area.stage() != GameStageEnum.PROGRESS) return;
                area.movementBudget -= 1D;
                announceMilestones();
                if (area.stops.beginReached(area.completedSteps)) break;
                if (area.passRun != null && area.passRun.beginReached(area.completedSteps)) break;
            }
        }
        if (area.stage() != GameStageEnum.PROGRESS) return;
        if (!area.stops.dodging() && area.rhythmRun != null)
            area.rhythmRun.tick(area.completedSteps, currentSpeed(), area.coursePlayers());
        for (UUID uuid : List.copyOf(area.participants())) {
            if (area.roundLedger.out(uuid)
                    || plugin.getGameManager().getSpectatorManager().isExcludedFromGameplay(uuid))
                continue;
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
                area.eliminateBatch(List.of(uuid), EliminationCause.DISCONNECTED, false);
            } else {
                if (area.completedSteps / (double) area.geometry.totalSteps() >= 0.80D)
                    player.addPotionEffect(
                            new PotionEffect(PotionEffectType.SPEED, 40, 0, false, false, true));
            }
            if (area.stage() != GameStageEnum.PROGRESS) return;
        }
        area.notices.advance();
        boolean stopped =
                area.stops.active()
                        || (area.passRun != null && area.passRun.active())
                        || area.departure.active()
                        || waitingToDepart;
        if (stopped) area.math.suspend();
        else {
            double speed = currentSpeed();
            area.math.preview(
                    area.completedSteps,
                    speed,
                    area.passRun != null && area.passRun.startsWithin(area.completedSteps, speed));
        }
        if (!area.stops.floor() && !area.stops.dodging())
            area.notices.showShields(area.slot().audience()::actionBar);
        area.stops.showDodge();
        showDeparture(waitingToDepart);
        if (!stopped && area.completedSteps >= area.geometry.totalSteps()) area.finishBout();
    }

    /** Static text needs sending once when it appears and once when it clears. */
    private void showDeparture(boolean waitingToDepart) {
        String text =
                area.departure.active()
                        ? RiptideRushMessages.RIPTIDE_RUSH_DEPARTURE_ACTIONBAR
                        : waitingToDepart ? "" : null;
        if (text != null && !text.equals(departureText)) area.slot().audience().actionBar(text);
        departureText = text;
    }

    double currentSpeed() {
        double progress =
                area.geometry == null || area.geometry.totalSteps() == 0
                        ? 0D
                        : area.completedSteps / (double) area.geometry.totalSteps();
        return area.slot().getGameConfig().speedAtProgress(progress);
    }

    private void announceMilestones() {
        double progress = area.completedSteps / (double) area.geometry.totalSteps();
        int speedStage = RiptideDifficulty.speedStage(progress);
        boolean showingQuestion = area.notices.hasQuestion() || area.stops.floor();
        if (speedStage > area.announcedSpeedStage) {
            area.announcedSpeedStage = speedStage;
            boolean titled = !area.boostAnnounced || speedStage == RiptideDifficulty.SPRINT_STAGE;
            if (showingQuestion || !titled)
                area.slot()
                        .audience()
                        .actionBar(RiptideRushMessages.RIPTIDE_RUSH_SPEED_BOOST_SUBTITLE);
        }
        if (area.completedSteps == RiptideDifficulty.shieldBreakStep(area.geometry.totalSteps())) {
            area.raftShields.clear();
            area.notices.expireTeamShields();
            for (UUID uuid : area.participants()) {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null
                        && !area.roundLedger.out(uuid)
                        && area.isGameplayParticipant(player)) {
                    player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.4F, 1F);
                }
            }
            area.slot().audience().actionBar(RiptideRushMessages.RIPTIDE_RUSH_SPEED_SHIELD_BREAK);
        }
        if (!area.boostAnnounced && speedStage >= 1) {
            area.boostAnnounced = true;
            if (!showingQuestion)
                area.slot()
                        .audience()
                        .title(
                                RiptideRushMessages.RIPTIDE_RUSH_SPEED_BOOST_TITLE,
                                RiptideRushMessages.RIPTIDE_RUSH_SPEED_BOOST_SUBTITLE);
            area.slot().audience().participantSound(Sound.BLOCK_BEACON_POWER_SELECT, 0.4F, 1.4F);
        }
        if (!area.finalSprintAnnounced && speedStage == RiptideDifficulty.SPRINT_STAGE) {
            area.finalSprintAnnounced = true;
            if (!showingQuestion)
                area.slot()
                        .audience()
                        .title(
                                RiptideRushMessages.RIPTIDE_RUSH_FINAL_SPRINT_TITLE,
                                RiptideRushMessages.RIPTIDE_RUSH_FINAL_SPRINT_SUBTITLE);
            area.slot().audience().participantSound(Sound.ENTITY_PLAYER_LEVELUP, 0.4F, 1.2F);
        }
    }

    private void shiftRaftOneBlock() {
        RiptideRaftBlocks.move(
                area.geometry, area.completedSteps, area.completedSteps + 1, trailMaterial());
    }

    private Material trailMaterial() {
        Material material = Material.matchMaterial(area.slot().getGameConfig().getTrailMaterial());
        return material != null && material.isBlock() ? material : Material.AIR;
    }

    void eliminateBatch(
            @NotNull Collection<UUID> candidates,
            @NotNull EliminationCause cause,
            boolean announce) {
        if (area.stage() != GameStageEnum.PROGRESS) return;
        List<UUID> eligible =
                candidates.stream()
                        .filter(area.participants()::contains)
                        .filter(uuid -> !area.roundLedger.out(uuid))
                        .filter(
                                uuid ->
                                        cause != EliminationCause.WRONG_FLOOR
                                                || !area.stops.protectedOnFloor(uuid))
                        .distinct()
                        .toList();
        if (area.geometry != null
                && area.completedSteps
                        < RiptideDifficulty.shieldBreakStep(area.geometry.totalSteps())
                && cause.shieldable()) {
            List<UUID> rescued = new ArrayList<>();
            for (UUID uuid : eligible) {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null && player.isOnline() && area.raftShields.remove(uuid)) {
                    boolean fallen = cause == EliminationCause.LEFT_BEHIND;
                    if (fallen
                            && !player.teleport(
                                    area.geometry.centerAt(area.completedSteps).add(0D, 1D, 0D))) {
                        area.raftShields.add(uuid);
                        continue;
                    }
                    rescued.add(uuid);
                    if (cause == EliminationCause.WRONG_FLOOR) area.stops.protectOnFloor(uuid);
                    if (fallen) {
                        player.setFallDistance(0F);
                        plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
                    }
                    area.math.recover(uuid, player.getLocation());
                    area.fallChecks.remove(uuid);
                    area.notices.announceShieldBroken(player);
                }
            }
            eligible = eligible.stream().filter(uuid -> !rescued.contains(uuid)).toList();
        }
        List<UUID> newlyEliminated = eligible;
        if (newlyEliminated.isEmpty()) return;
        area.raftShields.removeAll(newlyEliminated);
        area.roundLedger.eliminate(newlyEliminated);
        boolean sounded = false;
        for (UUID uuid : newlyEliminated) {
            area.math.forget(uuid);
            area.fallChecks.remove(uuid);
            plugin.getVisibilityManager().release(uuid, area.visibilityOwner);
            Player player = Bukkit.getPlayer(uuid);
            if (announce) {
                String playerName =
                        player == null
                                ? Objects.toString(
                                        playerManager.getPlayerName(uuid),
                                        uuid.toString().substring(0, 8))
                                : CoreMessages.formatPlayerName(plugin, player);
                area.slot()
                        .audience()
                        .message(
                                RiptideEliminationMessages.choose(cause, random)
                                        .replace("%player%", playerName)
                                        .replace("%reason%", cause.reason()));
            }
            if (player != null && !player.isDead()) {
                player.playHurtAnimation(0F);
                Location deathLoc = player.getLocation();
                if (deathLoc != null && deathLoc.getWorld() != null) {
                    deathLoc.getWorld()
                            .spawnParticle(
                                    Particle.SPLASH,
                                    deathLoc.clone().add(0, 1, 0),
                                    30,
                                    0.4,
                                    0.6,
                                    0.4,
                                    0.05);
                    deathLoc.getWorld()
                            .spawnParticle(
                                    Particle.CLOUD,
                                    deathLoc.clone().add(0, 1, 0),
                                    16,
                                    0.35,
                                    0.45,
                                    0.35,
                                    0.03);
                    // A batch falls together on one raft, so one sound covers it.
                    if (!sounded)
                        deathLoc.getWorld()
                                .playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.7F, 1.0F);
                    sounded = true;
                }
                player.sendTitle(
                        LegacyText.translateColorCodes(
                                MessageConfig.codeText("games.common.elimination.out-title")),
                        LegacyText.translateColorCodes(
                                MessageConfig.codeText("games.common.elimination.out-sub")),
                        0,
                        35,
                        10);
                area.stops.restoreInventory(player);
                plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
                area.slot()
                        .recoveryMechanic()
                        .sideline(player, SidelineReason.ELIMINATED, area.spectatorSpawn());
            }
        }
    }
}
