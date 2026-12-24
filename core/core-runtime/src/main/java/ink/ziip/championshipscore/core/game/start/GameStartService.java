package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.instance.GameRun;
import ink.ziip.championshipscore.core.game.instance.RunResult;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.schedule.FormalPairingScheduler;
import ink.ziip.championshipscore.core.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

/** Resolves the complete command request before invoking the game's existing start lifecycle. */
public final class GameStartService {
    public record Result(boolean started, String detail) {}

    private final RuntimePlugin plugin;
    private final Consumer<String> warning;

    public GameStartService(RuntimePlugin plugin) {
        this(plugin, ignored -> {});
    }

    public GameStartService(RuntimePlugin plugin, Consumer<String> warning) {
        this.plugin = plugin;
        this.warning = warning;
    }

    public List<ChampionshipTeam> resolveEventTeams(GameStartArguments arguments) {
        return validateRoster(
                arguments.game(), resolveTeamSelection(arguments, true), true, GameRunMode.EVENT);
    }

    private List<ChampionshipTeam> validateRoster(
            GameTypeEnum game,
            List<ChampionshipTeam> teams,
            boolean introduction,
            GameRunMode mode) {
        String failure =
                plugin.getGameManager().admission().validateTeams(game, teams, introduction, mode);
        if (failure != null) throw new IllegalArgumentException(failure);
        return teams;
    }

    /** Resolves team identities without admission, for the finale command's start/stop toggle. */
    public List<ChampionshipTeam> resolveTeamSelection(GameStartArguments arguments) {
        return resolveTeamSelection(arguments, false);
    }

    private List<ChampionshipTeam> resolveTeamSelection(
            GameStartArguments arguments, boolean event) {
        List<ChampionshipTeam> teams = new ArrayList<>();
        if (arguments.allTeams()) {
            teams.addAll(plugin.getTeamManager().getTeamList());
            teams.sort(Comparator.comparingInt(ChampionshipTeam::getId));
        } else {
            for (String name : arguments.teams()) {
                var team =
                        plugin.getTeamManager()
                                .getTeam(name.startsWith("#") ? name.substring(1) : name);
                if (team == null)
                    throw new IllegalArgumentException(
                            MessageConfig.codeText("games.common.start.unknown-team", name));
                teams.add(team);
            }
        }
        GameStartRules.validateTeamCount(arguments.game(), teams.size(), event);
        return List.copyOf(teams);
    }

    public CompletionStage<Result> startManual(GameStartArguments arguments) {
        return startManual(arguments, GameRunMode.GAME);
    }

    /** Starts through the normal topology and rollback surface with an explicit run mode. */
    public CompletionStage<Result> startManual(GameStartArguments arguments, GameRunMode runMode) {
        return startManual(arguments, runMode, null);
    }

    /** Starts with an already validated transient roster instead of resolving formal teams. */
    public CompletionStage<Result> startManual(
            GameStartArguments arguments,
            GameRunMode runMode,
            @Nullable List<ChampionshipTeam> explicitTeams) {
        return startManual(arguments, runMode, explicitTeams, null);
    }

    public CompletionStage<Result> startManual(
            GameStartArguments arguments,
            GameRunMode runMode,
            @Nullable List<ChampionshipTeam> explicitTeams,
            @Nullable BingoVariantRules variant) {
        try {
            if ((runMode == GameRunMode.TEST || runMode == GameRunMode.TEST_EVENT)
                    && !Boolean.TRUE.equals(CCConfig.TEST_ENABLED))
                throw new IllegalArgumentException("Game tests are disabled (test.enabled=false)");
            var game = arguments.game();
            if (game == GameTypeEnum.MineHunt)
                throw new IllegalArgumentException(
                        MessageConfig.codeText("games.MineHunt.daily-only"));
            if (!plugin.getGameManager().isGameEnabled(game))
                throw new IllegalArgumentException(
                        MessageConfig.codeText(
                                "games.common.start.game-disabled", game.commandName()));
            boolean event = runMode == GameRunMode.TEST_EVENT || runMode == GameRunMode.EVENT;
            if (explicitTeams != null)
                GameStartRules.validateTeamCount(game, explicitTeams.size(), event);
            var teams =
                    validateRoster(
                            game,
                            explicitTeams == null
                                    ? resolveTeamSelection(arguments, event)
                                    : List.copyOf(explicitTeams),
                            false,
                            runMode);
            var map = manualMap(arguments, runMode, teams);
            if (game == GameTypeEnum.Bingo) return startBingo(map.name(), runMode, teams, variant);
            boolean started = startLocal(game, map, map.arenas(), runMode, teams);
            return CompletableFuture.completedFuture(
                    new Result(
                            started,
                            started
                                    ? MessageConfig.codeText(
                                            "games.common.start.started", map.name(), teams.size())
                                    : MessageConfig.codeText(
                                            "games.common.start.requirements-unmet")));
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return CompletableFuture.completedFuture(new Result(false, failure.getMessage()));
        }
    }

