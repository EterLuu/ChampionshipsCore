package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.manager.GameIntroductions;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Supplier;

class RoundPresentation {
    private final java.util.function.ToIntFunction<GameTypeEnum> roundCount;

    private final Supplier<GameIntroductions> introductions;

    RoundPresentation(
            java.util.function.ToIntFunction<GameTypeEnum> roundCount,
            Supplier<GameIntroductions> introductions) {
        this.introductions = introductions;
        this.roundCount = roundCount;
    }

    private final Map<GameTypeEnum, Integer> lastCueSecond = new EnumMap<>(GameTypeEnum.class);
    private final Map<GameTypeEnum, BossBar> bars = new EnumMap<>(GameTypeEnum.class);

    /** Announces the actual pairings, including rounds generated from the latest standings. */
    void announce(GameTypeEnum game, int round, List<TwoVTwoVector> pairs, ChampionshipTeam bye) {
        CoreMessages.sendMessageToAllPlayers(roundMatchups(game, round, pairs, bye));
    }

    static String roundMatchups(GameTypeEnum game, int round, List<TwoVTwoVector> pairs) {
        return roundMatchups(game, round, pairs, null);
    }

    static String roundMatchups(
            GameTypeEnum game, int round, List<TwoVTwoVector> pairs, ChampionshipTeam bye) {
        List<String> lines = new ArrayList<>();
        lines.add(MessageConfig.codeText("event.schedule.round-matchups-border"));
        lines.add(MessageConfig.codeText("event.schedule.round-matchups-header", game, round));
        for (int i = 0; i < pairs.size(); i++) {
            var pair = pairs.get(i);
            lines.add(
                    MessageConfig.codeText(
                            "event.schedule.round-matchups-pair",
                            i + 1,
                            pair.getTeamOne().getColoredName(),
                            pair.getTeamTwo().getColoredName()));
        }
        if (bye != null)
            lines.add(
                    MessageConfig.codeText(
                            "event.schedule.round-matchups-bye", bye.getColoredName()));
        lines.add(MessageConfig.codeText("event.schedule.round-matchups-border"));
        return CoreMessages.getMessage(lines);
    }

    void countdown(GameTypeEnum gameType, int round, int seconds, int duration) {
        showClock(gameType, round, seconds, duration);
        if (seconds == duration)
            CoreMessages.sendMessageToAllPlayers(
                    CoreMessages.getMessage(
                            round == 1
                                    ? introductions.get().scheduleIntroduction(gameType)
                                    : introductions.get().nextRoundSoon()));
        if (round == 1 && seconds == Math.min(5, duration))
            CoreMessages.sendMessageToAllPlayers(
                    CoreMessages.getMessage(introductions.get().schedulePoints(gameType)));
    }

    /** Ordinary rounds and finales share clocks but have different announcement policies. */
    void showClock(GameTypeEnum gameType, int round, int seconds, int duration) {
        if (seconds <= 0) {
            clear(gameType);
            return;
        }
        if (!Objects.equals(lastCueSecond.put(gameType, seconds), seconds) && seconds <= 3)
            CoreMessages.playSoundToAllPlayers(Sound.BLOCK_NOTE_BLOCK_HAT, .20f, 1.15f);
        String roundValue = String.valueOf(Math.max(1, round));
        String secondsValue = CoreMessages.bossBarTime(seconds);
        int totalRounds = roundCount.applyAsInt(gameType);
        String rawTitle =
                totalRounds > 1
                        ? MessageConfig.codeText(
                                "games.common.round-prep-total",
                                gameType.toString(),
                                roundValue,
                                Math.max(totalRounds, Math.max(1, round)),
                                secondsValue)
                        : MessageTemplate.render(
                                GameMessages.GAME_ROUND_PREPARATION_ACTION_BAR,
                                Map.of(
                                        "%game%",
                                        gameType.toString(),
                                        "%round%",
                                        roundValue,
                                        "%time%",
                                        secondsValue));
        String title = LegacyText.translateColorCodes(rawTitle);
        BossBar bar =
                bars.computeIfAbsent(
                        gameType,
                        ignored -> Bukkit.createBossBar(title, BarColor.YELLOW, BarStyle.SOLID));
        bar.setTitle(title);
        bar.setProgress(Math.max(0D, Math.min(1D, seconds / (double) duration)));
        Set<Player> online = new HashSet<>(Bukkit.getOnlinePlayers());
        for (Player current : new ArrayList<>(bar.getPlayers())) {
            if (!online.contains(current)) bar.removePlayer(current);
        }
        for (Player player : online) bar.addPlayer(player);
    }

    void clear(GameTypeEnum game) {
        lastCueSecond.remove(game);
        var bar = bars.remove(game);
        if (bar != null) bar.removeAll();
    }

    void clear() {
        bars.values().forEach(BossBar::removeAll);
        bars.clear();
        lastCueSecond.clear();
    }
}
