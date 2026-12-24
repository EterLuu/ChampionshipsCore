package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.RiptideRushMessages;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGeometry;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCoursePlan;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideDifficulty;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideLevelType;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideColorFloorInventory;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideColorFloorPlatform;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideColorFloorRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideDodgeEntities;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideDodgeRun;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Level;

/** Owns the ordered stationary challenges and all temporary world, entity and inventory state. */
final class RiptideCourseStops implements AutoCloseable {
    private final RiptideRushSession area;
    private final RiptideNotices notices;
    private final RiptideDeparture departure;
    private RiptideCourseGeometry geometry;
    private List<RiptideCoursePlan.Level> stages = List.of();
    private int next;
    private int completedSteps;
    private int floorNumber;
    private final RiptideFloorBar floorBar = new RiptideFloorBar();
    private final RiptideFloorProtection protectedFloorPlayers = new RiptideFloorProtection();
    private RiptideColorFloorRun colorFloorRun;
    private RiptideColorFloorPlatform colorFloorPlatform;
    private final Map<UUID, RiptideColorFloorInventory> colorFloorInventories =
            new java.util.HashMap<>();
    private RiptideDodgeRun dodgeRun;
    private RiptideDodgeEntities dodgeEntities;

    RiptideCourseStops(
            RiptideRushSession area, RiptideNotices notices, RiptideDeparture departure) {
        this.area = area;
        this.notices = notices;
        this.departure = departure;
    }

    void configure(RiptideCourseGeometry geometry, RiptideCoursePlan plan) {
        this.geometry = geometry;
        stages =
                plan.levels().stream()
                        .filter(s -> s.colorFloor() || s.type() == RiptideLevelType.DODGE)
                        .toList();
        next = 0;
        floorNumber = 0;
    }

    boolean active() {
        return floor() || dodging();
    }

    boolean floor() {
        return colorFloorRun != null;
    }

    boolean dodging() {
        return dodgeRun != null;
    }

    boolean protectedOnFloor(UUID id) {
        return protectedFloorPlayers.protects(id);
    }

    void protectOnFloor(UUID id) {
        protectedFloorPlayers.grant(id);
    }

    boolean beginReached(int step) {
        if (active() || next >= stages.size()) return false;
        var stage = stages.get(next);
        if (step < geometry.stoppedStep(stage.step())) return false;
        next++;
        completedSteps = step;
        notices.clearMathTitle();
        if (stage.colorFloor()) beginFloor(stage);
        else beginDodge(stage);
        return true;
    }

    void tick() {
        if (floor()) tickColorFloor();
        else if (dodging()) tickDodge();
    }

    String floorProgress() {
        return colorFloorRun == null
                ? "-"
                : colorFloorRun.roundNumber() + "/" + colorFloorRun.roundCount();
    }

    private void beginFloor(RiptideCoursePlan.Level stage) {
        protectedFloorPlayers.clear();
        floorNumber++;
        colorFloorPlatform = new RiptideColorFloorPlatform(geometry, completedSteps);
        List<Material> authored =
                stage.template().blueprint() == null
                        ? List.of()
                        : stage.template().blueprint().floorMaterials();
        colorFloorRun =
                new RiptideColorFloorRun(
                        geometry.raftWidth(),
                        geometry.raftLength(),
                        RiptideDifficulty.floorRoundTicks(completedSteps, geometry.totalSteps()),
                        new Random(stage.contentSeed()),
                        RiptideColorFloorRun.Theme.valueOf(stage.variant()),
                        authored,
                        RiptideDifficulty.floorMaterials(completedSteps, geometry.totalSteps()));
        showColorFloorRound();
    }

