package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.RiptideRushMessages;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGeometry;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideMathRun;

import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** Keeps accepted movements in order until the single course-tick or settlement sample. */
final class RiptideMathSession {
    private final RiptideRushSession area;
    private final RiptideNotices notices;
    private RiptideCourseGeometry geometry;
    private List<RiptideMathRun.Gate> mathStages = List.of();
    private final Map<UUID, Track> tracks = new java.util.HashMap<>();

    static final class Track {
        private final RiptideMathRun run;
        private final List<RiptideMathRun.Answer> pending = new ArrayList<>();

        Track(RiptideMathRun run) {
            this.run = run;
        }

        void record(Location from, Location to) {
            pending.addAll(run.sample(from));
            pending.addAll(run.sample(to));
        }

        List<RiptideMathRun.Answer> drain(Location current) {
            pending.addAll(run.sample(current));
            if (pending.isEmpty()) return List.of();
            var answers = List.copyOf(pending);
            pending.clear();
            return answers;
        }

        void recover(Location position) {
            pending.clear();
            run.recoverAt(position);
        }
    }

    private RiptideMathRun spectatorMathRun;

    RiptideMathSession(RiptideRushSession area, RiptideNotices notices) {
        this.area = area;
        this.notices = notices;
    }

    void configure(RiptideCourseGeometry geometry, List<RiptideMathRun.Gate> gates) {
        this.geometry = geometry;
        mathStages = gates;
    }

    void start() {
        for (Player player : area.coursePlayers()) {
            UUID uuid = player.getUniqueId();
            tracks.put(
                    uuid,
                    new Track(new RiptideMathRun(geometry, mathStages, player.getLocation())));
        }
        spectatorMathRun = new RiptideMathRun(geometry, mathStages, geometry.centerAt(0));
    }

    void suspend() {
        tracks.values().forEach(track -> track.run.suspendPreview());
        if (spectatorMathRun != null) spectatorMathRun.suspendPreview();
    }

    void recover(UUID uuid, Location position) {
        var track = tracks.get(uuid);
        if (track != null) track.recover(position);
        notices.clearMathTitle(uuid);
    }

    void forget(UUID uuid) {
        notices.clearMathTitle(uuid);
        tracks.remove(uuid);
    }

    void clear() {
        notices.clearMathTitle();
        tracks.clear();
        spectatorMathRun = null;
        mathStages = List.of();
        geometry = null;
    }

    void record(Player player, Location from, Location to) {
        var track = tracks.get(player.getUniqueId());
        if (track != null) track.record(from, to);
    }

    void resolve() {
        List<UUID> wrong = new ArrayList<>();
        List<UUID> outside = new ArrayList<>();
        for (Player player : area.coursePlayers()) {
            UUID uuid = player.getUniqueId();
            var track = tracks.get(uuid);
            if (track == null) continue;
            for (var answer : track.drain(player.getLocation())) {
                notices.clearMathTitle(uuid);
                var question = answer.gate().question();
                area.logChallenge(
                        Level.INFO,
                        MessageConfig.codeText("games.RiptideRush.resolve-player-math-crossings-1"),
                        "player="
                                + player.getName()
                                + " level="
                                + answer.gate().level()
                                + " step="
                                + answer.gate().step()
                                + " question="
                                + question.expression()
                                + " left="
                                + question.leftAnswer()
                                + " right="
                                + question.rightAnswer()
                                + " lateral="
                                + answer.lateral()
                                + " y="
                                + answer.y()
                                + " result="
                                + answer.result());
                switch (answer.result()) {
                    case CORRECT -> {
                        CoreMessages.sendActionBar(
                                player, RiptideRushMessages.RIPTIDE_RUSH_MATH_CORRECT);
                        player.playSound(
                                player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.8F, 1.6F);
                    }
                    case WRONG -> wrong.add(uuid);
                    case OUTSIDE_GATE -> outside.add(uuid);
                }
            }
        }
        area.eliminateBatch(wrong, RiptideRushMessages.RIPTIDE_RUSH_REASON_WRONG_ANSWER, true);
        area.eliminateBatch(outside, RiptideRushMessages.RIPTIDE_RUSH_REASON_MISSED_GATE, true);
    }

    void preview(int completedSteps, double speed, boolean sideSweepImminent) {
        if (sideSweepImminent) {
            notices.clearMathTitle();
            return;
        }
        for (Player player : area.coursePlayers()) {
            UUID uuid = player.getUniqueId();
            var track = tracks.get(uuid);
            if (track == null) continue;
            notices.updateMathTitle(
                    player,
                    track.run.preview(
                            player.getLocation(),
                            completedSteps,
                            speed,
                            area.slot().getGameConfig().getMathPreviewBlocks(),
                            notices.ticks(),
                            false));
        }
        if (spectatorMathRun == null) return;
        Location center = geometry.centerAt(completedSteps);
        spectatorMathRun.followCourse(center);
        var preview =
                spectatorMathRun.preview(
                        center,
                        completedSteps,
                        speed,
                        area.slot().getGameConfig().getMathPreviewBlocks(),
                        notices.ticks(),
                        false);
        Set<UUID> recipients = new java.util.HashSet<>();
        for (var spectator : area.slot().getOnlineCCSpectators()) {
            Player player = spectator.getPlayer();
            if (player != null) {
                recipients.add(player.getUniqueId());
                notices.updateMathTitle(player, preview);
            }
        }
        notices.retainTitles(uuid -> tracks.containsKey(uuid) || recipients.contains(uuid));
    }
}
