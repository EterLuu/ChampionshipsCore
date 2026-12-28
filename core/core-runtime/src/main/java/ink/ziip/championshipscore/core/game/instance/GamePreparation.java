package ink.ziip.championshipscore.core.game.instance;

import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.shared.presentation.RuleIntroductionTimeline;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Map;
import java.util.logging.Level;

/** Owns introduction/countdown requests; a retired tick can only cancel its own task. */
final class GamePreparation {
    private final SlotLifecycle<?> instance;
    private boolean introductionEnabled;
    private boolean completedIntroduction;
    private boolean dedicatedPreparation;

    private volatile Run introduction;
    private Run countdown;
    private long revision;
    private final GameRun owner;

    record Start(String title, String subtitle) {}

    GamePreparation(SlotLifecycle<?> instance, GameRun owner) {
        this.owner = owner;
        this.instance = instance;
    }

    void markDedicatedPreparation() {
        dedicatedPreparation = true;
    }

    private int finalSeconds(int requested) {
        if (requested <= 0 || completedIntroduction || dedicatedPreparation || owner.hasStarted())
            return requested;
        var session = instance.slot().activeSession();
        if (session != null && session.boutIndex() > 0) return requested;
        var config = instance.plugin.getConfigurationManager();
        if (config == null) return requested;
        int buffer = config.introductions().pacing().arenaPreparationSeconds();
        return buffer == 0 ? requested : Math.max(requested, buffer + 5);
    }

    boolean isIntroductionActive() {
        return introduction != null;
    }

    boolean introductionRequested() {
        return instance.isEventRun() && introductionEnabled;
    }

    void setIntroductionEnabled(boolean enabled) {
        introductionEnabled = enabled;
    }

    void showCountdown(int seconds) {
        int remaining = Math.max(0, seconds);
        String label;
        if (isIntroductionActive()) {
            String phase =
                    MessageConfig.codeText(
                            instance.isInteractiveIntroduction()
                                    ? "games.common.intro-phase-interactive"
                                    : "games.common.intro-phase-rules");
            label =
                    MessageConfig.codeText(
                            "games.common.intro-bossbar",
                            instance.getGameTypeEnum().toString(),
                            phase,
                            CoreMessages.bossBarTime(remaining));
        } else {
            label =
                    MessageTemplate.render(
                            GameMessages.GAME_PREPARATION_COUNT_DOWN,
                            Map.of(
                                    "%game%",
                                    instance.getGameTypeEnum().toString(),
                                    "%time%",
                                    CoreMessages.bossBarTime(remaining)));
        }
        instance.timerBar.preparation(label, remaining);
    }

    void replayIntroductionTo(Player player) {
        Run run = introduction;
        if (run == null || run.interactive || run.rules.isEmpty() || run.lastSection < 0) return;
        for (int i = 0; i <= Math.min(run.lastSection, run.rules.size() - 1); i++) {
            for (String line : run.rules.get(i)) {
                player.sendMessage(LegacyText.component(line));
            }
        }
        player.sendMessage(
                LegacyText.component(MessageConfig.codeText("server.command.rules.footer"))
                        .clickEvent(
                                net.kyori.adventure.text.event.ClickEvent.runCommand("/cc rules")));
    }

    void startIntroduction(Runnable onComplete) {
        boolean enabled = introductionRequested();
        long cancellation = cancelIntroduction();
        if (revision != cancellation) return;
        cancelCountdown();
        if (!available() || instance.getGameStageEnum() != GameStageEnum.PREPARATION) return;
        long request = revision;
        long generation = instance.captureGameGeneration();
        Run run = new Run(generation, request, instance.getIntroductionDurationSeconds());
        if (!enabled) {
            completeSkippedIntroduction(run, onComplete);
            return;
        }
        List<List<String>> configured = instance.getIntroductionRules();
        boolean interactive = instance.isInteractiveIntroduction();
        Location spawn = instance.resolveIntroductionSpawnPoint();
        if ((!interactive && (configured == null || configured.isEmpty())) || spawn == null) {
            completeSkippedIntroduction(run, onComplete);
            return;
        }
        List<List<String>> rules =
                interactive ? List.of() : configured.stream().map(List::copyOf).toList();
        run.interactive = interactive;
        run.rules = rules;
        introduction = run;
        try {
            instance.onIntroductionStarted();
            if (!currentIntroduction(run)) return;
            // Leaving a lobby region may itself change the player's native mode.
            instance.placeIntroduction(spawn, () -> currentIntroduction(run));
            if (!currentIntroduction(run)) return;
            instance.publishTestState();
            if (!currentIntroduction(run)) return;
            if (!interactive) {
                String introSubtitleTemplate =
                        GameMessages.GAME_INTRODUCTION_SUBTITLE != null
                                        && !GameMessages.GAME_INTRODUCTION_SUBTITLE.isBlank()
                                ? GameMessages.GAME_INTRODUCTION_SUBTITLE
                                : "<muted>%game_en%";
                instance.audience()
                        .title(
                                MessageTemplate.render(
                                        GameMessages.GAME_INTRODUCTION_TITLE,
                                        Map.of("%game%", instance.getGameTypeEnum().toString())),
                                MessageTemplate.render(
                                        introSubtitleTemplate,
                                        Map.of(
                                                "%game_en%",
                                                instance.getGameTypeEnum().englishName())),
                                100);
            } else {
                List<String> scoring = instance.getScoringSummary();
                if (scoring != null && !scoring.isEmpty())
                    instance.audience().message(CoreMessages.getMessage(scoring));
            }
            schedule(run, () -> tickIntroduction(run, rules, interactive, onComplete));
        } catch (Throwable error) {
            fail(run, error);
        }
    }

