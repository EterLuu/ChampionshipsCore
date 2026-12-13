package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.api.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.api.finale.FinaleRoster;
import ink.ziip.championshipscore.api.game.bingo.execution.BingoStartRequest;
import ink.ziip.championshipscore.api.game.bingo.runtime.BingoArea;
import ink.ziip.championshipscore.api.game.dodgebolt.runtime.DodgeboltArea;
import ink.ziip.championshipscore.api.game.iamnotarobot.geometry.EntryTrack;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.start.ArenaSelection;
import ink.ziip.championshipscore.api.game.start.GameExecutionContext;
import ink.ziip.championshipscore.api.game.start.GameStartRules;
import ink.ziip.championshipscore.api.game.start.RoundMap;
import ink.ziip.championshipscore.api.game.start.StartTargets;
import ink.ziip.championshipscore.api.game.start.SubArenaSupport;
import ink.ziip.championshipscore.api.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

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

    synchronized boolean startLocalBingo(@NotNull BingoStartRequest request) {
        BingoArea area = games.manager(GameModule.BINGO).getArea(request.area());
        if (area == null || area.isDisposed() || area.getGameStageEnum() != GameStageEnum.WAITING)
            return false;
        boolean started = false;
        try {
            area.prepareVariantForNextStart(request.variant());
            started =
                    startMulti(
                            GameTypeEnum.Bingo,
                            area,
                            request.showIntroduction(),
                            request.runMode(),
                            request.teams().isEmpty()
                                    ? startTeams(GameTypeEnum.Bingo, request.runMode())
                                    : request.teams(),
                            ArenaSelection.all());
            return started;
        } finally {
            if (!started) area.clearPreparedVariant();
        }
    }

    public synchronized boolean startFinale(
            @NotNull GameTypeEnum gameTypeEnum,
            @NotNull String area,
            @NotNull ChampionshipTeam rightChampionshipTeam,
            @NotNull ChampionshipTeam leftChampionshipTeam,
            @Nullable ChampionshipTeam higherSeed,
            boolean showIntroduction,
            boolean forcePartialDodgeboltRoster,
            @NotNull GameRunMode runMode) {
        if (!FinaleGameRegistry.isRegistered(gameTypeEnum) || !games.isGameEnabled(gameTypeEnum))
            return false;
        if (gameTypeEnum == GameTypeEnum.Dodgebolt) {
            if (!rightChampionshipTeam.equals(higherSeed)
                    && !leftChampionshipTeam.equals(higherSeed)) return false;
        } else if (forcePartialDodgeboltRoster) return false;
        if (!games.core().getPrepareSessionManager().canStart(gameTypeEnum, area)) return false;
        FinaleRoster readiness =
                runMode != GameRunMode.DAILY
                        ? FinaleRoster.capture(
                                gameTypeEnum,
                                rightChampionshipTeam,
                                leftChampionshipTeam,
                                forcePartialDodgeboltRoster)
                        : null;
        var finalists = List.of(rightChampionshipTeam, leftChampionshipTeam);
        if (validateFinalists(gameTypeEnum, finalists, showIntroduction, runMode, readiness)
                != null) return false;
        boolean usePartialRoster = forcePartialDodgeboltRoster && readiness != null;

        BaseGameInstanceManager<? extends BaseGameInstance> manager =
                games.getAreaManager(gameTypeEnum);
        if (manager == null) return false;
        if (!(manager.getArea(area) instanceof BasePairedGameInstance teamArea)
                || teamArea.getGameStageEnum() != GameStageEnum.WAITING) return false;
        boolean started = false;
        if (teamArea instanceof DodgeboltArea dodge) dodge.setFirstRoundArrowTeam(higherSeed);
        try {
            started =
                    startLocal(
                            teamArea,
                            runMode,
                            showIntroduction,
                            finalists,
                            ArenaSelection.all(),
                            () ->
                                    teamArea instanceof DodgeboltArea dodgeboltArea
                                            ? dodgeboltArea.tryStartGame(
                                                    rightChampionshipTeam,
                                                    leftChampionshipTeam,
                                                    usePartialRoster
                                                            ? readiness.participants()
                                                            : Set.of())
                                            : teamArea.tryStartGame(
                                                    rightChampionshipTeam, leftChampionshipTeam));
            return started;
        } finally {
            if (!started && teamArea instanceof DodgeboltArea dodge)
                dodge.setFirstRoundArrowTeam(null);
        }
    }

    /**
     * Starts an explicitly selected runtime slot, used by same-map DAILY replicas such as Ace Race.
     */
    public synchronized boolean startMulti(
            @NotNull GameTypeEnum gameTypeEnum,
            @NotNull BaseMultiTeamGameInstance singleTeamArea,
            boolean showIntroduction,
            @NotNull GameRunMode runMode,
            @NotNull List<ChampionshipTeam> championshipTeams,
            ArenaSelection selection) {
        if (!games.isGameEnabled(gameTypeEnum)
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
        return games.getBingoExecutionRouter()
                .start(new BingoStartRequest(area, showIntroduction, runMode, teams));
    }

    public CompletionStage<Boolean> startBingo(
            @NotNull String area,
            boolean showIntroduction,
            @NotNull GameRunMode runMode,
            @NotNull List<ChampionshipTeam> teams,
            @NotNull ink.ziip.championshipscore.protocol.BingoVariantRules variant) {
        if (teams.isEmpty()) return CompletableFuture.completedFuture(false);
        return games.getBingoExecutionRouter()
                .start(new BingoStartRequest(area, showIntroduction, runMode, teams, variant));
    }

    public CompletionStage<Boolean> startEventRound(
            GameTypeEnum game, RoundMap target, boolean introduction) {
        var teams = startTeams(game, GameRunMode.EVENT);
        if (game == GameTypeEnum.Bingo)
            return games.getBingoExecutionRouter()
                    .start(
                            new BingoStartRequest(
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
    public boolean isDailyCandidate(BaseGameInstance area) {
        return StartTargets.available(area)
                && allowedCopy(area, GameRunMode.DAILY)
                && games.core().getDailyManager().session(area) == null
                && games.core()
                        .getPrepareSessionManager()
                        .canStart(area.getGameTypeEnum(), area.getGameConfig().getConfigName());
    }

    private boolean allowedCopy(BaseGameInstance instance, GameRunMode mode) {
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
        return games.getBingoExecutionRouter()
                .canStart(
                        new BingoStartRequest(
                                area,
                                showIntroduction,
                                runMode,
                                startTeams(GameTypeEnum.Bingo, runMode)));
    }

    public boolean canStartBingo(
            String map, boolean introduction, GameRunMode mode, List<ChampionshipTeam> teams) {
        return games.getBingoExecutionRouter()
                .canStart(new BingoStartRequest(map, introduction, mode, teams));
    }

    /** Recheck the planned copy with the current round's preparation permit. */
    @Nullable
    private BaseMultiTeamGameInstance findAvailableMultiTeamInstance(
            GameTypeEnum game, RoundMap target) {
        var manager = games.getAreaManager(game);
        var round = contextFor(game, GameRunMode.EVENT);
        if (manager == null || round == null) return null;
        var daily = games.core().getDailyManager();
        return manager.getMapInstances(target.name()).stream()
                .filter(BaseMultiTeamGameInstance.class::isInstance)
                .map(BaseMultiTeamGameInstance.class::cast)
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
    public synchronized @Nullable List<BasePairedGameInstance> startPaired(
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
            BaseGameInstance instance,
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
        private final BaseGameInstance area;
        private final Collection<ChampionshipTeam> teams;
        private final boolean introduction;
        private final GameExecutionContext context;
        private java.util.function.BooleanSupplier current;
        private ParticipantRegistry.Admission admission;

        LocalStart(
                BaseGameInstance area,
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
                    || !area.mayStart(context)
                    || !games.isRegisteredRuntimeInstance(area)
                    || games.participants.current(area) != null) return false;
            boolean internal = GameStartRules.internalArenas(area.getGameTypeEnum());
            current = area.currentRunGuard();
            if (internal) area.prepareArenaSelection(selection);
            area.prepareRunMode(context.runMode());
            area.applyExecutionContext(context);
            current = area.currentRunGuard();
            if (internal)
                SubArenaSupport.validate(
                        area,
                        area.getSelectedArenaIndices(SubArenaSupport.count(area)),
                        teams.size());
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
                area.prepareArenaSelection(ArenaSelection.all());
                area.prepareRunMode(GameRunMode.GAME);
            }
        }
    }

    /** Use the actual admitted roster, including partial finales and explicit subsets. */
    ParticipantRegistry.Admission claimStart(
            BaseGameInstance instance,
            Collection<ChampionshipTeam> teams,
            boolean introduction,
            GameExecutionContext context) {
        if (context.ownerSessionId() != null
                && !context.equals(contextFor(instance.getGameTypeEnum(), instance.getRunMode())))
            throw new IllegalStateException("Formal schedule changed during admission");
        instance.applyExecutionContext(context);
        var roster = List.copyOf(instance.getParticipantUniqueIds());
        if (roster.stream().anyMatch(games.core().getPrepareSessionManager()::isEditing))
            throw new IllegalStateException("Map editor entered during game admission");
        var admission = games.participants.claim(instance, teams, roster, introduction);
        try {
            if (context.test()) games.core().getTestSessionManager().track(instance, teams);
            for (UUID id : roster) games.removeSpectator(id);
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

    private void rollbackClaim(BaseGameInstance area, ParticipantRegistry.Admission admission) {
        for (UUID id : games.participants.release(admission, ParticipantRegistry.Exit.ROLLBACK)) {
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
                return MessageConfig.codeText("game-manager.validate-start-teams-1");
            var selected = members.apply(team);
            if (selected.isEmpty())
                return MessageConfig.codeText(
                        "game-manager.validate-start-teams-2", team.getName());
            if (game == GameTypeEnum.FrostbiteConquest && selected.size() > 4)
                return MessageConfig.codeText("conquest.team-size", team.getName());
            if (game == GameTypeEnum.FrostbiteFrenzy && selected.size() > 4)
                return MessageConfig.codeText("frostbite.team-size", team.getName());
            if (game == GameTypeEnum.SulfurSoccer && selected.size() > 4)
                return MessageConfig.codeText("sulfur-soccer.team-size", team.getName());
            if (game == GameTypeEnum.IAmNotARobot && selected.size() > EntryTrack.COUNT)
                return MessageConfig.codeText("robot.team-size", team.getName(), selected.size());
            if (games.participants.teamBusy(team)
                    || schedules != null && schedules.reservesTeam(team, admittingEvent))
                return MessageConfig.codeText(
                        "game-manager.validate-start-teams-3", team.getName());
            for (UUID id : selected) {
                if (!roster.add(id))
                    return MessageConfig.codeText("game-manager.validate-start-teams-4", id);
                if (schedules != null && schedules.reservesPlayer(id, admittingEvent)
                        || isPlayerUnavailableForStart(id, game, introduction, mode))
                    return MessageConfig.codeText("game-manager.validate-start-teams-5", id);
            }
        }
        return teams.isEmpty()
                ? MessageConfig.codeText("game-manager.validate-start-teams-6")
                : null;
    }

    private boolean isPlayerUnavailableForStart(
            UUID uuid, GameTypeEnum gameType, boolean showIntroduction, GameRunMode requestedMode) {
        if (games.core().getPrepareSessionManager().isEditing(uuid)
                || games.participants.unavailable(uuid, gameType, requestedMode, showIntroduction))
            return true;
        ChampionshipTeam formalTeam = games.core().getTeamManager().getFormalTeamByPlayer(uuid);
        return formalTeam != null && games.core().getTeamManager().isMutationPending(formalTeam);
    }
}
