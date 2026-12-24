package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.manager.GameIntroductions;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.finale.FinaleArena;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.game.start.EventRoster;
import ink.ziip.championshipscore.core.game.start.FormalCapacityCheck;
import ink.ziip.championshipscore.core.game.start.StartTargets;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.test.TestTelemetryPublisher;
import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.core.world.template.MatchWorld;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.CommandSender;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/** A selection request owns both the asynchronous ranking result and its countdown. */
final class FinaleStart {
    private final RuntimePlugin plugin;
    private final ScheduleManager owner;
    final GameTypeEnum game;
    private final CommandSender requester;
    private final boolean forcePartialRoster;
    private BukkitTask clock;
    private ArenaLease lease;
    private MatchWorld template;

    MatchWorld world(ArenaSlot<?> area) {
        return area.getGameTypeEnum() == game && usesMap(area.getGameConfig().getConfigName())
                ? template
                : null;
    }

    private String map;
    private EventRoster roster;

    @Nullable
    EventRoster roster() {
        return roster;
    }

    boolean usesMap(String name) {
        return name.equalsIgnoreCase(map);
    }

    private int seconds;
    private boolean started;

    FinaleStart(
            RuntimePlugin plugin,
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
                                                            if (clock == null) cancel();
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
        var finalists = resolveFinalists(board, requestedRight, requestedLeft, requester);
        if (finalists == null) return;
        var right = finalists.right();
        var left = finalists.left();
        var required = FormalCapacityCheck.roster(List.of(right, left));
        var manager = plugin.getGameManager().getAreaManager(game);
        boolean explicit = requestedArea != null && !requestedArea.isBlank();
        var pool = FormalEventMapResolver.maps(plugin, game);
        if (pool.isEmpty()) pool = List.of(FinaleGameRegistry.definition(game).defaultArea());
        String area =
                explicit
                        ? requestedArea
                        : pool.stream()
                                .filter(
                                        name -> {
                                            var target = finaleArea(game, name);
                                            return target != null
                                                    && StartTargets.available(target)
                                                    && plugin.getPrepareSessionManager()
                                                            .canStart(game, name)
                                                    && required.assess(
                                                                    manager,
                                                                    game,
                                                                    name,
                                                                    ArenaSelection.all())
                                                            .fits();
                                        })
                                .findFirst()
                                .orElse(pool.getFirst());
        ArenaSlot<?> instance = finaleArea(game, area);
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
        var check = required.assess(manager, game, area, ArenaSelection.all());
        if (!explicit && !check.fits()) {
            CoreMessages.sendAdminError(requester, check.warning());
            return;
        }
        check.require(plugin, explicit ? requester::sendMessage : null);
        map = area;
        if (roster == null) roster = new EventRoster(List.of(right, left));
        if (!checkFinalists(right, left)) return;
        double r = pointsOf(board, right), l = pointsOf(board, left);
        var higherSeed = r >= l ? right : left;
        if (!(instance instanceof FinaleArena finale))
            throw new IllegalArgumentException(game.name());
        finale.announceFinalists(
                requester,
                area,
                right,
                left,
                higherSeed,
                Double.compare(r, l) == 0,
                forcePartialRoster);
        if (!owner.owns(this)) return;
        if (instance.hasPublishedTemplate())
            template = MatchWorld.acquire(plugin, List.of(instance.templateId()));
        else lease = instance.acquireArenaWorlds();
        var ready = template == null ? lease.ready() : template.ready();
        int duration = GameIntroductions.pacing(plugin).openingCountdownSeconds();
        seconds = duration;
        clock =
                plugin.getServer()
                        .getScheduler()
                        .runTaskTimer(
                                plugin,
                                () -> {
                                    if (!owner.owns(this)) return;
                                    try {
                                        if (!ready.isDone()) return;
                                        ready.join();
                                        owner.presentation().showClock(game, 1, seconds, duration);
                                        TestTelemetryPublisher.schedule(
                                                plugin, game, map, 1, 1, seconds, roster);
                                        if (seconds == duration) {
                                            List<String> intro = finale.finaleIntroduction();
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
                                        if (seconds == Math.min(5, duration)) {
                                            List<String> rules = finale.finaleRules();
                                            if (rules != null && !rules.isEmpty())
                                                CoreMessages.sendMessageToAllPlayers(
                                                        CoreMessages.getMessage(rules));
                                        }
                                        if (seconds-- != 0) return;
                                        if (!checkFinalists(right, left)) return;
                                        started =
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
                                                    finale.finaleStartFailure(forcePartialRoster));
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
        if (lease != null) lease.close();
        if (template != null) template.close();
        if (clock != null) {
            clock.cancel();
            clock = null;
            if (!started) TestTelemetryPublisher.publishFormalBotLobbyAll(plugin, "WAITING");
            owner.presentation().clear(game);
        }
    }

    private ArenaSlot<?> finaleArea(@NotNull GameTypeEnum gameType, @NotNull String area) {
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

    boolean skipCountdown() {
        if (clock == null || seconds < 0 || !owner.owns(this)) return false;
        seconds = 0;
        return true;
    }
}
