package ink.ziip.championshipscore.core.game.manager;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleArena;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.finale.FinaleRoster;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.game.start.GameStartRules;
import ink.ziip.championshipscore.core.game.start.RoundMap;
import ink.ziip.championshipscore.core.game.start.StartTargets;
import ink.ziip.championshipscore.core.game.start.SubArenaSupport;
import ink.ziip.championshipscore.core.game.start.TeamLimits;
import ink.ziip.championshipscore.core.game.world.LocalWorldGame;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.bingo.BingoStartRequest;
import ink.ziip.championshipscore.spi.game.world.WorldStartRequest;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Validates candidate rosters and publishes only the seats actually admitted by an arena. */
public class GameAdmission {
    private final GameManager games;

    protected GameAdmission(GameManager games) {
        this.games = games;
    }

    boolean localWorldReady(WorldStartRequest<ChampionshipTeam> request) {
        return games.getAreaManager(request.game()) instanceof LocalWorldGame local
                && local.localWorldReady();
    }

    synchronized boolean startLocalWorld(WorldStartRequest<ChampionshipTeam> request) {
        if (!(games.getAreaManager(request.game()) instanceof LocalWorldGame local)) return false;
        return local.startLocalWorld(
                request,
                area ->
                        startMulti(
                                request.game(),
                                area,
                                request.showIntroduction(),
                                request.runMode(),
                                request.teams().isEmpty()
                                        ? startTeams(request.game(), request.runMode())
                                        : request.teams(),
                                ArenaSelection.all()));
    }

    public synchronized boolean startFinale(
            @NotNull GameTypeEnum gameTypeEnum,
            @NotNull String area,
            @NotNull ChampionshipTeam rightChampionshipTeam,
            @NotNull ChampionshipTeam leftChampionshipTeam,
            @Nullable ChampionshipTeam higherSeed,
            boolean showIntroduction,
            boolean forcePartialRoster,
            @NotNull GameRunMode runMode) {
        if (!FinaleGameRegistry.isRegistered(gameTypeEnum) || !games.isGameEnabled(gameTypeEnum))
            return false;
        if (forcePartialRoster
                && !FinaleGameRegistry.definition(gameTypeEnum).supportsPartialRoster())
            return false;
        if (!games.core().getPrepareSessionManager().canStart(gameTypeEnum, area)) return false;
        FinaleRoster readiness =
                runMode != GameRunMode.DAILY
                        ? FinaleRoster.capture(
                                gameTypeEnum,
                                rightChampionshipTeam,
                                leftChampionshipTeam,
                                forcePartialRoster)
                        : null;
        var finalists = List.of(rightChampionshipTeam, leftChampionshipTeam);
        if (validateFinalists(gameTypeEnum, finalists, showIntroduction, runMode, readiness)
                != null) return false;
        boolean usePartialRoster = forcePartialRoster && readiness != null;

        ArenaSlotManager<?, ?> manager = games.getAreaManager(gameTypeEnum);
        if (manager == null) return false;
        var teamArea = manager.getArea(area);
        if (!(teamArea instanceof FinaleArena finale)
                || teamArea.getGameStageEnum() != GameStageEnum.WAITING) return false;
        if (finale.requiresSeed()
                && !rightChampionshipTeam.equals(higherSeed)
                && !leftChampionshipTeam.equals(higherSeed)) return false;
        boolean started = false;
        finale.prepareSeed(higherSeed);
        try {
            started =
                    startLocal(
                            teamArea,
                            runMode,
                            showIntroduction,
                            finalists,
                            ArenaSelection.all(),
                            () ->
                                    finale.startFinalists(
                                            rightChampionshipTeam,
                                            leftChampionshipTeam,
                                            usePartialRoster
                                                    ? readiness.participants()
                                                    : Set.of()));
            return started;
        } finally {
            if (!started) finale.prepareSeed(null);
        }
    }

