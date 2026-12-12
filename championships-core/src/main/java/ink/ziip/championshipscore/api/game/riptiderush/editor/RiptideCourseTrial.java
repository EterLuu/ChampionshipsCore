package ink.ziip.championshipscore.api.game.riptiderush.editor;

import ink.ziip.championshipscore.api.game.area.prepare.PrepareSession;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.api.game.instance.PlayerEffectSnapshot;
import ink.ziip.championshipscore.api.game.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.api.game.riptiderush.course.RiptideCourseGeometry;
import ink.ziip.championshipscore.api.game.riptiderush.course.RiptideCoursePlan;
import ink.ziip.championshipscore.api.game.riptiderush.course.RiptideCoursePlanner;
import ink.ziip.championshipscore.api.game.riptiderush.course.RiptideCourseReveal;
import ink.ziip.championshipscore.api.game.riptiderush.course.RiptideDifficulty;
import ink.ziip.championshipscore.api.game.riptiderush.course.RiptideLevelType;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideColorFloorInventory;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideColorFloorPlatform;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideColorFloorRun;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideDodgeEntities;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideDodgeRun;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideMathRun;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptidePassRun;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideQuestionDisplay;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideRaftBlocks;
import ink.ziip.championshipscore.api.game.riptiderush.mechanics.RiptideRhythmRun;
import ink.ziip.championshipscore.api.game.riptiderush.runtime.RiptideDeparture;
import ink.ziip.championshipscore.api.game.riptiderush.runtime.RiptideFallCheck;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.RiptideRushMessages;
import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.*;

/**
 * An isolated editor run: same raft, math crossing and floor mechanics, with no score/event
 * participation.
 */
public final class RiptideCourseTrial implements Listener {
    private static final Map<UUID, RiptideCourseTrial> ACTIVE = new HashMap<>();
    private final PrepareSessionManager manager;
    private final PrepareSession session;
    private final Player player;
    private final RiptideRushConfig config;
    private final RiptideCourseGeometry geometry;
    private final List<RiptideCoursePlan.Level> floors;
    private final List<RiptideCoursePlan.Level> dodges;
    private RiptideMathRun math;
    private final RiptidePassRun passRun;
    private final RiptideRhythmRun rhythmRun;
    private RiptideCourseReveal courseReveal;
    private final List<RiptideMathRun.Answer> answers = new ArrayList<>();
    private final Location returnTo;
    private final GameMode oldMode;
    private final boolean oldFlight;
    private final boolean oldFlying;
    private final RiptideColorFloorInventory inventory;
    private final PlayerEffectSnapshot oldEffects;
    private final int end;
    private int step;
    private int elapsed;
    private final RiptideFallCheck fallCheck = new RiptideFallCheck();
    private final RiptideDeparture departure = new RiptideDeparture();
    private int countdown = 60;
    private int floorIndex;
    private int dodgeIndex;
    private int dodgeTicks;
    private RiptideDodgeRun dodgeRun;
    private RiptideDodgeEntities dodgeEntities;
    private double budget;
    private RiptideColorFloorRun floor;
    private RiptideColorFloorPlatform platform;
    private BukkitTask task;
    private boolean stopped;
    private final Runnable onComplete;

    private RiptideCourseTrial(
            PrepareSessionManager manager,
            Player player,
            PrepareSession session,
            RiptideCoursePlan plan,
            RiptideCoursePlan.Level only,
            Runnable onComplete) {
        this.onComplete = onComplete;
        this.manager = manager;
        this.player = player;
        this.session = session;
        config = (RiptideRushConfig) session.getTarget().config();
        geometry = config.resolveGeometry(plan);
        returnTo = player.getLocation().clone();
        oldMode = player.getGameMode();
        oldFlight = player.getAllowFlight();
        oldFlying = player.isFlying();
        inventory = RiptideColorFloorInventory.capture(player.getInventory());
        oldEffects = new PlayerEffectSnapshot(player);
        var levels = plan.trialLevels(only);
        passRun = new RiptidePassRun(geometry, levels, config);
        rhythmRun = new RiptideRhythmRun(geometry, levels);
        step = only == null ? 0 : Math.max(0, levels.getFirst().step() - 24);
        end =
                only == null
                        ? geometry.totalSteps()
                        : Math.min(
                                geometry.totalSteps(),
                                levels.getLast().step() + geometry.halfLength() + 8);
        floors = levels.stream().filter(RiptideCoursePlan.Level::colorFloor).toList();
        dodges = levels.stream().filter(level -> level.type() == RiptideLevelType.DODGE).toList();
    }

