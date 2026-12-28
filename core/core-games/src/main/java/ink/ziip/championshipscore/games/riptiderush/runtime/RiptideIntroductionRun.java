package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.RiptideRushMessages;
import ink.ziip.championshipscore.core.game.instance.RoundTasks;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGeometry;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseReveal;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideDifficulty;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideColorFloorInventory;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideColorFloorPlatform;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideColorFloorRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideDodgeEntities;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideDodgeRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideMathRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideQuestionDisplay;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideRaftBlocks;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideRhythmRun;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** No-score guided lesson, reusing real raft movement, fall, color and dodge implementations. */
final class RiptideIntroductionRun implements AutoCloseable {
    private final RuntimePlugin plugin;
    private final RiptideRushSession area;
    private final RiptideIntroductionSession arena;
    private final RiptideCourseGeometry geometry;
    private final Set<UUID> shields = new HashSet<>();
    private final Map<UUID, Integer> connections = new HashMap<>();
    private final Map<UUID, Integer> rescueUntil = new HashMap<>();
    private final Map<UUID, RiptideFallCheck> falls = new HashMap<>();
    private final Map<UUID, RiptideColorFloorInventory> floorInventories = new HashMap<>();
    private final Map<UUID, Integer> shieldNoticeUntil = new HashMap<>();
    private int shieldExpiryNoticeUntil;
    private final RiptideDeparture departure = new RiptideDeparture();
    private RiptideIntroductionLesson.Stage stage;
    private RoundTasks.Handle task;
    private int tick;
    private int step;
    private boolean closed;
    private final RiptideFloorBar floorBar = new RiptideFloorBar();
    private RiptideColorFloorRun colors;
    private RiptideColorFloorPlatform platform;
    private TextDisplay targetDisplay;
    private RiptideDodgeRun dodge;
    private RiptideDodgeEntities mobs;
    private RiptideCourseReveal reveal;
    private RiptideRhythmRun rhythm;
    private final Map<UUID, RiptideMathRun> mathRuns = new HashMap<>();
    private final List<RiptideMathRun.Gate> mathGates;
    private int speedStage;

    /** The guide sign riding ahead of the raft; it always names the current stage and its tip. */
    private TextDisplay coach;

    RiptideIntroductionRun(
            RuntimePlugin plugin,
            RiptideRushSession area,
            RiptideIntroductionSession arena,
            RiptideCourseGeometry geometry) {
        this.plugin = plugin;
        this.area = area;
        this.arena = arena;
        this.geometry = geometry;
        shields.addAll(area.participants());
        mathGates =
                RiptideMathRun.gates(geometry, RiptideIntroductionLesson.plan().levels(), 10, 20);
    }

    void start(RoundTasks tasks) {
        reveal =
                new RiptideCourseReveal(
                        area.slot().getGameConfig(),
                        geometry,
                        RiptideIntroductionLesson.plan().levels());
        rhythm = new RiptideRhythmRun(geometry, RiptideIntroductionLesson.plan().levels());
        coach =
                world().spawn(
                                coachLocation(),
                                TextDisplay.class,
                                display -> {
                                    MessageConfig.worldTextStyle(
                                                    ink.ziip.championshipscore.core.presentation
                                                            .display.WorldTextStyles.Profile
                                                            .RIPTIDE_INSTRUCTION)
                                            .apply(display);
                                    display.setTeleportDuration(3);
                                    display.setPersistent(false);
                                    display.addScoreboardTag(RiptideIntroductionSession.TAG);
                                });
        task =
                tasks.repeat(
                        GameStageEnum.PREPARATION,
                        1L,
                        1L,
                        () -> {
                            if (!current()) {
                                close();
                                return;
                            }
                            try {
                                advance();
                            } catch (RuntimeException error) {
                                plugin.getLogger()
                                        .log(
                                                Level.SEVERE,
                                                MessageConfig.logText(
                                                        "logs.games.RiptideRush.introduction.run-failed"),
                                                error);
                                area.abortAndReset();
                            }
                        });
    }

    private boolean current() {
        return !closed
                && plugin.isLoaded()
                && arena.ownedBy(area)
                && area.slot().isIntroductionPhase()
                && area.stage() == GameStageEnum.PREPARATION;
    }

