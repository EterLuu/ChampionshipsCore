package ink.ziip.championshipscore.api.schedule;

import static ink.ziip.championshipscore.configuration.config.message.ScheduleMessageConfig.*;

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
    private final java.util.function.ToIntFunction<GameTypeEnum> roundCount;

    RoundPresentation(java.util.function.ToIntFunction<GameTypeEnum> roundCount) {
        this.roundCount = roundCount;
    }

    static final int COUNTDOWN_SECONDS = 10;
    private final Map<GameTypeEnum, BossBar> bars = new EnumMap<>(GameTypeEnum.class);

    /** Read at announcement time so a configuration reload cannot leave stale text behind. */
    record Announcement(List<String> introduction, List<String> points) {
        static Announcement forGame(GameTypeEnum game) {
            return switch (game) {
                case Bingo -> new Announcement(BINGO, BINGO_POINTS);
                case ParkourTag -> new Announcement(PARKOUR_TAG, PARKOUR_TAG_POINTS);
                case BattleBox -> new Announcement(BATTLE_BOX, BATTLE_BOX_POINTS);
                case TNTRun -> new Announcement(TNT_RUN, TNT_RUN_POINTS);
                case LaserShowdown -> new Announcement(LASER_SHOWDOWN, LASER_SHOWDOWN_POINTS);
                case SkyWars -> new Announcement(SKY_WARS, SKY_WARS_POINTS);
                case SkyBlockle -> new Announcement(SKY_BLOCKLE, SKY_BLOCKLE_POINTS);
                case TGTTOS -> new Announcement(TGTTOS, TGTTOS_POINTS);
                case ParkourWarrior -> new Announcement(PARKOUR_WARRIOR, PARKOUR_WARRIOR_POINTS);
                case HotyCodyDusky -> new Announcement(HOTY_CODY_DUSKY, HOTY_CODY_DUSKY_POINTS);
                case BuildMart -> new Announcement(BUILD_MART, BUILD_MART_POINTS);
                case AceRace -> new Announcement(ACE_RACE, ACE_RACE_POINTS);
                case RiptideRush -> new Announcement(RIPTIDE_RUSH, RIPTIDE_RUSH_POINTS);
                case FrostbiteFrenzy -> new Announcement(FROSTBITE, FROSTBITE_POINTS);
                case FrostbiteConquest -> new Announcement(CONQUEST, CONQUEST_POINTS);
                case LaserBox -> new Announcement(LASER_BOX, LASER_BOX_POINTS);
                case CraftingFeast -> new Announcement(CRAFTING_FEAST, CRAFTING_FEAST_POINTS);
                case IAmNotARobot -> new Announcement(ROBOT, ROBOT_POINTS);
                case Dodgebolt, DragonEggCarnival, SulfurSoccer ->
                        throw new IllegalArgumentException("Finales have no schedule countdown");
            };
        }
    }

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

    void countdown(GameTypeEnum gameType, int round, int seconds) {
        showClock(gameType, round, seconds);
        if (seconds == COUNTDOWN_SECONDS)
            CoreMessages.sendMessageToAllPlayers(
                    CoreMessages.getMessage(
                            round == 1
                                    ? Announcement.forGame(gameType).introduction()
                                    : NEXT_ROUND_SOON));
        if (round == 1 && seconds == 5)
            CoreMessages.sendMessageToAllPlayers(
                    CoreMessages.getMessage(Announcement.forGame(gameType).points()));
    }

    /** Ordinary rounds and finales share clocks but have different announcement policies. */
    void showClock(GameTypeEnum gameType, int round, int seconds) {
        if (seconds <= 0) {
            clear(gameType);
            return;
        }
        String roundValue = String.valueOf(Math.max(1, round));
        String secondsValue = CoreMessages.bossBarTime(seconds);
        int totalRounds = roundCount.applyAsInt(gameType);
        String rawTitle =
                totalRounds > 1
                        ? MessageConfig.codeText(
                                "ux-p1.round-prep-total",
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
        int duration = COUNTDOWN_SECONDS;
        bar.setProgress(Math.max(0D, Math.min(1D, seconds / (double) duration)));
        Set<Player> online = new HashSet<>(Bukkit.getOnlinePlayers());
        for (Player current : new ArrayList<>(bar.getPlayers())) {
            if (!online.contains(current)) bar.removePlayer(current);
        }
        for (Player player : online) bar.addPlayer(player);
    }

    void clear(GameTypeEnum game) {
        var bar = bars.remove(game);
        if (bar != null) bar.removeAll();
    }

    void clear() {
        bars.values().forEach(BossBar::removeAll);
        bars.clear();
    }
}
