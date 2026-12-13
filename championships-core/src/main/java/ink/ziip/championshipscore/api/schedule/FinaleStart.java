package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.start.EventRoster;
import ink.ziip.championshipscore.api.game.start.StartTargets;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.EventMessages;
import ink.ziip.championshipscore.configuration.config.message.ScheduleMessageConfig;
import ink.ziip.championshipscore.configuration.config.message.SulfurSoccerMessages;
import ink.ziip.championshipscore.presentation.text.CoreMessages;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import org.bukkit.command.CommandSender;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/** A selection request owns both the asynchronous ranking result and its countdown. */
final class FinaleStart {
    private final ChampionshipsCore plugin;
    private final ScheduleManager owner;
    final GameTypeEnum game;
    private final CommandSender requester;
    private final boolean forcePartialRoster;
    private BukkitTask clock;
    private String map;
    private EventRoster roster;

    @Nullable
    EventRoster roster() {
        return roster;
    }

    boolean usesMap(String name) {
        return name.equalsIgnoreCase(map);
    }

    private int seconds = RoundPresentation.COUNTDOWN_SECONDS;

    FinaleStart(
            ChampionshipsCore plugin,
            ScheduleManager owner,
            GameTypeEnum game,
            CommandSender requester,
            boolean forcePartialRoster) {
        this.plugin = plugin;
        this.owner = owner;
        this.game = game;
        this.requester = requester;
        this.forcePartialRoster = forcePartialRoster;
    }

    void select(
            String requestedArea, ChampionshipTeam requestedRight, ChampionshipTeam requestedLeft) {
        try {
            if (requestedRight != null && requestedLeft != null) {
                roster = new EventRoster(List.of(requestedRight, requestedLeft));
                if (!checkFinalists(requestedRight, requestedLeft)) {
                    cancel();
                    return;
                }
            }
            plugin.getRankManager()
                    .freshTeamLeaderboard()
                    .whenComplete(
                            (board, error) -> {
                                if (!owner.owns(this)) return;
                                try {
                                    plugin.getServer()
                                            .getScheduler()
                                            .runTask(
                                                    plugin,
                                                    () -> {
                                                        if (!owner.owns(this)) return;
                                                        try {
                                                            if (error != null) {
                                                                fail(error);
                                                                return;
                                                            }
                                                            prepare(
                                                                    board,
                                                                    requestedArea,
                                                                    requestedRight,
                                                                    requestedLeft);
                                                        } catch (RuntimeException ex) {
                                                            fail(ex);
                                                        } finally {
                                                            if (clock == null) owner.release(this);
                                                        }
                                                    });
                                } catch (RuntimeException rejected) {
                                    owner.release(this);
                                    plugin.getLogger()
                                            .log(
                                                    java.util.logging.Level.SEVERE,
                                                    "Finale dispatch failed",
                                                    rejected);
                                }
                            });
        } catch (RuntimeException error) {
            fail(error);
        }
    }

    private void fail(Throwable error) {
        if (!owner.owns(this)) return;
        cancel();
        plugin.getLogger()
                .log(
                        java.util.logging.Level.SEVERE,
                        "Unable to prepare finale " + game.name(),
                        error);
        CoreMessages.sendAdminError(
                requester, EventMessages.SCHEDULE_FINALE_AUTO_FINALISTS_UNAVAILABLE);
    }