    private void completeSkippedIntroduction(Run run, Runnable onComplete) {
        if (!belongsToCurrentRun(run) || instance.getGameStageEnum() != GameStageEnum.PREPARATION)
            return;
        try {
            onComplete.run();
        } catch (Throwable error) {
            fail(run, error);
        }
    }

    private void tickIntroduction(
            Run run, List<List<String>> rules, boolean interactive, Runnable onComplete) {
        if (!currentIntroduction(run)) return;
        try {
            int section =
                    interactive
                            ? -1
                            : RuleIntroductionTimeline.sectionAt(
                                    run.duration - run.remaining, run.duration, rules.size());
            if (section >= 0) {
                run.lastSection = section;
                instance.broadcastRuleSection(rules.get(section));
                if (section == rules.size() - 1) {
                    instance.audience()
                            .message(MessageConfig.codeText("server.command.rules.footer"));
                }
            }
            if (!currentIntroduction(run)) return;
            instance.publishTimer(run.remaining);
            instance.showPreparationCountdown(run.remaining);
            if (!currentIntroduction(run)) return;
            if (run.remaining-- > 0) return;
            introduction = null;
            run.stop();
            instance.onIntroductionStopped();
            if (!belongsToCurrentRun(run)
                    || instance.getGameStageEnum() != GameStageEnum.PREPARATION) return;
            instance.timerBar.clear();
            completedIntroduction = run.duration > 0;
            onComplete.run();
        } catch (Throwable error) {
            fail(run, error);
        }
    }

    void countdown(int seconds, String gameTitle, Start start, Runnable onStart) {
        long cancellation = cancelIntroduction();
        if (revision != cancellation) return;
        cancelCountdown();
        if (!available()) return;
        GameStageEnum stage = instance.getGameStageEnum();
        if (stage == GameStageEnum.WAITING
                || stage == GameStageEnum.END
                || stage == GameStageEnum.LOADING) return;
        if (start != null) seconds = finalSeconds(seconds);
        Run run = new Run(instance.captureGameGeneration(), revision, Math.max(0, seconds));
        run.finalCountdown = start != null;
        countdown = run;
        try {
            instance.timerBar.clear();
            instance.audience().resetLevels();
            instance.transitionTo(GameStageEnum.COUNTDOWN);
            if (!currentCountdown(run)) return;
            if (start != null && run.remaining > 0 && run.remaining <= 5) {
                instance.countdownBlockDisappearance.start(run.remaining);
                if (!currentCountdown(run)) return;
            }
            instance.logGame(
                    Level.INFO,
                    MessageConfig.logText("logs.games.common.session.flow-tag"),
                    MessageConfig.logText("logs.games.common.session.countdown", run.remaining));
            schedule(run, () -> tickCountdown(run, gameTitle, start, onStart));
        } catch (Throwable error) {
            fail(run, error);
        }
    }

    private void tickCountdown(Run run, String gameTitle, Start start, Runnable onStart) {
        if (!currentCountdown(run)) return;
        try {
            instance.publishTimer(run.remaining);
            if (run.remaining > 0) {
                if (start != null && run.remaining > 5) {
                    instance.showPreparationCountdown(run.remaining);
                    run.remaining--;
                    return;
                }
                if (start != null && run.duration > 5 && run.remaining == 5) {
                    instance.timerBar.clear();
                    instance.countdownBlockDisappearance.start(5);
                    if (!currentCountdown(run)) return;
                }
                instance.countdown()
                        .tick(
                                instance.audience(),
                                instance.getFinalCountdownTitle(run.remaining),
                                instance.getFinalCountdownSubtitle(gameTitle, run.remaining),
                                null,
                                start == null || run.remaining > SoundCueProfile.COUNTDOWN_BEEPS
                                        ? null
                                        : () -> instance.audience().countdownNote(run.remaining),
                                () -> currentCountdown(run));
                if (!currentCountdown(run)) return;
                run.remaining--;
                return;
            }
            countdown = null;
            run.stop();
            instance.timerBar.clear();
            if (start != null) instance.transitionTo(GameStageEnum.PROGRESS);
            if (!belongsToCurrentRun(run)) return;
            onStart.run();
            if (start != null
                    && belongsToCurrentRun(run)
                    && instance.getGameStageEnum() == GameStageEnum.PROGRESS) {
                instance.announceGameStart(start.title(), start.subtitle());
                if (belongsToCurrentRun(run)) instance.audience().countdownNote(0);
            }
        } catch (Throwable error) {
            fail(run, error);
        }
    }