    /**
     * Starts an explicitly selected runtime slot, used by same-map DAILY replicas such as Ace Race.
     */
    public synchronized boolean startMulti(
            @NotNull GameTypeEnum gameTypeEnum,
            @NotNull ArenaSlot<?> singleTeamArea,
            boolean showIntroduction,
            @NotNull GameRunMode runMode,
            @NotNull List<ChampionshipTeam> championshipTeams,
            ArenaSelection selection) {
        if (!games.isGameEnabled(gameTypeEnum)
                || singleTeamArea.paired()
                || singleTeamArea.getGameTypeEnum() != gameTypeEnum
                || singleTeamArea.getGameStageEnum() != GameStageEnum.WAITING) return false;
        String mapName = singleTeamArea.getGameConfig().getConfigName();
        if (!games.core().getPrepareSessionManager().canStart(gameTypeEnum, mapName)) return false;
        if (validateTeams(gameTypeEnum, championshipTeams, showIntroduction, runMode) != null)
            return false;
        return startLocal(
                singleTeamArea,
                runMode,
                showIntroduction,
                championshipTeams,
                selection,
                () -> singleTeamArea.tryStartGame(championshipTeams));
    }

    private List<ChampionshipTeam> startTeams(GameTypeEnum game, GameRunMode mode) {
        return mode == GameRunMode.EVENT && games.core().getScheduleManager() != null
                ? games.core().getScheduleManager().participatingTeams(game)
                : games.core().getTeamManager().getTeamList();
    }

    /**
     * Public-play Bingo entry that carries an explicit transient roster through local or remote
     * execution.
     */
    public CompletionStage<Boolean> startBingo(
            @NotNull String area,
            boolean showIntroduction,
            @NotNull GameRunMode runMode,
            @NotNull List<ChampionshipTeam> teams) {
        if (teams.isEmpty()) return CompletableFuture.completedFuture(false);
        return games.getWorldExecutionRouter()
                .start(new BingoStartRequest<>(area, showIntroduction, runMode, teams));
    }

    public CompletionStage<Boolean> startBingo(
            @NotNull String area,
            boolean showIntroduction,
            @NotNull GameRunMode runMode,
            @NotNull List<ChampionshipTeam> teams,
            @NotNull ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules variant) {
        if (teams.isEmpty()) return CompletableFuture.completedFuture(false);
        return games.getWorldExecutionRouter()
                .start(new BingoStartRequest<>(area, showIntroduction, runMode, teams, variant));
    }

    public CompletionStage<Boolean> startEventRound(
            GameTypeEnum game, RoundMap target, boolean introduction) {
        var teams = startTeams(game, GameRunMode.EVENT);
        if (game == GameTypeEnum.Bingo)
            return games.getWorldExecutionRouter()
                    .start(
                            new BingoStartRequest<>(
                                    target.name(), introduction, GameRunMode.EVENT, teams));
        var slot = findAvailableMultiTeamInstance(game, target);
        return CompletableFuture.completedFuture(
                slot != null
                        && startMulti(
                                game,
                                slot,
                                introduction,
                                GameRunMode.EVENT,
                                teams,
                                target.arenas()));
    }

    /** Both DAILY slot counts and starts must skip reserved and recovering local arenas. */
    public boolean isDailyCandidate(ArenaSlot<?> area) {
        return StartTargets.available(area)
                && allowedCopy(area, GameRunMode.DAILY)
                && games.core().getDailyManager().session(area) == null
                && games.core()
                        .getPrepareSessionManager()
                        .canStart(area.getGameTypeEnum(), area.getGameConfig().getConfigName());
    }

    private boolean allowedCopy(ArenaSlot<?> instance, GameRunMode mode) {
        var schedules = games.core().getScheduleManager();
        return mode == GameRunMode.EVENT
                || schedules == null
                || !schedules.reservesCopy(
                        instance.getGameTypeEnum(),
                        instance.getGameConfig().getConfigName(),
                        instance.getCopyIndex());
    }