    private void prepare(
            List<Map.Entry<ChampionshipTeam, Double>> board,
            String requestedArea,
            ChampionshipTeam requestedRight,
            ChampionshipTeam requestedLeft) {
        String configured =
                FormalEventMapResolver.maps(plugin, game).stream().findFirst().orElse(null);
        String area =
                requestedArea != null && !requestedArea.isBlank()
                        ? requestedArea
                        : configured != null
                                ? configured
                                : FinaleGameRegistry.definition(game).defaultArea();
        BaseGameInstance instance = finaleArea(game, area);
        if (instance == null
                || !StartTargets.available(instance)
                || !plugin.getPrepareSessionManager().canStart(game, area)) {
            CoreMessages.sendAdminError(
                    requester,
                    MessageTemplate.render(
                            EventMessages.SCHEDULE_FINALE_MAP_UNAVAILABLE,
                            Map.of("%game%", game.toString(), "%map%", area)));
            return;
        }
        map = area;
        var finalists = resolveFinalists(board, requestedRight, requestedLeft, requester);
        if (finalists == null) return;
        var right = finalists.right();
        var left = finalists.left();
        if (roster == null) roster = new EventRoster(List.of(right, left));
        if (!checkFinalists(right, left)) return;
        double r = pointsOf(board, right), l = pointsOf(board, left);
        var higherSeed = r >= l ? right : left;
        switch (game) {
            case Dodgebolt -> {
                if (Double.compare(r, l) == 0)
                    CoreMessages.sendAdminInfo(
                            requester, EventMessages.SCHEDULE_FINALE_DODGEBOLT_TIE_SEED);
                CoreMessages.sendAdminSuccess(
                        requester,
                        (forcePartialRoster
                                        ? EventMessages.SCHEDULE_FINALE_DODGEBOLT_SCHEDULED_FORCED
                                        : EventMessages.SCHEDULE_FINALE_DODGEBOLT_SCHEDULED)
                                .replace("%right%", right.getColoredName())
                                .replace("%left%", left.getColoredName())
                                .replace("%map%", area));
                CoreMessages.sendMessageToAllPlayers(
                        MessageTemplate.render(
                                EventMessages.SCHEDULE_FINALE_DODGEBOLT_ANNOUNCEMENT,
                                Map.of(
                                        "%right%",
                                        right.getColoredName(),
                                        "%left%",
                                        left.getColoredName(),
                                        "%first%",
                                        higherSeed.getColoredName())));
            }
            case DragonEggCarnival -> {
                CoreMessages.sendAdminSuccess(
                        requester,
                        MessageTemplate.render(
                                EventMessages.SCHEDULE_FINALE_DRAGON_EGG_SCHEDULED,
                                Map.of(
                                        "%right%",
                                        right.getColoredName(),
                                        "%left%",
                                        left.getColoredName(),
                                        "%map%",
                                        area)));
            }
            case SulfurSoccer -> {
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
            default -> throw new IllegalArgumentException(game.name());
        }
        if (!owner.owns(this)) return;
        clock =
                plugin.getServer()
                        .getScheduler()
                        .runTaskTimer(
                                plugin,
                                () -> {
                                    if (!owner.owns(this)) return;
                                    try {
                                        owner.presentation().showClock(game, 1, seconds);
                                        if (seconds == RoundPresentation.COUNTDOWN_SECONDS) {
                                            List<String> intro =
                                                    switch (game) {
                                                        case DragonEggCarnival ->
                                                                ScheduleMessageConfig
                                                                        .DRAGON_EGG_CARNIVAL;
                                                        case Dodgebolt ->
                                                                ScheduleMessageConfig.DODGEBOLT;
                                                        case SulfurSoccer ->
                                                                ScheduleMessageConfig.SULFUR_SOCCER;
                                                        default -> null;
                                                    };
                                            if (intro != null && !intro.isEmpty())
                                                CoreMessages.sendMessageToAllPlayers(
                                                        CoreMessages.getMessage(intro)
                                                                .replace(
                                                                        "%team%",
                                                                        right.getColoredName())
                                                                .replace(
                                                                        "%rival%",
                                                                        left.getColoredName()));
                                        }
                                        if (seconds == 5) {
                                            List<String> rules =
                                                    switch (game) {
                                                        case DragonEggCarnival ->
                                                                ScheduleMessageConfig
                                                                        .DRAGON_EGG_CARNIVAL_POINTS;
                                                        case Dodgebolt ->
                                                                ScheduleMessageConfig
                                                                        .DODGEBOLT_POINTS;
                                                        case SulfurSoccer ->
                                                                ScheduleMessageConfig
                                                                        .SULFUR_SOCCER_POINTS;
                                                        default -> null;
                                                    };
                                            if (rules != null && !rules.isEmpty())
                                                CoreMessages.sendMessageToAllPlayers(
                                                        CoreMessages.getMessage(rules));
                                        }
                                        if (seconds-- != 0) return;
                                        if (!checkFinalists(right, left)) return;
                                        boolean started =
                                                finaleArea(game, area) == instance
                                                        && plugin.getGameManager()
                                                                .admission()
                                                                .startFinale(
                                                                        game,
                                                                        area,
                                                                        right,
                                                                        left,
                                                                        higherSeed,
                                                                        true,
                                                                        forcePartialRoster,
                                                                        GameRunMode.EVENT);
                                        if (!started)
                                            CoreMessages.sendAdminError(
                                                    requester,
                                                    switch (game) {
                                                        case Dodgebolt ->
                                                                forcePartialRoster
                                                                        ? EventMessages
                                                                                .SCHEDULE_FINALE_DODGEBOLT_FORCED_START_FAILED
                                                                        : EventMessages
                                                                                .SCHEDULE_FINALE_DODGEBOLT_START_FAILED;
                                                        case DragonEggCarnival ->
                                                                EventMessages
                                                                        .SCHEDULE_FINALE_DRAGON_EGG_START_FAILED;
                                                        case SulfurSoccer ->
                                                                SulfurSoccerMessages
                                                                        .SULFUR_SOCCER_START_FAILED;
                                                        default ->
                                                                EventMessages
                                                                        .SCHEDULE_FINALE_START_NOT_IMPLEMENTED;
                                                    });
                                    } catch (RuntimeException failure) {
                                        fail(failure);
                                    } finally {
                                        if (seconds < 0) cancel();
                                    }
                                },
                                0L,
                                20L);
    }

    void cancel() {
        owner.release(this);
        if (clock != null) {
            clock.cancel();
            clock = null;
            owner.presentation().clear(game);
        }
    }

    private BaseGameInstance finaleArea(@NotNull GameTypeEnum gameType, @NotNull String area) {
        var manager = plugin.getGameManager().getAreaManager(gameType);
        return manager == null ? null : manager.getArea(area);
    }

    @Nullable
    private Finalists resolveFinalists(
            @NotNull List<Map.Entry<ChampionshipTeam, Double>> leaderboard,
            ChampionshipTeam requestedRight,
            ChampionshipTeam requestedLeft,
            @NotNull CommandSender requester) {
        ChampionshipTeam right = requestedRight;
        ChampionshipTeam left = requestedLeft;
        if (right == null || left == null) {
            if (leaderboard.size() < 2) {
                CoreMessages.sendAdminError(
                        requester, EventMessages.SCHEDULE_FINALE_AUTO_FINALISTS_UNAVAILABLE);
                return null;
            }
            if (leaderboard.size() > 2
                    && Double.compare(leaderboard.get(1).getValue(), leaderboard.get(2).getValue())
                            == 0) {
                CoreMessages.sendAdminError(
                        requester, EventMessages.SCHEDULE_FINALE_TIE_BREAK_REQUIRED);
                return null;
            }
            right = leaderboard.get(0).getKey();
            left = leaderboard.get(1).getKey();
        }
        if (right.equals(left)) {
            CoreMessages.sendAdminError(requester, EventMessages.SCHEDULE_FINALE_TEAMS_MUST_DIFFER);
            return null;
        }
        return new Finalists(right, left);
    }

    private boolean checkFinalists(ChampionshipTeam right, ChampionshipTeam left) {
        var teams = plugin.getTeamManager();
        if (!roster.unchanged()
                || teams.getTeam(right.getName()) != right
                || teams.getTeam(left.getName()) != left) {
            CoreMessages.sendAdminError(
                    requester, EventMessages.SCHEDULE_FINALE_AUTO_FINALISTS_UNAVAILABLE);
            return false;
        }
        String failure =
                plugin.getGameManager()
                        .admission()
                        .validateEventFinalists(game, right, left, forcePartialRoster);
        if (failure == null) return true;
        CoreMessages.sendAdminError(requester, failure);
        return false;
    }

    private static double pointsOf(
            List<Map.Entry<ChampionshipTeam, Double>> leaderboard, ChampionshipTeam team) {
        for (Map.Entry<ChampionshipTeam, Double> entry : leaderboard) {
            if (entry.getKey().equals(team)) return entry.getValue();
        }
        return 0D;
    }

    private record Finalists(@NotNull ChampionshipTeam right, @NotNull ChampionshipTeam left) {}
}