    private void enter(List<RiptideCoursePlan.Level> levels) {
        RiptideRaftBlocks.move(geometry, 0, step, trail());
        player.closeInventory();
        player.setGameMode(GameMode.ADVENTURE);
        player.setAllowFlight(false);
        for (var effect : List.copyOf(player.getActivePotionEffects()))
            player.removePotionEffect(effect.getType());
        player.getInventory()
                .setStorageContents(
                        new ItemStack[player.getInventory().getStorageContents().length]);
        player.getInventory().setItemInOffHand(null);
        player.teleport(geometry.centerAt(step));
        math =
                new RiptideMathRun(
                        geometry,
                        RiptideMathRun.gates(
                                geometry,
                                levels,
                                config.getMinimumOperand(),
                                config.getMaximumOperand()),
                        player.getLocation());
        courseReveal = new RiptideCourseReveal(config, geometry, levels);
    }

    public static boolean isActive(String worldName) {
        return ACTIVE.values().stream()
                .anyMatch(t -> t.session.getTarget().worldName().equals(worldName));
    }

    public static void start(
            PrepareSessionManager manager,
            Player player,
            PrepareSession session,
            RiptideCoursePlan plan,
            RiptideCoursePlan.Level only) {
        start(manager, player, session, plan, only, () -> {});
    }