    /** Runtime references stay within this launch. A formal plan retains only physical indices. */
    private record SelectedMap(
            String name, List<? extends ArenaSlot<?>> slots, ArenaSelection arenas) {
        ArenaSelection copies() {
            return new ArenaSelection(slots.stream().map(ArenaSlot<?>::getCopyIndex).toList());
        }
    }

    private SelectedMap manualMap(
            GameStartArguments arguments, GameRunMode mode, List<ChampionshipTeam> teams) {
        var game = arguments.game();
        if (game == GameTypeEnum.MineHunt)
            throw new IllegalArgumentException(MessageConfig.codeText("games.MineHunt.daily-only"));
        var manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.map-manager-missing"));
        var names = manager.getAreaNameList();
        if (arguments.map() != null) {
            String name =
                    names.stream()
                            .filter(arguments.map()::equalsIgnoreCase)
                            .findFirst()
                            .orElseThrow(
                                    () ->
                                            new IllegalArgumentException(
                                                    MessageConfig.codeText(
                                                            "games.common.start.map-missing",
                                                            arguments.map())));
            return select(manager, game, name, mode, teams, arguments.arenas(), true);
        }
        for (String name : names.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList()) {
            try {
                return select(manager, game, name, mode, teams, arguments.arenas(), false);
            } catch (IllegalArgumentException unavailable) {
                // Automatic selection may try the next published map.
            }
        }
        throw new IllegalArgumentException(
                MessageConfig.codeText("games.common.start.no-free-map"));
    }

    private SelectedMap select(
            ArenaSlotManager<?, ?> manager,
            GameTypeEnum game,
            String map,
            GameRunMode mode,
            List<ChampionshipTeam> teams,
            ArenaSelection arenas,
            boolean explicit) {
        int teamCount = teams.size();
        manager.demandMap(map);
        if (!plugin.getPrepareSessionManager().canStart(game, map, mode))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.map-not-ready", map));
        if (mode == GameRunMode.GAME || mode == GameRunMode.EVENT) {
            var check = FormalCapacityCheck.roster(teams).assess(manager, game, map, arenas);
            check.require(plugin, explicit ? warning : null);
            arenas = check.arenas();
            if (explicit && !check.fits() && game.internalArenas())
                arenas = arenas.withCapacityOverride();
            if (explicit && game.pairedCopies()) {
                int copies =
                        arenas.isExplicit()
                                ? arenas.indices().size()
                                : manager.getMapInstances(map).size();
                teamCount = Math.min(teamCount, 2 * copies);
            }
        }
        if (game == GameTypeEnum.Bingo) {
            arenas.resolve(1);
            return new SelectedMap(map, List.of(), arenas);
        }
        var targets = plugin.getGameManager().admission().targets(mode);
        return new SelectedMap(
                map,
                mode == GameRunMode.EVENT || mode == GameRunMode.TEST_EVENT
                        ? targets.forEvent(game, manager.getMapInstances(map), teamCount, arenas)
                        : targets.forGame(game, manager.getMapInstances(map), teamCount, arenas),
                arenas);
    }

    private boolean startLocal(
            GameTypeEnum game,
            SelectedMap map,
            ArenaSelection arenas,
            GameRunMode mode,
            List<ChampionshipTeam> teams) {
        var admission = plugin.getGameManager().admission();
        return switch (GameStartRules.topology(game)) {
            case PAIRED_COPIES -> {
                if (teams.size() % 2 != 0) {
                    // The test orchestrator owns its round clock and settlement.
                    var draw = FormalPairingScheduler.roundRobin(teams, teams.size());
                    var pending = plugin.getTestSessionManager();
                    int number =
                            mode == GameRunMode.EVENT
                                    ? plugin.getScheduleManager().roundNumber(game)
                                    : pending == null ? 1 : pending.pendingRoundNumber();
                    var round = draw.get(Math.floorMod(number - 1, draw.size()));
                    var started =
                            admission.startPaired(
                                    game, map.name(), round, map.copies(), false, mode);
                    if (started == null) yield false;
                    plugin.getGameManager()
                            .getSpectatorManager()
                            .routes()
                            .watchBye(
                                    started.getFirst(),
                                    FormalPairingScheduler.bye(teams, round).getMembers());
                    yield true;
                }
                var pairs =
                        StartAllocation.pair(teams).stream()
                                .map(pair -> new TwoVTwoVector(pair.first(), pair.second()))
                                .toList();
                yield startPairs(game, map, pairs, mode);
            }
            case PAIRED_FINAL ->
                    admission.startFinale(
                            game,
                            map.name(),
                            teams.getFirst(),
                            teams.get(1),
                            teams.getFirst(),
                            false,
                            false,
                            mode);
            case MULTI_TEAM -> {
                var multi = map.slots().getFirst();
                if (multi.paired())
                    throw new IllegalArgumentException(
                            MessageConfig.codeText("games.common.start.multi-team-required"));
                yield admission.startMulti(
                        game, multi, false, mode, teams, internalSelection(game, arenas));
            }
        };
    }