    private boolean admitted(Player player) {
        return current()
                && player.isOnline()
                && Bukkit.getPlayer(player.getUniqueId()) == player
                && area.isGameplayParticipant(player)
                && plugin.getGameManager().getBasePlayerArea(player.getUniqueId()) == area.slot();
    }

    private List<Player> participants() {
        List<Player> players = new ArrayList<>();
        for (UUID uuid : area.participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !admitted(player)) {
                connections.remove(uuid);
                falls.remove(uuid);
                mathRuns.remove(uuid);
                continue;
            }
            if (!Integer.valueOf(player.getEntityId()).equals(connections.get(uuid))) {
                area.prepareIntroductionParticipant(player);
                if (!teleport(player, respawn()) || !admitted(player)) continue;
                connections.put(uuid, player.getEntityId());
                player.setGameMode(GameMode.ADVENTURE);
                player.setFlying(false);
                player.setAllowFlight(false);
                player.setFireTicks(0);
                player.setFoodLevel(20);
                player.getInventory().clear();
                for (var effect : player.getActivePotionEffects())
                    player.removePotionEffect(effect.getType());
                area.disguise(player);

                var run = new RiptideMathRun(geometry, mathGates, player.getLocation());
                run.followCourse(player.getLocation());
                mathRuns.put(uuid, run);
                if (colors != null) showFloorItem(player);
                if (speedStage == RiptideDifficulty.SPRINT_STAGE) grantSprint(player);
            }
            players.add(player);
        }
        return players;
    }

    private void advance() {
        departure.tick();
        int nextStep = RiptideIntroductionLesson.stepAt(tick);
        boolean moved = nextStep != step;
        if (moved) {
            RiptideRaftBlocks.move(geometry, step, nextStep, Material.AIR);
            step = nextStep;
            if (coach != null && coach.isValid()) coach.teleport(coachLocation());
        }
        reveal.tick(step);
        var nextStage = RiptideIntroductionLesson.stageAt(tick);
        if (nextStage != stage) {
            stopColors();
            stopDodge();
            stage = nextStage;
            String key = stage.name().toLowerCase(java.util.Locale.ROOT);
            area.slot().audience().message(text(key));
            showCoach();
            // Mechanic stages bring their own titles; the others get a stage card.
            if (stage == RiptideIntroductionLesson.Stage.WELCOME
                    || stage == RiptideIntroductionLesson.Stage.FOLLOW
                    || stage == RiptideIntroductionLesson.Stage.PASS
                    || stage == RiptideIntroductionLesson.Stage.FINISH)
                area.slot()
                        .audience()
                        .title(
                                "<highlight><bold>" + text("stage." + key + ".name"),
                                "<primary>" + text("stage." + key + ".tip"));
            if (stage == RiptideIntroductionLesson.Stage.FOLLOW)
                area.slot().audience().participantSound(Sound.BLOCK_BELL_USE, 1F, 1.2F);
            if (stage == RiptideIntroductionLesson.Stage.FINISH)
                area.slot().audience().participantSound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1F, 1F);
            if (stage == RiptideIntroductionLesson.Stage.COLOR) startColors();
            if (stage == RiptideIntroductionLesson.Stage.DODGE) {
                dodge =
                        new RiptideDodgeRun(
                                "ZOMBIE",
                                RiptideIntroductionLesson.SEED,
                                geometry.raftWidth(),
                                geometry.raftLength(),
                                RiptideDifficulty.stage(step, geometry.totalSteps()));
                mobs = new RiptideDodgeEntities(geometry, step);
                area.slot().audience().title(RiptidePresentation.dodgeTitle(dodge), "");
            }
        }
        var players = participants();
        if (moved) announceMilestones(players);
        rhythm.tick(step, RiptideIntroductionLesson.speedAt(step), players);
        for (Player player : players) {
            UUID uuid = player.getUniqueId();
            Location feet = player.getLocation();
            if (falls.computeIfAbsent(uuid, unused -> new RiptideFallCheck())
                    .sample(
                            geometry,
                            feet,
                            step,
                            .65,
                            6,
                            player.isInWater(),
                            RiptideFallCheck.deckPresent(geometry, feet, step),
                            tick)) rescue(player, "fall");
        }
        tickMath(players);
        tickColors(players);
        tickDodge(players);
        refreshPresentation(players);
        if (stage == RiptideIntroductionLesson.Stage.WELCOME && tick % 20 == 0) {
            int seconds = RiptideIntroductionLesson.departureCountdown(tick);
            area.slot().audience().actionBar(text("departure", seconds));
            if (seconds <= 3)
                area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_HAT, 1F, 1.2F);
        }
        tick++;
    }

    private void startColors() {
        colors =
                new RiptideColorFloorRun(
                        geometry.raftWidth(),
                        geometry.raftLength(),
                        RiptideIntroductionLesson.COLOR_ROUNDS,
                        new Random(RiptideIntroductionLesson.SEED),
                        RiptideColorFloorRun.Theme.TERRACOTTA,
                        List.of(),
                        RiptideDifficulty.floorMaterials(step, geometry.totalSteps()));
        platform = new RiptideColorFloorPlatform(geometry, step);
        platform.paint(colors.floor());
        targetDisplay =
                geometry.centerAt(step)
                        .getWorld()
                        .spawn(
                                geometry.centerAt(step).add(0, 1.45, 6),
                                TextDisplay.class,
                                display -> {
                                    MessageConfig.worldTextStyle(
                                                    ink.ziip.championshipscore.core.presentation
                                                            .display.WorldTextStyles.Profile
                                                            .RIPTIDE_COLOR_TARGET)
                                            .apply(display);
                                    display.setPersistent(false);
                                });
        showColor();
    }

    private void showColor() {
        for (Player player : participants()) showFloorItem(player);
        targetDisplay.text(
                LegacyText.component(text("color-prompt"))
                        .append(
                                ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates
                                        .render(
                                                MessageConfig.codeText(
                                                        "games.RiptideRush.introduction.color-target"),
                                                Map.of(
                                                        "%block%",
                                                        Component.translatable(
                                                                colors.target()
                                                                        .translationKey())))));
        area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_PLING, .8F, 1.4F);
    }

    private void showFloorItem(Player player) {
        if (!admitted(player) || colors == null) return;
        floorInventories.computeIfAbsent(
                player.getUniqueId(),
                ignored -> RiptideColorFloorInventory.capture(player.getInventory()));
        RiptideColorFloorInventory.show(player.getInventory(), colors);
    }

    private void tickMath(List<Player> players) {
        for (Player player : players) {
            if (!admitted(player)) continue;
            var run = mathRuns.get(player.getUniqueId());
            if (run == null) continue;
            for (var answer : run.sample(player.getLocation())) {
                if (answer.result() != RiptideMathRun.Result.CORRECT)
                    rescue(player, "wrong-answer");
                else player.sendMessage(LegacyText.component(text("correct-answer")));
            }
            var preview =
                    run.preview(
                            player.getLocation(),
                            step,
                            RiptideIntroductionLesson.speedAt(step),
                            18,
                            tick,
                            colors != null || dodge != null || departure.active());
            if (preview != null && tick % 5 == 0) {
                var display = RiptideQuestionDisplay.of(preview.question(), preview.level());
                player.sendTitle(display.title(), display.subtitle(), 0, 6, 0);
            }
        }
    }

    private void announceMilestones(List<Player> players) {
        if (step == RiptideDifficulty.shieldBreakStep(geometry.totalSteps())) {
            shields.clear();
            shieldExpiryNoticeUntil = tick + 40;
            area.slot().audience().message(text("shield-expired"));
            for (Player player : players)
                if (admitted(player))
                    player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, .4F, 1F);
        }
        int next = RiptideDifficulty.speedStage(step / (double) geometry.totalSteps());
        if (next <= speedStage) return;
        speedStage = next;
        area.slot().audience().actionBar(RiptideRushMessages.RIPTIDE_RUSH_SPEED_BOOST_SUBTITLE);
        if (next == RiptideDifficulty.SPRINT_STAGE) {
            for (Player player : players) if (admitted(player)) grantSprint(player);
            area.slot()
                    .audience()
                    .title(
                            RiptideRushMessages.RIPTIDE_RUSH_FINAL_SPRINT_TITLE,
                            RiptideRushMessages.RIPTIDE_RUSH_FINAL_SPRINT_SUBTITLE);
        }
        area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_PLING, 1F, 1.4F);
    }

    private void grantSprint(Player player) {
        player.addPotionEffect(
                new org.bukkit.potion.PotionEffect(
                        org.bukkit.potion.PotionEffectType.SPEED,
                        Math.max(1, RiptideIntroductionLesson.DURATION_TICKS - tick),
                        0,
                        false,
                        false));
    }

    private void tickColors(List<Player> players) {
        if (colors == null) return;
        if (!colors.tick()) {
            if (!colors.preparing()
                    && colors.remainingTicks() <= 60
                    && colors.remainingTicks() % 20 == 0)
                area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_HAT, .7F, 1.2F);
            return;
        }
        for (Player player : players) {
            if (!admitted(player)) continue;
            if (!colors.matches(player.getLocation(), geometry, step))
                rescue(player, "wrong-color");
        }
        if (colors.advance()) {
            platform.paint(colors.floor());
            showColor();
        } else {
            stopColors();
            departure.begin();
            area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_PLING, .8F, 1.4F);
        }
    }

    private void tickDodge(List<Player> players) {
        if (dodge == null) return;
        List<BoundingBox> hits = mobs.tick(dodge);
        for (Player player : players)
            if (admitted(player)
                    && hits.stream().anyMatch(box -> box.overlaps(player.getBoundingBox())))
                rescue(player, "hit");
        if (dodge.complete()) {
            stopDodge();
            departure.begin();
        }
    }

    private void rescue(Player player, String reason) {
        UUID uuid = player.getUniqueId();
        if (!admitted(player) || rescueUntil.getOrDefault(uuid, 0) > tick) return;
        rescueUntil.put(uuid, tick + 40);
        falls.remove(uuid);
        boolean shield = shields.remove(uuid);
        player.sendMessage(LegacyText.component(text(reason)));
        if (shield) {
            shieldNoticeUntil.put(uuid, tick + 40);
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, .4F, 1F);
            player.sendActionBar(
                    LegacyText.component(RiptideRushMessages.RIPTIDE_RUSH_SHIELD_BROKEN));
        } else CoreMessages.sendActionBar(player, LegacyText.component(text("retry")));
        teleport(player, respawn());
        var math = mathRuns.get(uuid);
        if (math != null) math.recoverAt(player.getLocation());
    }

    Location respawn() {
        Location center = geometry.centerAt(step);
        // Rescue onto a real deck cell, avoiding wall blocks and finding the current target floor.
        Location best = null;
        double distance = Double.MAX_VALUE;
        for (int f = -geometry.halfLength(); f <= geometry.halfLength(); f++) {
            for (int x = -geometry.halfWidth(); x <= geometry.halfWidth(); x++) {
                Location at = geometry.centerAt(step + f).add(x, 0, 0);
                if (!at.getBlock().isPassable() || !at.clone().add(0, 1, 0).getBlock().isPassable())
                    continue;
                if ((colors == null || colors.matches(at, geometry, step))
                        && at.distanceSquared(center) < distance) {
                    best = at;
                    distance = at.distanceSquared(center);
                }
            }
        }
        return best == null ? center : best;
    }

    private boolean teleport(Player player, Location location) {
        if (!admitted(player)) return false;
        plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
        player.setFallDistance(0F);
        return player.teleport(location);
    }

    void disconnected(UUID uuid) {
        floorBar.remove(uuid);
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) restoreFloorInventory(player);
        connections.remove(uuid);
        falls.remove(uuid);
        mathRuns.remove(uuid);
        rescueUntil.remove(uuid);
    }

    private void stopColors() {
        if (targetDisplay != null && targetDisplay.isValid()) targetDisplay.remove();
        targetDisplay = null;
        if (platform != null) platform.restore();
        platform = null;
        floorBar.close();
        colors = null;
        for (UUID uuid : List.copyOf(floorInventories.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) restoreFloorInventory(player);
        }
        floorInventories.clear();
    }

    boolean isColorFloorParticipant(Player player) {
        return colors != null && admitted(player);
    }

    private void restoreFloorInventory(Player player) {
        RiptideColorFloorInventory saved = floorInventories.remove(player.getUniqueId());
        if (saved != null
                && area.isGameplayParticipant(player)
                && Integer.valueOf(player.getEntityId())
                        .equals(connections.get(player.getUniqueId()))
                && plugin.getGameManager().getBasePlayerArea(player.getUniqueId()) == area.slot()) {
            player.closeInventory();
            saved.restore(player.getInventory());
            player.resetTitle();
            player.sendActionBar(Component.empty());
        }
    }

    private void refreshPresentation(List<Player> players) {
        if (colors != null && (colors.preparing() || colors.remainingTicks() % 5 == 0)) {
            RiptidePresentation.Floor display = RiptidePresentation.floor(colors);
            var viewers =
                    new java.util.ArrayList<>(players.stream().filter(this::admitted).toList());
            viewers.addAll(area.slot().getOnlineSpectators());
            floorBar.update(display, viewers);
            for (Player player : players)
                if (admitted(player)) {
                    player.showTitle(display.title());
                    CoreMessages.sendObjectiveCue(
                            player,
                            RiptidePresentation.floorActionbar(
                                    display.actionbar(),
                                    shieldExpiryNoticeUntil > tick,
                                    shieldNoticeUntil.getOrDefault(player.getUniqueId(), 0)
                                            > tick));
                }
            for (Player player : area.slot().getOnlineSpectators()) {
                player.showTitle(display.title());
                CoreMessages.sendObjectiveCue(player, display.actionbar());
            }
        } else if (colors == null) {
            if (shieldExpiryNoticeUntil > tick)
                area.slot()
                        .audience()
                        .actionBar(RiptideRushMessages.RIPTIDE_RUSH_SPEED_SHIELD_BREAK);
            else
                for (Player player : players)
                    if (shieldNoticeUntil.getOrDefault(player.getUniqueId(), 0) > tick)
                        player.sendActionBar(
                                LegacyText.component(
                                        RiptideRushMessages.RIPTIDE_RUSH_SHIELD_BROKEN));
        }
        if (dodge != null)
            area.slot()
                    .audience()
                    .actionBar(
                            RiptidePresentation.dodgeActionbar(
                                    RiptideDodgeRun.DURATION_TICKS - dodge.tickNumber()));
        if (departure.active())
            area.slot().audience().actionBar(RiptideRushMessages.RIPTIDE_RUSH_DEPARTURE_ACTIONBAR);
    }

    private Location coachLocation() {
        return geometry.centerAt(step + 6).add(0, 6.2, 0);
    }

    private void showCoach() {
        if (coach == null || !coach.isValid()) return;
        var stages = RiptideIntroductionLesson.Stage.values();
        String key = stage.name().toLowerCase(java.util.Locale.ROOT);
        coach.text(
                LegacyText.component(
                        text(
                                "coach",
                                text("stage." + key + ".name"),
                                stage.ordinal() + 1,
                                stages.length,
                                text("stage." + key + ".tip"))));
    }

    private org.bukkit.World world() {
        return geometry.centerAt(0).getWorld();
    }

    private void stopDodge() {
        if (mobs != null) mobs.clear();
        mobs = null;
        dodge = null;
    }

    private static final String MESSAGE_PREFIX = "games.RiptideRush.introduction.";

    /** Lesson texts live under {@code games.RiptideRush.introduction}. */
    static String text(String key, Object... args) {
        return MessageConfig.codeText(MESSAGE_PREFIX + key, args);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (task != null) task.cancel();
        task = null;
        stopColors();
        stopDodge();
        if (rhythm != null) rhythm.close();
        rhythm = null;
        if (reveal != null) reveal.close();
        reveal = null;
        departure.clear();
        if (coach != null && coach.isValid()) coach.remove();
        coach = null;
        if (arena.ownedBy(area)) {
            RiptideRaftBlocks.move(geometry, step, 0, Material.AIR);
            arena.release(area);
        }
        for (UUID uuid : connections.keySet()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null
                    && Integer.valueOf(player.getEntityId()).equals(connections.get(uuid))
                    && area.isGameplayParticipant(player)
                    && plugin.getGameManager().getBasePlayerArea(uuid) == area.slot()) {
                player.removePotionEffect(org.bukkit.potion.PotionEffectType.SPEED);
                player.resetTitle();
                player.sendActionBar(Component.empty());
            }
        }
        mathRuns.clear();
        connections.clear();
        falls.clear();
        rescueUntil.clear();
        shields.clear();
    }
}