    public static void start(
            PrepareSessionManager manager,
            Player player,
            PrepareSession session,
            RiptideCoursePlan plan,
            RiptideCoursePlan.Level only,
            Runnable onComplete) {
        if (ACTIVE.containsKey(player.getUniqueId())
                || isActive(session.getTarget().worldName())
                || !player.hasPermission("cc.admin")
                || !manager.currentConnection(player, session)) return;
        var trial = new RiptideCourseTrial(manager, player, session, plan, only, onComplete);
        ACTIVE.put(player.getUniqueId(), trial);
        try {
            trial.enter(plan.trialLevels(only));
            Bukkit.getPluginManager().registerEvents(trial, session.getPlugin());
            trial.task =
                    Bukkit.getScheduler()
                            .runTaskTimer(
                                    session.getPlugin(),
                                    () -> {
                                        try {
                                            trial.tick();
                                        } catch (RuntimeException error) {
                                            session.getPlugin()
                                                    .getLogger()
                                                    .log(
                                                            java.util.logging.Level.SEVERE,
                                                            MessageConfig.codeText(
                                                                    "riptide-course-trial.start-1"),
                                                            error);
                                            trial.finish(
                                                    RiptideRushMessages.RIPTIDE_RUSH_TRIAL_ABORTED
                                                            .replace(
                                                                    "%reason%",
                                                                    String.valueOf(
                                                                            error.getMessage())));
                                        }
                                    },
                                    1L,
                                    1L);
            CoreMessages.sendAdminInfo(player, RiptideRushMessages.RIPTIDE_RUSH_TRIAL_START);
        } catch (RuntimeException failure) {
            try {
                trial.finish(null);
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    public static void stop(Player player) {
        var trial = ACTIVE.get(player.getUniqueId());
        if (trial != null && player == trial.player)
            trial.finish(RiptideRushMessages.RIPTIDE_RUSH_TRIAL_EXIT);
    }

    public static void stopAll() {
        for (var trial : List.copyOf(ACTIVE.values()))
            trial.finish(RiptideRushMessages.RIPTIDE_RUSH_TRIAL_FINISHED);
    }

    private void tick() {
        if (stopped) return;
        if (!manager.currentConnection(player, session)
                || !player.hasPermission("cc.admin")
                || !session.getTarget().worldName().equals(player.getWorld().getName())) {
            finish(RiptideRushMessages.RIPTIDE_RUSH_TRIAL_EXIT);
            return;
        }
        if (countdown > 0) {
            if (countdown % 20 == 0)
                player.sendTitle(
                        Integer.toString(countdown / 20),
                        RiptideRushMessages.RIPTIDE_RUSH_TRIAL_COUNTDOWN,
                        0,
                        21,
                        0);
            countdown--;
            return;
        }
        elapsed++;
        Location feet = player.getLocation();
        if (fallCheck.sample(
                geometry,
                feet,
                step,
                config.getHorizontalPadding(),
                config.getFallDistance(),
                player.isInWater() || player.isInLava(),
                RiptideFallCheck.deckPresent(geometry, feet, step),
                Bukkit.getCurrentTick())) {
            finish(RiptideRushMessages.RIPTIDE_RUSH_TRIAL_FALL);
            return;
        }
        courseReveal.tick(step);
        answers.addAll(math.sample(player.getLocation()));
        for (var answer : answers) {
            player.resetTitle();
            if (answer.result() != RiptideMathRun.Result.CORRECT) {
                finish(
                        answer.result() == RiptideMathRun.Result.WRONG
                                ? RiptideRushMessages.RIPTIDE_RUSH_TRIAL_WRONG_ANSWER
                                : RiptideRushMessages.RIPTIDE_RUSH_TRIAL_MISSED_GATE);
                return;
            }
            player.sendActionBar(
                    LegacyText.component(RiptideRushMessages.RIPTIDE_RUSH_MATH_CORRECT));
        }
        answers.clear();
        boolean waitingToDepart = departure.tick();
        if (waitingToDepart) {
            // Use the same post-challenge stop as a scored round.
        } else if (passRun.active()) {
            var sideAnswers = passRun.tick(List.of(player));
            if (sideAnswers.stream().anyMatch(a -> !a.correct())) {
                finish(RiptideRushMessages.RIPTIDE_RUSH_TRIAL_SIDE_ANSWER);
                return;
            }
            if (!sideAnswers.isEmpty())
                player.sendActionBar(
                        LegacyText.component(RiptideRushMessages.RIPTIDE_RUSH_MATH_CORRECT));
            if (!passRun.active()) departure.begin();
        } else if (floor != null) {
            boolean preparing = floor.preparing();
            if (floor.tick()) {
                if (!floor.matches(player.getLocation(), geometry, step)) {
                    finish(RiptideRushMessages.RIPTIDE_RUSH_TRIAL_WRONG_FLOOR);
                    return;
                }
                if (floor.advance()) paintFloor();
                else {
                    platform.restore();
                    platform = null;
                    floor = null;
                    player.getInventory()
                            .setStorageContents(
                                    new ItemStack
                                            [player.getInventory().getStorageContents().length]);
                    player.getInventory().setItemInOffHand(null);
                    player.resetTitle();
                    departure.begin();
                }
            }
            if (floor != null && !floor.preparing() && (preparing || elapsed % 5 == 0)) showFloor();
        } else if (dodgeTicks > 0) {
            tickDodge();
            if (stopped) return;
        } else {
            budget += RiptideCoursePlanner.speedAt(config, geometry, step) / 20D;
            while (budget >= 1 && step < end) {
                RiptideRaftBlocks.move(geometry, step, step + 1, trail());
                step++;
                budget--;
                courseReveal.tick(step);
                if (floorIndex < floors.size()
                        && step >= geometry.stoppedStep(floors.get(floorIndex).step())) {
                    var stage = floors.get(floorIndex++);
                    platform = new RiptideColorFloorPlatform(geometry, step);
                    List<Material> authored =
                            stage.template().blueprint() == null
                                    ? List.of()
                                    : stage.template().blueprint().floorMaterials();
                    floor =
                            new RiptideColorFloorRun(
                                    geometry.raftWidth(),
                                    geometry.raftLength(),
                                    RiptideDifficulty.floorRoundTicks(step, geometry.totalSteps()),
                                    new Random(stage.contentSeed()),
                                    RiptideColorFloorRun.Theme.valueOf(stage.variant()),
                                    authored,
                                    RiptideDifficulty.floorMaterials(step, geometry.totalSteps()));
                    player.resetTitle();
                    paintFloor();
                    break;
                }
                if (dodgeIndex < dodges.size()
                        && step >= geometry.stoppedStep(dodges.get(dodgeIndex).step())) {
                    beginDodge(dodges.get(dodgeIndex++));
                    break;
                }
                if (passRun.beginReached(step)) break;
            }
        }
        if (dodgeTicks == 0)
            rhythmRun.tick(
                    step, RiptideCoursePlanner.speedAt(config, geometry, step), List.of(player));
        if (step >= geometry.totalSteps() * .8)
            player.addPotionEffect(
                    new org.bukkit.potion.PotionEffect(
                            org.bukkit.potion.PotionEffectType.SPEED, 40, 0, false, false, true));
        if (passRun.active()
                || floor != null
                || dodgeTicks > 0
                || departure.active()
                || waitingToDepart) math.suspendPreview();
        if (elapsed % 10 == 0
                && floor == null
                && dodgeTicks == 0
                && !passRun.active()
                && !departure.active()
                && !waitingToDepart) {
            var gate =
                    math.preview(
                            player.getLocation(),
                            step,
                            RiptideCoursePlanner.speedAt(config, geometry, step),
                            config.getMathPreviewBlocks(),
                            elapsed,
                            false);
            if (gate != null) {
                var display = RiptideQuestionDisplay.of(gate.question(), gate.level());
                player.sendTitle(display.title(), display.subtitle(), 0, 11, 0);
            } else player.resetTitle();
        }
        if (departure.active() || waitingToDepart)
            player.sendActionBar(
                    LegacyText.component(
                            departure.active()
                                    ? RiptideRushMessages.RIPTIDE_RUSH_DEPARTURE_ACTIONBAR
                                    : ""));
        if (!departure.active()
                && !waitingToDepart
                && step >= end
                && floor == null
                && dodgeTicks == 0
                && !passRun.active())
            finish(
                    RiptideRushMessages.RIPTIDE_RUSH_TRIAL_COMPLETED.replace(
                            "%seconds%", String.format(Locale.ROOT, "%.2f", elapsed / 20D)));
        else if (elapsed >= config.getTimer() * 20)
            finish(RiptideRushMessages.RIPTIDE_RUSH_TRIAL_TIMEOUT);
    }

    private Material trail() {
        Material material = Material.matchMaterial(config.getTrailMaterial());
        return material != null && material.isBlock() ? material : Material.AIR;
    }

    private void paintFloor() {
        platform.paint(floor.floor());
        RiptideColorFloorInventory.show(player.getInventory(), new ItemStack(floor.target(), 64));
        showFloor();
    }

    private void showFloor() {
        player.showTitle(
                Title.title(
                        LegacyText.component(
                                floor.preparing()
                                        ? RiptideRushMessages.RIPTIDE_RUSH_FLOOR_INTRO_TITLE
                                        : RiptideRushMessages.RIPTIDE_RUSH_FLOOR_TITLE.replace(
                                                "%seconds%",
                                                String.format(
                                                        Locale.ROOT,
                                                        "%.1f",
                                                        floor.remainingTicks() / 20D))),
                        Component.empty(),
                        Title.Times.times(
                                Duration.ZERO,
                                Duration.ofMillis(floor.preparing() ? 1500 : 350),
                                Duration.ZERO)));
        player.sendActionBar(
                LegacyText.component(
                                RiptideRushMessages.RIPTIDE_RUSH_FLOOR_ACTIONBAR
                                        .replace("%round%", Integer.toString(floor.roundNumber()))
                                        .replace("%rounds%", Integer.toString(floor.roundCount())))
                        .replaceText(
                                b ->
                                        b.matchLiteral("%block%")
                                                .replacement(
                                                        Component.translatable(
                                                                floor.target().translationKey()))));
    }

    private void beginDodge(RiptideCoursePlan.Level stage) {
        dodgeRun =
                new RiptideDodgeRun(
                        stage.variant(),
                        stage.contentSeed(),
                        geometry.raftWidth(),
                        geometry.raftLength(),
                        RiptideDifficulty.stage(step, geometry.totalSteps()));
        dodgeEntities = new RiptideDodgeEntities(geometry, step);
        dodgeTicks = RiptideDodgeRun.DURATION_TICKS;
        player.resetTitle();
        player.sendTitle(
                RiptideRushMessages.RIPTIDE_RUSH_DODGE_TITLE.replace(
                        "%direction%", dodgeRun.direction().arrivalSide()),
                "",
                0,
                20,
                0);
    }

    private void tickDodge() {
        if (dodgeRun == null) {
            dodgeTicks = 0;
            return;
        }
        for (var collision : dodgeEntities.tick(dodgeRun)) {
            if (collision.overlaps(player.getBoundingBox())) {
                finish(RiptideRushMessages.RIPTIDE_RUSH_TRIAL_DODGE);
                return;
            }
        }
        dodgeTicks = RiptideDodgeRun.DURATION_TICKS - dodgeRun.tickNumber();
        if (dodgeRun.complete()) {
            clearDodge();
            departure.begin();
        } else if (elapsed % 10 == 0)
            player.sendActionBar(
                    LegacyText.component(
                            RiptideRushMessages.RIPTIDE_RUSH_DODGE_ACTIONBAR.replace(
                                    "%seconds%",
                                    String.format(Locale.ROOT, "%.1f", dodgeTicks / 20D))));
    }

    private void clearDodge() {
        if (dodgeEntities != null) dodgeEntities.clear();
        dodgeEntities = null;
        dodgeRun = null;
        dodgeTicks = 0;
    }

    private void finish(String reason) {
        if (stopped) return;
        stopped = true;
        ACTIVE.remove(player.getUniqueId(), this);
        HandlerList.unregisterAll(this);
        if (task != null) task.cancel();
        ResourceCleanup.run(
                this::clearDodge,
                passRun::close,
                rhythmRun::close,
                () -> {
                    if (courseReveal != null) courseReveal.close();
                },
                () -> {
                    if (platform != null) platform.restore();
                },
                () -> RiptideRaftBlocks.move(geometry, step, 0, trail()),
                () -> {
                    if (Bukkit.getPlayer(player.getUniqueId()) == player
                            && manager.getSession(player) == session) restorePlayer(reason);
                });
    }

    private void restorePlayer(String reason) {
        oldEffects.restore(player);
        inventory.restore(player.getInventory());
        player.resetTitle();
        player.sendActionBar(Component.empty());
        player.setGameMode(oldMode);
        player.setAllowFlight(oldFlight);
        player.setFlying(oldFlying && oldFlight);
        if (player.isOnline()) {
            player.teleport(returnTo);
            if (reason == null) return;
            CoreMessages.sendAdminInfo(player, reason);
            if (session.getPlugin().isEnabled() && manager.getSession(player) == session)
                onComplete.run();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void move(PlayerMoveEvent e) {
        if (e.getPlayer() != player || e.getTo() == null || countdown > 0) return;
        answers.addAll(math.sample(e.getFrom()));
        answers.addAll(math.sample(e.getTo()));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void quit(PlayerQuitEvent e) {
        if (e.getPlayer() == player) stop(player);
    }

    @EventHandler
    public void damage(EntityDamageEvent e) {
        if (e.getEntity() == player) e.setCancelled(true);
    }

    @EventHandler
    public void food(FoodLevelChangeEvent e) {
        if (e.getEntity() == player) e.setCancelled(true);
    }

    @EventHandler
    public void drop(PlayerDropItemEvent e) {
        if (e.getPlayer() == player) e.setCancelled(true);
    }

    @EventHandler
    public void interact(PlayerInteractEvent e) {
        if (e.getPlayer() == player) e.setCancelled(true);
    }

    @EventHandler
    public void swap(PlayerSwapHandItemsEvent e) {
        if (e.getPlayer() != player) return;
        e.setCancelled(true);
        // Restore the saved inventory after the cancelled swap event has finished processing.
        Bukkit.getScheduler()
                .runTask(
                        session.getPlugin(),
                        () -> finish(RiptideRushMessages.RIPTIDE_RUSH_TRIAL_EXIT));
    }

    @EventHandler
    public void click(InventoryClickEvent e) {
        if (e.getWhoClicked() == player) e.setCancelled(true);
    }

    @EventHandler
    public void drag(InventoryDragEvent e) {
        if (e.getWhoClicked() == player) e.setCancelled(true);
    }
}