    long cancelIntroduction() {
        long cancellation = ++revision;
        introductionEnabled = false;
        Run previous = introduction;
        introduction = null;
        if (previous != null) {
            previous.stop();
            instance.onIntroductionStopped();
        }
        return cancellation;
    }

    void cancelCountdown() {
        revision++;
        Run previous = countdown;
        countdown = null;
        if (previous != null) {
            previous.stop();
            instance.countdownBlockDisappearance.cancel();
        }
    }

    private boolean currentIntroduction(Run run) {
        if (introduction == run
                && belongsToCurrentRun(run)
                && instance.getGameStageEnum() == GameStageEnum.PREPARATION) return true;
        run.stop();
        if (introduction == run) cancelIntroduction();
        return false;
    }

    private boolean currentCountdown(Run run) {
        if (countdown == run
                && belongsToCurrentRun(run)
                && instance.getGameStageEnum() == GameStageEnum.COUNTDOWN) return true;
        run.stop();
        if (countdown == run) cancelCountdown();
        return false;
    }

    private boolean belongsToCurrentRun(Run run) {
        return available()
                && run.revision == revision
                && run.generation == instance.captureGameGeneration();
    }

    private boolean available() {
        return instance.ownsRun(owner) && instance.plugin.isLoaded() && instance.plugin.isEnabled();
    }

    void tick(GameStageEnum stage) {
        Run active =
                switch (stage) {
                    case PREPARATION -> introduction;
                    case COUNTDOWN -> countdown;
                    default -> null;
                };
        if (active != null && !active.stopped && active.tick != null) active.tick.run();
    }

    private void schedule(Run run, Runnable tick) {
        var graph = instance.phases();
        run.tick = tick;
        graph.onCleanup(run::stop);
        // A new request in the same phase must also retire the old scheduler handle.
        var guarded =
                graph.guard(
                        () -> {
                            if (!run.stopped && run.revision == revision) graph.tick();
                        });
        BukkitTask task = instance.scheduler.runTaskTimer(instance.plugin, guarded, 0L, 20L);
        run.task = task;
        if (run.stopped) task.cancel();
    }

    private void fail(Run run, Throwable error) {
        run.stop();
        if (!belongsToCurrentRun(run)) return;
        instance.logGame(
                Level.SEVERE,
                MessageConfig.logText("logs.games.common.session.flow-tag"),
                MessageConfig.logText(
                        "logs.games.common.session.start-failed", error.getMessage()));
        long cancellation = cancelIntroduction();
        if (revision != cancellation) return;
        cancelCountdown();
        instance.failCurrentRun(error);
    }

    private static final class Run {
        final long generation;
        final long revision;
        final int duration;
        int remaining;
        boolean interactive;
        boolean finalCountdown;
        List<List<String>> rules = List.of();
        int lastSection = -1;
        BukkitTask task;
        Runnable tick;
        boolean stopped;

        Run(long generation, long revision, int remaining) {
            this.generation = generation;
            this.revision = revision;
            this.duration = remaining;
            this.remaining = remaining;
        }

        void stop() {
            if (stopped) return;
            stopped = true;
            tick = null;
            if (task != null) task.cancel();
        }
    }

    boolean skipIntroduction() {
        requireMain();
        var run = introduction;
        if (run == null || run.stopped || run.tick == null || !currentIntroduction(run))
            return false;
        run.remaining = 0;
        run.tick.run();
        return true;
    }

    boolean fastForwardCountdown(int toSeconds) {
        requireMain();
        var run = countdown;
        if (toSeconds < 0
                || run == null
                || run.stopped
                || run.tick == null
                || toSeconds > run.remaining
                || !currentCountdown(run)) return false;
        if (run.finalCountdown && toSeconds < 5) {
            instance.timerBar.clear();
            if (run.remaining >= 5)
                instance.countdownBlockDisappearance.start(Math.max(1, toSeconds));
            if (toSeconds == 0) instance.countdownBlockDisappearance.finishNow();
            if (!currentCountdown(run)) return false;
        }
        run.remaining = toSeconds;
        run.tick.run();
        return true;
    }

    private static void requireMain() {
        if (!org.bukkit.Bukkit.isPrimaryThread())
            throw new IllegalStateException("Match preparation requires the server thread");
    }
}