    /** Preserve physical numbering even when the last copy is reserved. */
    public StartTargets targets(GameRunMode mode) {
        return new StartTargets(area -> allowedCopy(area, mode));
    }

    public boolean canStartBingo(
            @NotNull String area, boolean showIntroduction, @NotNull GameRunMode runMode) {
        return games.getWorldExecutionRouter()
                .canStart(
                        new BingoStartRequest<>(
                                area,
                                showIntroduction,
                                runMode,
                                startTeams(GameTypeEnum.Bingo, runMode)));
    }

    public boolean canStartBingo(
            String map, boolean introduction, GameRunMode mode, List<ChampionshipTeam> teams) {
        return games.getWorldExecutionRouter()
                .canStart(new BingoStartRequest<>(map, introduction, mode, teams));
    }

    /** Recheck the planned copy with the current round's preparation permit. */
    @Nullable
    private ArenaSlot<?> findAvailableMultiTeamInstance(GameTypeEnum game, RoundMap target) {
        var manager = games.getAreaManager(game);
        var round = contextFor(game, GameRunMode.EVENT);
        if (manager == null || round == null) return null;
        var daily = games.core().getDailyManager();
        return manager.getMapInstances(target.name()).stream()
                .filter(slot -> !slot.paired())
                .filter(
                        instance ->
                                !instance.isDisposed()
                                        && instance.getGameStageEnum() == GameStageEnum.WAITING
                                        && instance.mayStart(round))
                .filter(instance -> target.copies().indices().contains(instance.getCopyIndex()))
                .filter(instance -> daily == null || daily.session(instance) == null)
                .findFirst()
                .orElse(null);
    }

    /** Starts copy-based pairings through one validation, ownership and rollback contract. */
    public synchronized @Nullable List<ArenaSlot<?>> startPaired(
            @NotNull GameTypeEnum game,
            @NotNull String map,
            @NotNull List<TwoVTwoVector> pairs,
            @NotNull ArenaSelection arenaSelection,
            boolean introduction,
            @NotNull GameRunMode mode) {
        return new PairedGameStart(games.core(), games)
                .start(game, map, pairs, arenaSelection, introduction, mode);
    }

    @Nullable
    GameExecutionContext contextFor(GameTypeEnum game, GameRunMode mode) {
        if (mode != GameRunMode.EVENT || FinaleGameRegistry.isRegistered(game))
            return GameExecutionContext.forRunMode(mode);
        return games.core().getScheduleManager().formalRound(game);
    }

