package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import org.bukkit.Bukkit;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;

import java.util.*;

class RoundPresentation {
    static final int COUNTDOWN_SECONDS = 10;
    private GameTypeEnum owner;
    private BossBar bar;

    /** Announces the actual pairings, including rounds generated from the latest standings. */
    void announce(GameTypeEnum game, int round, List<TwoVTwoVector> pairs) {
        CoreMessages.sendMessageToAllPlayers(roundMatchups(game, round, pairs));
    }

    static String roundMatchups(GameTypeEnum game, int round, List<TwoVTwoVector> pairs) {
        List<String> lines = new ArrayList<>();
        lines.add(MessageConfig.codeText("schedule-manager.round-matchups-border"));
        lines.add(MessageConfig.codeText("schedule-manager.round-matchups-header", game, round));
        for (int i = 0; i < pairs.size(); i++) {
            var pair = pairs.get(i);
            lines.add(
                    MessageConfig.codeText(
                            "schedule-manager.round-matchups-pair",
                            i + 1,
                            pair.getTeamOne().getColoredName(),
                            pair.getTeamTwo().getColoredName()));
        }
        lines.add(MessageConfig.codeText("schedule-manager.round-matchups-border"));
        return CoreMessages.getMessage(lines);
    }

    /** Shows a global round-transition countdown in one persistent boss bar. */
    void countdown(GameTypeEnum gameType, int round, int seconds) {
        if (seconds <= 0) {
            clear(gameType);
            return;
        }
        String roundValue = String.valueOf(Math.max(1, round));
        String secondsValue = CoreMessages.bossBarTime(seconds);
        String title =
                LegacyText.translateColorCodes(
                        MessageTemplate.render(
                                GameMessages.GAME_ROUND_PREPARATION_ACTION_BAR,
                                Map.of(
                                        "%game%",
                                        gameType.toString(),
                                        "%round%",
                                        roundValue,
                                        "%time%",
                                        secondsValue)));
        owner = gameType;
        if (bar == null) bar = Bukkit.createBossBar(title, BarColor.YELLOW, BarStyle.SOLID);
        bar.setTitle(title);
        int duration = COUNTDOWN_SECONDS;
        bar.setProgress(Math.max(0D, Math.min(1D, seconds / (double) duration)));
        Set<Player> online = new HashSet<>(Bukkit.getOnlinePlayers());
        for (Player current : new ArrayList<>(bar.getPlayers())) {
            if (!online.contains(current)) bar.removePlayer(current);
        }
        for (Player player : online) bar.addPlayer(player);
    }

    void clear(GameTypeEnum game) {
        if (owner == game) clear();
    }

    void clear() {
        owner = null;
        if (bar == null) return;
        bar.removeAll();
        bar = null;
    }
}