    private static ArenaSelection internalSelection(GameTypeEnum game, ArenaSelection arenas) {
        return GameStartRules.internalArenas(game) ? arenas : ArenaSelection.all();
    }

    private CompletionStage<Result> startBingo(
            String map,
            GameRunMode mode,
            List<ChampionshipTeam> teams,
            @Nullable BingoVariantRules variant) {
        var admission = plugin.getGameManager().admission();
        var start =
                variant == null || variant.equals(BingoVariantRules.FIXED_POINTS)
                        ? admission.startBingo(map, false, mode, teams)
                        : admission.startBingo(map, false, mode, teams, variant);
        return start.handle(
                (started, failure) -> {
                    if (failure != null)
                        return new Result(
                                false, MessageConfig.codeText("games.common.start.bingo-failed"));
                    if (!Boolean.TRUE.equals(started))
                        return new Result(
                                false, MessageConfig.codeText("games.common.start.bingo-rejected"));
                    return new Result(
                            true, MessageConfig.codeText("games.common.start.bingo-started", map));
                });
    }

    public RoundMap planMap(
            GameTypeEnum game, String map, List<ChampionshipTeam> teams, ArenaSelection arenas) {
        return planMap(game, map, teams, arenas, false);
    }

    public RoundMap planMap(
            GameTypeEnum game,
            String map,
            List<ChampionshipTeam> teams,
            ArenaSelection arenas,
            boolean explicit) {
        var manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.map-manager-missing"));
        var selected = select(manager, game, map, GameRunMode.EVENT, teams, arenas, explicit);
        if (game == GameTypeEnum.Bingo) {
            if (!plugin.getGameManager()
                    .admission()
                    .canStartBingo(map, true, GameRunMode.EVENT, teams))
                throw new IllegalArgumentException(
                        MessageConfig.codeText("games.common.start.bingo-unavailable"));
            return RoundMap.single(map);
        }
        return new RoundMap(map, selected.copies(), internalSelection(game, selected.arenas()));
    }

    /** Oversubscribed explicit maps reuse copies only after the previous batch restored. */
    private boolean startPairs(
            GameTypeEnum game, SelectedMap map, List<TwoVTwoVector> pairs, GameRunMode mode) {
        int end = Math.min(map.slots().size(), pairs.size());
        var started =
                plugin.getGameManager()
                        .admission()
                        .startPaired(
                                game, map.name(), pairs.subList(0, end), map.copies(), false, mode);
        if (started == null) return false;
        if (end < pairs.size()) {
            var restored =
                    started.stream()
                            .map(ArenaSlot::currentRun)
                            .map(GameStartService::restoredNormally)
                            .toList();
            var remaining = List.copyOf(pairs.subList(end, pairs.size()));
            var roster =
                    new EventRoster(
                            remaining.stream()
                                    .flatMap(
                                            pair ->
                                                    java.util.stream.Stream.of(
                                                            pair.getTeamOne(), pair.getTeamTwo()))
                                    .toList());
            CompletableFuture.allOf(restored.toArray(CompletableFuture[]::new))
                    .whenComplete(
                            (ignored, failure) -> {
                                if (failure != null) {
                                    plugin.getLogger()
                                            .log(
                                                    java.util.logging.Level.SEVERE,
                                                    "Paired batch restoration failed",
                                                    failure);
                                    return;
                                }
                                if (!plugin.isEnabled()
                                        || !restored.stream().allMatch(CompletableFuture::join))
                                    return;
                                plugin.getServer()
                                        .getScheduler()
                                        .runTask(
                                                plugin,
                                                () -> {
                                                    var manager =
                                                            plugin.getGameManager()
                                                                    .getAreaManager(game);
                                                    if (manager == null
                                                            || !manager.getMapInstances(map.name())
                                                                    .containsAll(map.slots())
                                                            || !roster.unchanged()
                                                            || !startPairs(
                                                                    game, map, remaining, mode))
                                                        plugin.getLogger()
                                                                .warning(
                                                                        "Could not admit next"
                                                                                + " paired batch "
                                                                                + map.name());
                                                });
                            });
        }
        return true;
    }

    private static CompletableFuture<Boolean> restoredNormally(GameRun run) {
        return run.result()
                .thenCombine(
                        run.restoration(),
                        (result, ok) -> Boolean.TRUE.equals(ok) && result == RunResult.FINISHED);
    }
}