    /** All single-slot starts share admission, ownership publication and rollback. */
    private boolean startLocal(
            ArenaSlot<?> instance,
            GameRunMode mode,
            boolean introduction,
            Collection<ChampionshipTeam> teams,
            ArenaSelection selection,
            java.util.function.BooleanSupplier start) {
        GameTypeEnum game = instance.getGameTypeEnum();
        var context = contextFor(game, mode);
        if (context == null) return false;
        var attempt = new LocalStart(instance, teams, introduction, context);
        try {
            if (attempt.start(selection, start)) {
                attempt.claim();
                games.getSpectatorManager().routes().focusOn(instance);
                return true;
            }
        } catch (RuntimeException failure) {
            try {
                attempt.rollback();
            } catch (RuntimeException cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        attempt.rollback();
        return false;
    }

    /** A single map and each copy in a batch use the same ownership boundary. */
    final class LocalStart {
        private final ArenaSlot<?> area;
        private final Collection<ChampionshipTeam> teams;
        private final boolean introduction;
        private final GameExecutionContext context;
        private java.util.function.BooleanSupplier current;
        private ParticipantRegistry.Admission admission;

        LocalStart(
                ArenaSlot<?> area,
                Collection<ChampionshipTeam> teams,
                boolean introduction,
                GameExecutionContext context) {
            this.area = area;
            this.teams = List.copyOf(teams);
            this.introduction = introduction;
            this.context = context;
        }

        boolean start(ArenaSelection selection, java.util.function.BooleanSupplier start) {
            if (area.isDisposed()
                    || area.getGameStageEnum() != GameStageEnum.WAITING
                    || !allowedCopy(area, context.runMode())
                    || (!games.core()
                            .getPrepareSessionManager()
                            .canStart(area.getGameTypeEnum(), area.getGameConfig().getConfigName()))
                    || !area.mayStart(context)
                    || !games.isRegisteredRuntimeInstance(area)
                    || games.participants.current(area) != null) return false;
            boolean internal = GameStartRules.internalArenas(area.getGameTypeEnum());
            current = area.currentRunGuard();
            if (internal) {
                var selected = SubArenaSupport.resolve(area, selection, teams.size());
                SubArenaSupport.validate(
                        area,
                        selected,
                        selection.capacityOverride() ? selected.size() : teams.size());
                if (!selection.capacityOverride()) selection = ArenaSelection.explicit(selected);
            }
            // Daily slots may narrow the automatic selection when they enter daily mode.
            if (internal && context.runMode() == GameRunMode.DAILY)
                area.prepareArenaSelection(selection);
            area.prepareRunMode(context.runMode());
            area.applyExecutionContext(context);
            current = area.currentRunGuard();
            if (internal && context.runMode() != GameRunMode.DAILY)
                area.prepareArenaSelection(selection);
            area.setIntroductionEnabledForNextStart(introduction);
            return start.getAsBoolean() && current.getAsBoolean();
        }

        void claim() {
            admission = claimStart(area, teams, introduction, context);
        }

        void rollback() {
            if (current == null
                    || !current.getAsBoolean()
                    || games.participants.current(area) != admission) return;
            rollbackClaim(area, admission);
            if (area.getGameStageEnum() != GameStageEnum.WAITING) area.abortAndReset();
            if (current.getAsBoolean() && area.getGameStageEnum() == GameStageEnum.WAITING) {
                area.prepareRunMode(GameRunMode.GAME);
                area.prepareArenaSelection(ArenaSelection.auto());
            }
        }
    }

    /** Use the actual admitted roster, including partial finales and explicit subsets. */
    ParticipantRegistry.Admission claimStart(
            ArenaSlot<?> instance,
            Collection<ChampionshipTeam> teams,
            boolean introduction,
            GameExecutionContext context) {
        if (context.ownerSessionId() != null
                && !context.equals(contextFor(instance.getGameTypeEnum(), instance.getRunMode())))
            throw new IllegalStateException("Formal schedule changed during admission");
        instance.applyExecutionContext(context);
        var roster = List.copyOf(instance.getParticipantUniqueIds());
        for (UUID id : roster) games.removeSpectator(id);
        var admission = games.participants.claim(instance, teams, roster, introduction);
        try {
            roster.forEach(CoreMessages::clearFeedback);
            if (context.test()) games.core().getTestSessionManager().track(instance, teams);

            for (UUID id : roster) {
                var previous = admission.previous(id);
                if (previous != null)
                    games.getSpectatorManager().transferParticipant(id, previous, instance);
            }
            for (UUID id : roster) {
                games.core().getVisibilityManager().reconcilePlayer(id);
                if (games.core().getSidebarManager() != null) {
                    Player player = Bukkit.getPlayer(id);
                    if (player != null) games.core().getSidebarManager().invalidate(player);
                }
            }
            if (instance.isFormalEventRun()
                    && !FinaleGameRegistry.isRegistered(instance.getGameTypeEnum()))
                games.core().getScheduleManager().track(instance);
            return admission;
        } catch (RuntimeException failure) {
            rollbackClaim(instance, admission);
            throw failure;
        }
    }

    private void rollbackClaim(ArenaSlot<?> area, ParticipantRegistry.Admission admission) {
        for (UUID id : games.participants.release(admission, ParticipantRegistry.Exit.ROLLBACK)) {
            CoreMessages.clearFeedback(id);
            var previous = admission.previous(id);
            if (previous != null)
                games.getSpectatorManager().transferParticipant(id, area, previous);
        }
    }

    public @Nullable String validateEventFinalists(
            GameTypeEnum game, ChampionshipTeam right, ChampionshipTeam left, boolean partial) {
        return validateFinalists(
                game,
                List.of(right, left),
                true,
                GameRunMode.EVENT,
                FinaleRoster.capture(game, right, left, partial));
    }

    private @Nullable String validateFinalists(
            GameTypeEnum game,
            List<ChampionshipTeam> finalists,
            boolean introduction,
            GameRunMode mode,
            @Nullable FinaleRoster readiness) {
        if (readiness != null && readiness.failure() != null) return readiness.failure();
        return validateRoster(
                game,
                finalists,
                introduction,
                mode,
                team -> {
                    if (readiness == null) return team.getMembers();
                    return team == finalists.getFirst() ? readiness.right() : readiness.left();
                });
    }

    public @Nullable String validateTeams(
            GameTypeEnum game,
            List<ChampionshipTeam> teams,
            boolean introduction,
            GameRunMode mode) {
        String failure =
                validateRoster(game, teams, introduction, mode, ChampionshipTeam::getMembers);
        if (failure != null) return failure;
        if (game == GameTypeEnum.MineHunt
                && !GameStartRules.mineHuntRoster(
                        mode,
                        teams.size(),
                        teams.stream().mapToLong(t -> t.getMembers().size()).sum()))
            return MessageConfig.codeText("games.MineHunt.daily-only");
        if (mode != GameRunMode.DAILY && FinaleGameRegistry.isRegistered(game) && teams.size() == 2)
            return FinaleRoster.capture(game, teams.get(0), teams.get(1), false).failure();
        return null;
    }

    private String validateRoster(
            GameTypeEnum game,
            List<ChampionshipTeam> teams,
            boolean introduction,
            GameRunMode mode,
            java.util.function.Function<ChampionshipTeam, Collection<UUID>> members) {
        var schedules = games.core().getScheduleManager();
        var admittingEvent = mode == GameRunMode.EVENT ? game : null;
        Set<Integer> ids = new HashSet<>();
        Set<UUID> roster = new HashSet<>();
        for (var team : teams) {
            if (team == null || !ids.add(team.getId()))
                return MessageConfig.codeText(
                        "games.common.start-validation.duplicate-or-empty-teams");
            var selected = members.apply(team);
            if (selected.isEmpty())
                return MessageConfig.codeText(
                        "games.common.start-validation.empty-team", team.getName());
            String sizeFailure = TeamLimits.teamSizeFailure(game, team.getName(), selected.size());
            if (sizeFailure != null) return sizeFailure;
            if (games.participants.teamBusy(team)
                    || schedules != null && schedules.reservesTeam(team, admittingEvent))
                return MessageConfig.codeText(
                        "games.common.start-validation.team-busy", team.getName());
            for (UUID id : selected) {
                if (!roster.add(id))
                    return MessageConfig.codeText(
                            "games.common.start-validation.duplicate-player", id);
                if (schedules != null && schedules.reservesPlayer(id, admittingEvent)
                        || isPlayerUnavailableForStart(id, game, introduction, mode))
                    return MessageConfig.codeText(
                            "games.common.start-validation.player-unavailable", id);
            }
        }
        return teams.isEmpty()
                ? MessageConfig.codeText("games.common.start-validation.no-teams")
                : null;
    }

    private boolean isPlayerUnavailableForStart(
            UUID uuid, GameTypeEnum gameType, boolean showIntroduction, GameRunMode requestedMode) {
        if (games.participants.unavailable(uuid, gameType, requestedMode, showIntroduction))
            return true;
        ChampionshipTeam formalTeam = games.core().getTeamManager().getFormalTeamByPlayer(uuid);
        return formalTeam != null && games.core().getTeamManager().isMutationPending(formalTeam);
    }
}