    private void showColorFloorRound() {
        // The raft stays at the stage entry position for all seven rounds.
        colorFloorPlatform.paint(colorFloorRun.floor());
        for (Player player : area.coursePlayers()) {
            UUID uuid = player.getUniqueId();
            player.closeInventory();
            colorFloorInventories.computeIfAbsent(
                    uuid, key -> RiptideColorFloorInventory.capture(player.getInventory()));
            RiptideColorFloorInventory.show(player.getInventory(), colorFloorRun);
        }
        area.logChallenge(
                Level.INFO,
                MessageConfig.codeText("games.RiptideRush.color-floor-round"),
                "stage="
                        + floorNumber
                        + " round="
                        + colorFloorRun.roundNumber()
                        + " theme="
                        + colorFloorRun.theme()
                        + " pattern="
                        + colorFloorRun.pattern()
                        + " mode="
                        + (colorFloorRun.presetPattern() ? "preset" : "random")
                        + " target="
                        + colorFloorRun.target()
                        + " ticks="
                        + colorFloorRun.remainingTicks());
        refreshColorFloorPresentation();
        area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_PLING, 0.8F, 1.4F);
    }

    private void tickColorFloor() {
        boolean preparing = colorFloorRun.preparing();
        boolean deadline = colorFloorRun.tick();
        if (preparing) {
            if (!colorFloorRun.preparing() || colorFloorRun.introRemaining() % 5 == 0)
                refreshColorFloorPresentation();
            return;
        }
        if (deadline) {
            // Sample the same deadline for all players before elimination can finish the game.
            List<UUID> wrong = new ArrayList<>();
            for (Player player : area.coursePlayers()) {
                UUID uuid = player.getUniqueId();
                Location feet = player.getLocation();
                boolean correct = colorFloorRun.matches(feet, geometry, completedSteps);
                area.logChallenge(
                        Level.INFO,
                        MessageConfig.codeText("games.RiptideRush.floor-verdict"),
                        "player="
                                + player.getName()
                                + " stage="
                                + floorNumber
                                + " round="
                                + colorFloorRun.roundNumber()
                                + " target="
                                + colorFloorRun.target()
                                + " x="
                                + feet.getX()
                                + " y="
                                + feet.getY()
                                + " z="
                                + feet.getZ()
                                + " result="
                                + (correct ? "CORRECT" : "WRONG"));
                if (!correct) wrong.add(uuid);
            }
            area.eliminateBatch(wrong, RiptideRushMessages.RIPTIDE_RUSH_REASON_WRONG_FLOOR, true);
            if (area.stage() != GameStageEnum.PROGRESS) return;
            if (colorFloorRun.advance()) showColorFloorRound();
            else {
                finishColorFloor();
                departure.begin();
                area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_PLING, 0.8F, 1.4F);
            }
        } else if (colorFloorRun.remainingTicks() % 5 == 0) {
            refreshColorFloorPresentation();
            if (colorFloorRun.remainingTicks() <= 60 && colorFloorRun.remainingTicks() % 20 == 0)
                area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_HAT, 0.7F, 1.2F);
        }
    }

    private void beginDodge(RiptideCoursePlan.Level stage) {
        int phase = RiptideDifficulty.stage(completedSteps, geometry.totalSteps());
        dodgeRun =
                new RiptideDodgeRun(
                        stage.variant(),
                        stage.contentSeed(),
                        geometry.raftWidth(),
                        geometry.raftLength(),
                        phase,
                        area.slot().getGameConfig().games().riptideRush().rules().dodgeTicks());
        dodgeEntities = new RiptideDodgeEntities(geometry, completedSteps);
        area.logChallenge(
                Level.INFO,
                MessageConfig.codeText("games.RiptideRush.dodge-challenge"),
                "phase="
                        + phase
                        + " variant="
                        + stage.variant()
                        + " seed="
                        + stage.contentSeed()
                        + " count="
                        + dodgeRun.spawns().size()
                        + " speed="
                        + dodgeRun.spawns().getFirst().speed());
        area.slot()
                .audience()
                .title(
                        RiptidePresentation.dodgeTitle(dodgeRun),
                        MessageConfig.codeText("games.RiptideRush.dodge-subtitle"));
        area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_PLING, 0.75F, 1.25F);
    }

    private void tickDodge() {

        var collisions = dodgeEntities.tick(dodgeRun);
        if (!collisions.isEmpty()) {
            List<UUID> hit = new ArrayList<>();
            for (Player player : area.coursePlayers()) {
                var box = player.getBoundingBox();
                if (collisions.stream().anyMatch(box::overlaps)) hit.add(player.getUniqueId());
            }
            if (!hit.isEmpty())
                area.eliminateBatch(hit, RiptideRushMessages.RIPTIDE_RUSH_REASON_DODGE, true);
        }
        if (area.stage() != GameStageEnum.PROGRESS) return;
        if (dodgeRun.complete()) {
            area.slot().audience().participantSound(Sound.BLOCK_NOTE_BLOCK_PLING, 0.75F, 1.45F);
            clearDodgeRun();
            departure.begin();
        }
    }

    void showDodge() {
        if (!dodging()) return;
        Component base =
                LegacyText.component(RiptidePresentation.dodgeActionbar(dodgeRun.remainingTicks()));
        for (Player player : area.coursePlayers()) {
            CoreMessages.sendActionBar(
                    player,
                    RiptidePresentation.floorActionbar(
                            base,
                            notices.teamShieldNotice(),
                            notices.personalShieldNotice(player.getUniqueId())));
        }
        for (var spectator : area.slot().getOnlineCCSpectators()) {
            Player player = spectator.getPlayer();
            if (player != null) CoreMessages.sendActionBar(player, base);
        }
    }

    private void clearDodgeRun() {
        if (dodgeEntities != null) dodgeEntities.clear();
        dodgeEntities = null;
        dodgeRun = null;
    }

    private void refreshColorFloorPresentation() {
        RiptidePresentation.Floor presentation = RiptidePresentation.floor(colorFloorRun);
        var viewers = new ArrayList<>(area.coursePlayers());
        viewers.addAll(area.slot().getOnlineSpectators());
        floorBar.update(presentation, viewers);
        Title display = presentation.title();
        Component actionbar = presentation.actionbar();
        for (Player player : area.coursePlayers()) {
            UUID uuid = player.getUniqueId();
            player.showTitle(display);
            CoreMessages.sendObjectiveCue(
                    player,
                    RiptidePresentation.floorActionbar(
                            actionbar,
                            notices.teamShieldNotice(),
                            notices.personalShieldNotice(uuid)));
        }
        for (var spectator : area.slot().getOnlineCCSpectators()) {
            Player player = spectator.getPlayer();
            if (player != null) {
                player.showTitle(display);
                CoreMessages.sendObjectiveCue(player, actionbar);
            }
        }
    }

    void restoreInventory(Player player) {
        floorBar.remove(player.getUniqueId());
        var saved = colorFloorInventories.remove(player.getUniqueId());
        if (saved != null) {
            player.closeInventory();
            saved.restore(player.getInventory());
            player.resetTitle();
            CoreMessages.sendObjectiveCue(player, Component.empty());
        }
    }

    private void finishColorFloor() {
        protectedFloorPlayers.clear();
        floorBar.close();
        boolean active = colorFloorRun != null;
        colorFloorRun = null;
        if (colorFloorPlatform != null) {
            if (Bukkit.getWorld(area.slot().getWorldName()) != null) colorFloorPlatform.restore();
            colorFloorPlatform = null;
        }
        for (UUID uuid : List.copyOf(colorFloorInventories.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) restoreInventory(player);
        }
        colorFloorInventories.clear();
        if (active)
            for (var spectator : area.slot().getOnlineCCSpectators()) {
                Player player = spectator.getPlayer();
                if (player != null) {
                    player.resetTitle();
                    CoreMessages.sendObjectiveCue(player, Component.empty());
                }
            }
    }

    @Override
    public void close() {
        finishColorFloor();
        clearDodgeRun();
        stages = List.of();
        geometry = null;
    }
}
