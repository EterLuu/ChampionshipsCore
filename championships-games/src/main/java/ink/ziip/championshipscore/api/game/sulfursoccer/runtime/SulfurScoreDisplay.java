package ink.ziip.championshipscore.api.game.sulfursoccer.runtime;

import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.sulfursoccer.model.SulfurSoccerSide;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.SulfurSoccerMessages;
import ink.ziip.championshipscore.presentation.text.CoreMessages;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

final class SulfurScoreDisplay {
    private final SulfurSoccerArea area;
    private final ink.ziip.championshipscore.api.game.instance.GameTimerBar timerBar;

    SulfurScoreDisplay(
            SulfurSoccerArea area,
            ink.ziip.championshipscore.api.game.instance.GameTimerBar timerBar) {
        this.area = area;
        this.timerBar = timerBar;
    }

    String getStateText() {
        if (area.getGameStageEnum() == GameStageEnum.END)
            return state(
                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_END,
                    MessageConfig.codeText("sulfur-soccer-area.get-state-text-1"));
        if (area.paused)
            return state(
                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_PAUSED,
                    MessageConfig.codeText("sulfur-soccer-area.get-state-text-2"));
        if (area.isWarmingUp())
            return scoreText(
                    state(
                                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_WARMUP,
                                    MessageConfig.codeText("sulfur-soccer-area.get-state-text-3"))
                            .replace("%time%", warmupTime()));
        if (area.isShootout()) {
            String phase =
                    area.shootout.preparing()
                            ? MessageConfig.codeText("sulfur-soccer-area.get-state-text-6")
                            : area.shootout.struck()
                                    ? MessageConfig.codeText("sulfur-soccer-area.get-state-text-5")
                                    : MessageConfig.codeText("sulfur-soccer-area.get-state-text-4");
            return penaltyText(
                            state(
                                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_SHOOTOUT,
                                    MessageConfig.codeText("sulfur-soccer-area.get-state-text-7")))
                    .replace("%phase%", phase);
        }
        return scoreText(
                state(
                        SulfurSoccerMessages.SULFUR_SOCCER_STATE_REGULATION,
                        MessageConfig.codeText("sulfur-soccer-area.get-state-text-8")));
    }

    private static String state(String configured, String fallback) {
        return configured == null ? fallback : configured;
    }

    String scoreText(String message) {
        return message.replace(
                        "%right%",
                        area.getRightChampionshipTeam() == null
                                ? "-"
                                : area.getRightChampionshipTeam().getColoredName())
                .replace(
                        "%left%",
                        area.getLeftChampionshipTeam() == null
                                ? "-"
                                : area.getLeftChampionshipTeam().getColoredName())
                .replace("%right_goals%", String.valueOf(area.getRightGoals()))
                .replace("%left_goals%", String.valueOf(area.getLeftGoals()))
                .replace("%time%", area.regulationTime())
                .replace("%target%", String.valueOf(area.getGameConfig().getGoalsToWin()));
    }

    String penaltyText(String message) {
        Player shooter = Bukkit.getPlayer(area.shootout.shooter()),
                keeper = Bukkit.getPlayer(area.shootout.keeper());
        return scoreText(message)
                .replace("%round%", String.valueOf(area.shootout.round()))
                .replace("%shooter%", shooter == null ? "-" : shooter.getName())
                .replace("%keeper%", keeper == null ? "-" : keeper.getName())
                .replace(
                        "%right_penalties%",
                        String.valueOf(area.shootout.goals(SulfurSoccerSide.RIGHT)))
                .replace(
                        "%left_penalties%",
                        String.valueOf(area.shootout.goals(SulfurSoccerSide.LEFT)))
                .replace("%seconds%", String.valueOf(area.shootout.secondsRemaining()));
    }

    void updateScore() {
        if (area.isShootout() && !area.paused) {
            String bar =
                    penaltyText(SulfurSoccerMessages.SULFUR_SOCCER_PENALTY_SCORE)
                            + MessageConfig.codeText("sulfur-soccer-area.penalty-separator")
                            + getStateText();
            area.audience().actionBar(bar);
            if (Bukkit.getServer() != null) {
                timerBar.show(
                        bar,
                        Math.max(0, area.shootout.secondsRemaining()),
                        area.shootout.phaseDurationSeconds());
            }
            return;
        }
        String text =
                area.paused
                        ? (!area.everyoneOnline()
                                ? MessageConfig.codeText("ux-p2.soccer-paused-offline")
                                : area.manuallyPaused
                                        ? MessageConfig.codeText("ux-p2.soccer-paused-referee")
                                        : SulfurSoccerMessages.SULFUR_SOCCER_PAUSED)
                        : area.isWarmingUp()
                                ? SulfurSoccerMessages.SULFUR_SOCCER_WARMUP_TIME.replace(
                                        "%time%", warmupTime())
                                : SulfurSoccerMessages.SULFUR_SOCCER_SCORE;
        String rendered = scoreText(text);
        area.audience().actionBar(rendered);
        if (Bukkit.getServer() == null) return;
        if (area.isWarmingUp()) {
            timerBar.show(
                    MessageConfig.codeText(
                            "sulfur-soccer-area.warmup-bossbar",
                            area.getGameTypeEnum().toString(),
                            getStateText()),
                    Math.max(0, area.match.warmupSeconds()),
                    SulfurSoccerArea.WARMUP_SECONDS);
        } else if (area.getGameStageEnum() == GameStageEnum.PROGRESS) {
            timerBar.show(
                    rendered,
                    Math.max(0, area.match.regulationSeconds()),
                    SulfurSoccerMatch.REGULATION_SECONDS);
        }
    }

    private String warmupTime() {
        int seconds = area.match.warmupSeconds();
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    void announceFinalists(
            CommandSender requester,
            String area,
            ChampionshipTeam right,
            ChampionshipTeam left,
            ChampionshipTeam higherSeed,
            boolean tied,
            boolean forcePartialRoster) {
        CoreMessages.sendAdminSuccess(
                requester,
                MessageTemplate.render(
                        SulfurSoccerMessages.SULFUR_SOCCER_SCHEDULED,
                        Map.of(
                                "%right%",
                                right.getColoredName(),
                                "%left%",
                                left.getColoredName(),
                                "%map%",
                                area)));
        CoreMessages.sendMessageToAllPlayers(
                MessageTemplate.render(
                        SulfurSoccerMessages.SULFUR_SOCCER_FINALISTS,
                        Map.of(
                                "%right%",
                                right.getColoredName(), "%left%", left.getColoredName())));
    }
}
