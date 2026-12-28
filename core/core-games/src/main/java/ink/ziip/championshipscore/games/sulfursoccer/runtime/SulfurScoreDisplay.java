package ink.ziip.championshipscore.games.sulfursoccer.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.SulfurSoccerMessages;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.sulfursoccer.model.SulfurSoccerSide;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

final class SulfurScoreDisplay {
    private final SulfurSoccerSession area;
    private final ink.ziip.championshipscore.core.game.instance.GameTimerBar timerBar;

    SulfurScoreDisplay(
            SulfurSoccerSession area,
            ink.ziip.championshipscore.core.game.instance.GameTimerBar timerBar) {
        this.area = area;
        this.timerBar = timerBar;
    }

    String getStateText() {
        if (area.stage() == GameStageEnum.END)
            return state(
                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_END,
                    MessageConfig.codeText("games.SulfurSoccer.finished"));
        if (area.paused)
            return state(
                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_PAUSED,
                    MessageConfig.codeText("games.SulfurSoccer.reconnect"));
        if (area.isWarmingUp())
            return scoreText(
                    state(
                                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_WARMUP,
                                    MessageConfig.codeText("games.SulfurSoccer.warmup"))
                            .replace("%time%", warmupTime()));
        if (area.isShootout()) {
            String phase =
                    area.shootout.preparing()
                            ? MessageConfig.codeText("games.SulfurSoccer.preparing")
                            : area.shootout.struck()
                                    ? MessageConfig.codeText("games.SulfurSoccer.judging")
                                    : MessageConfig.codeText("games.SulfurSoccer.shooting");
            return penaltyText(
                            state(
                                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_SHOOTOUT,
                                    MessageConfig.codeText("games.SulfurSoccer.shootout-status")))
                    .replace("%phase%", phase);
        }
        return scoreText(
                state(
                        SulfurSoccerMessages.SULFUR_SOCCER_STATE_REGULATION,
                        MessageConfig.codeText("games.SulfurSoccer.regulation")));
    }

    private static String state(String configured, String fallback) {
        return configured == null ? fallback : configured;
    }

    String scoreText(String message) {
        return message.replace(
                        "%right%",
                        area.rightTeam() == null ? "-" : area.rightTeam().getColoredName())
                .replace("%left%", area.leftTeam() == null ? "-" : area.leftTeam().getColoredName())
                .replace("%right_goals%", String.valueOf(area.getRightGoals()))
                .replace("%left_goals%", String.valueOf(area.getLeftGoals()))
                .replace("%time%", area.regulationTime())
                .replace("%target%", String.valueOf(area.slot().getGameConfig().getGoalsToWin()));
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
                            + MessageConfig.codeText("games.SulfurSoccer.penalty-separator")
                            + getStateText();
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
                                ? MessageConfig.codeText("games.SulfurSoccer.paused-offline")
                                : area.manuallyPaused
                                        ? MessageConfig.codeText(
                                                "games.SulfurSoccer.paused-referee")
                                        : SulfurSoccerMessages.SULFUR_SOCCER_PAUSED)
                        : area.isWarmingUp()
                                ? SulfurSoccerMessages.SULFUR_SOCCER_WARMUP_TIME.replace(
                                        "%time%", warmupTime())
                                : SulfurSoccerMessages.SULFUR_SOCCER_SCORE;
        String rendered = scoreText(text);
        // The boss bar already carries the score in open play; leave the action bar to players.
        if (area.paused || area.isWarmingUp() || area.stage() != GameStageEnum.PROGRESS)
            area.slot().audience().actionBar(rendered);
        if (Bukkit.getServer() == null) return;
        if (area.isWarmingUp()) {
            timerBar.show(
                    MessageConfig.codeText(
                            "games.SulfurSoccer.warmup-bossbar",
                            area.slot().getGameTypeEnum().toString(),
                            getStateText()),
                    Math.max(0, area.match.warmupSeconds()),
                    area.slot().getGameConfig().games().sulfurSoccer().rules().warmupSeconds());
        } else if (area.stage() == GameStageEnum.PROGRESS) {
            timerBar.show(
                    rendered,
                    Math.max(0, area.match.regulationSeconds()),
                    area.slot().getGameConfig().getTimer());
        }
    }

    private String warmupTime() {
        int seconds = area.match.warmupSeconds();
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    static void announceFinalists(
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
