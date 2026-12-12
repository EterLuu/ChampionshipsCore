package ink.ziip.championshipscore.api.game.bingo.runtime;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.bingo.config.BingoConfig;
import ink.ziip.championshipscore.api.game.bingo.game.BingoRound;
import ink.ziip.championshipscore.api.game.bingo.game.BingoRoundPlan;
import ink.ziip.championshipscore.api.game.bingo.gui.CardMapItem;
import ink.ziip.championshipscore.api.game.bingo.mechanics.BingoPermanentEffects;
import ink.ziip.championshipscore.api.game.bingo.mechanics.BingoStarterKit;
import ink.ziip.championshipscore.api.game.bingo.task.GameTask;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.BingoMessages;
import ink.ziip.championshipscore.configuration.config.message.MapEditorMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoFireworkSupply;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoWorldRules;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerRespawnRecovery;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerTargetTeleports;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlayerProgressChecks;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.SafeScatterService;
import ink.ziip.championshipscore.presentation.text.CoreMessages;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.BingoVariantRules;
import ink.ziip.championshipscore.protocol.RemixSchedule;
import ink.ziip.championshipscore.util.world.WorldManager;

import lombok.Getter;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.advancement.Advancement;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Bingo arena: every team plays the same generated card across persistent vanilla-generated
 * overworld/nether/end dimensions. Players explore the world in survival, and a card cell is
 * claimed when a team member collects the item, reaches the statistic, or earns the advancement.
 * Fixed points mode: completing a cell scores by claim rank, completing a line scores a bonus; the
 * round ends on the timer (or when the board is fully claimed) and is settled by score.
 * Participants are scattered asynchronously around the overworld spawn before the final countdown.
 */
public class BingoArea extends BaseMultiTeamGameInstance {
    @Getter @Nullable private BingoRound round;
    private long roundStartNanos;
    private BingoVariantRules preparedVariant = BingoVariantRules.FIXED_POINTS;
    private BingoVariantRules activeVariant = BingoVariantRules.FIXED_POINTS;
    private int activeDuration;

    private BingoFireworkSupply fireworkSupply;

    private boolean pvpEnabled;

    private final BingoCardViews cardViews = new BingoCardViews();
    private static final long SCATTER_TIMEOUT_TICKS = 60L * 20L;
    private BingoArrivals arrivals;

    /**
     * Last recorded position of each participant who disconnected mid-round, so a reconnect
     * restores them to where they logged out instead of re-scattering them. Cleared on reset.
     */
    private final Map<UUID, Location> lastQuitLocations = new HashMap<>();

    private SafeScatterService scatterManager;
    private PlayerProgressChecks progressChecks;
    private PlayerTargetTeleports teammateTeleports;
    private PlayerRespawnRecovery respawnRecovery;

    /**
     * Parsed permanent potion effects for the current round (empty outside a running round).
     * Re-parsed from {@link BingoConfig#getPermanentEffects()} each {@link #startGameProgress}.
     */
    private List<PotionEffect> permanentEffects = List.of();

    public BingoArea(ChampionshipsCore plugin, BingoConfig bingoConfig) {
        super(plugin, GameTypeEnum.Bingo, new BingoHandler(plugin), bingoConfig);

        getGameConfig().initializeConfiguration(plugin.getFolder());

        getGameHandler().setBingoArea(this);
        getGameHandler().register();

        transitionTo(GameStageEnum.WAITING);
    }

    @Override
    public void dispose() {
        if (respawnRecovery != null) respawnRecovery.close();
        if (progressChecks != null) progressChecks.close();
        if (teammateTeleports != null) teammateTeleports.close();
        cancelLocalTasks();
        releaseCardViews();
        super.dispose();
    }

    private void cancelLocalTasks() {
        if (respawnRecovery != null) respawnRecovery.clear();
        if (teammateTeleports != null) teammateTeleports.clear();
        if (progressChecks != null) progressChecks.clear();
        cancelScatter();
        roundClock().cancel();
    }

    private void releaseCardViews() {
        cardViews.release();
    }

    private void cancelScatter() {
        if (arrivals != null) arrivals.cancel();
        arrivals = null;
        if (scatterManager != null) scatterManager.cancelPending();
        scatterManager = null;
    }

    @Override
    public void resetArea() {
        cancelLocalTasks();
        releaseCardViews();
        // Bingo spans the whole world, so there is no area bounding-box to sweep (and area-pos may
        // be
        // unset). The static world is reloaded from the template each round via loadMap, which
        // already
        // wipes any dropped items, so no explicit cleanup is needed here.
        round = null;
        fireworkSupply = null;
        pvpEnabled = false;
        lastQuitLocations.clear();
        permanentEffects = List.of();
        preparedVariant = BingoVariantRules.FIXED_POINTS;
        activeVariant = BingoVariantRules.FIXED_POINTS;
        activeDuration = 0;
    }

    public boolean canUseTeammateCompass(
            Player player, ChampionshipTeam team, BingoRound expected, long generation) {
        return expected != null
                && round == expected
                && getGameStageEnum() == GameStageEnum.PROGRESS
                && team != null
                && team.getMembers().contains(player.getUniqueId())
                && plugin.getTeamManager().getTeamByPlayer(player) == team
                && isCurrentParticipantConnection(generation, player)
                && isGameplayParticipant(player)
                && player.isOnline()
                && !player.isDead()
                && isBingoWorld(player.getWorld());
    }

    public void cancelTeammateTeleports(UUID player) {
        if (teammateTeleports != null) teammateTeleports.cancelPlayer(player);
    }

    public void teleportToTeammate(
            Player player,
            UUID targetId,
            ChampionshipTeam team,
            BingoRound expected,
            long generation) {
        if (!canUseTeammateCompass(player, team, expected, generation)) return;
        if (teammateTeleports == null) teammateTeleports = new PlayerTargetTeleports(plugin);
        teammateTeleports.cancel(player.getUniqueId());
        var target = Bukkit.getPlayer(targetId);
        if (target == null) {
            player.sendMessage(
                    CoreMessages.styled(
                            "bingo-area.unreachable",
                            MapEditorMessages.MAP_EDITOR_BINGO_UNREACHABLE));
            return;
        }
        String name = CoreMessages.formatPlayerName(target);
        teammateTeleports
                .request(
                        player,
                        targetId,
                        () -> canUseTeammateCompass(player, team, expected, generation),
                        candidate -> canUseTeammateCompass(candidate, team, expected, generation),
                        () ->
                                round == expected
                                        && getGameStageEnum() == GameStageEnum.PROGRESS
                                        && team.getMembers().contains(targetId)
                                        && plugin.getTeamManager().getTeamByPlayer(targetId)
                                                == team,
                        () ->
                                player.sendMessage(
                                        CoreMessages.styled(
                                                        "bingo-area.sent-to",
                                                        MapEditorMessages.MAP_EDITOR_BINGO_SENT_TO)
                                                .append(LegacyText.component(name))))
                .exceptionally(
                        failure -> {
                            plugin.getLogger()
                                    .log(
                                            java.util.logging.Level.WARNING,
                                            "Unable to teleport Bingo teammate",
                                            failure);
                            return false;
                        });
    }

    public void prepareVariantForNextStart(@NotNull BingoVariantRules variant) {
        if (getGameStageEnum() != GameStageEnum.WAITING)
            throw new IllegalStateException("Bingo variant can only be prepared while waiting");
        preparedVariant = variant;
    }

    public void clearPreparedVariant() {
        preparedVariant = BingoVariantRules.FIXED_POINTS;
    }

    /**
     * Normal preparation: gather at the spectator spawn, runs after the rule-introduction phase.
     */
    @Override
    protected void startFormalPreparation() {

        teleportAllPlayers(getSpectatorSpawnLocation());
        setParticipantMode(GameMode.ADVENTURE);

        resetParticipants();

        announceGamePreparation(
                BingoMessages.BINGO_START_PREPARATION,
                BingoMessages.BINGO_START_PREPARATION_TITLE,
                BingoMessages.BINGO_START_PREPARATION_SUBTITLE);

        startGameProgress();
    }

    protected void startGameProgress() {
        cancelScatter();
        long generation = captureGameGeneration();
        scatterManager =
                new SafeScatterService(
                        plugin,
                        player ->
                                isCurrentParticipantConnection(generation, player)
                                        && isGameplayParticipant(player));
        World world = Bukkit.getWorld(getWorldName());
        if (world == null) {
            // The persistent bingo world should have been created at startup; without it we can't
            // play.
            logGame(
                    Level.WARNING,
                    MessageConfig.codeText("bingo-area.start-game-progress-1"),
                    MessageConfig.codeText("bingo-area.start-game-progress-2", getWorldName()));
            failCurrentRun(new IllegalStateException("Bingo world unavailable: " + getWorldName()));
            return;
        }

        var plan =
                BingoRoundPlan.create(
                        plugin.getGameManager().manager(GameModule.BINGO).taskGenerator(),
                        getGameConfig(),
                        getRunMode(),
                        preparedVariant,
                        gameTeams);
        preparedVariant = BingoVariantRules.FIXED_POINTS;
        round = plan.round();
        activeVariant = round.variant();
        activeDuration = plan.duration();
        applyVariantWorldRules();

        arrivals = new BingoArrivals();
        cardViews.bind(world, round);
        for (Player spectator : getOnlineSpectators()) {
            plugin.getGameManager().getSpectatorManager().refreshPresentation(spectator);
        }

        permanentEffects =
                getRunMode() == GameRunMode.DAILY
                        ? List.of()
                        : BingoPermanentEffects.parse(getGameConfig().getPermanentEffects());

        List<Player> players = new ArrayList<>();
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && prepareParticipant(player)) players.add(player);
        }

        var placement = arrivals;
        roundTasks()
                .later(
                        GameStageEnum.PREPARATION,
                        SCATTER_TIMEOUT_TICKS,
                        () -> {
                            if (arrivals == placement && placement.expire()) {
                                cancelScatter();
                                failCurrentRun(
                                        new java.util.concurrent.TimeoutException(
                                                "Bingo scatter did not complete within 60"
                                                    + " seconds"));
                            }
                        });
        scatter(players, false);
        placement.afterScatter(
                () -> {
                    if (arrivals == placement
                            && generation == captureGameGeneration()
                            && !isDisposed()
                            && getGameStageEnum() == GameStageEnum.PREPARATION)
                        beginRunningAfterScatter();
                });
    }

    private boolean prepareParticipant(Player player) {
        if (!isCurrentParticipantConnection(captureGameGeneration(), player)
                || !isGameplayParticipant(player)) return false;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return false;
        player.setGameMode(GameMode.SURVIVAL);
        arrivals.prepare(
                player.getUniqueId(),
                () -> {
                    PlayerStateService.clearEffects(player);
                    player.getInventory().clear();
                    PlayerStateService.resetExperience(player);
                    PlayerStateService.resetVitals(player);
                    BingoStarterKit.give(
                            player, team, activeVariant.remix(), getRunMode() == GameRunMode.DAILY);
                    round.ensureLayoutBaselines(player);
                    ensureCardFor(player);
                    ensurePermanentEffects(player);
                },
                () -> {
                    round.ensureLayoutBaselines(player);
                    ensureKitAndCard(player);
                });
        return true;
    }

    private void scatter(List<Player> players, boolean retry) {
        var placement = arrivals;
        var done = placement.placing(players.stream().map(Player::getUniqueId).toList());
        long generation = captureGameGeneration();
        World world =
                activeVariant.remix() == BingoRemix.NETHER
                        ? Bukkit.getWorld(WorldManager.BINGO_NETHER)
                        : null;
        if (world == null) world = Bukkit.getWorld(getWorldName());
        BingoConfig config = getGameConfig();
        boolean dailyRun = getRunMode() == GameRunMode.DAILY;
        scatterManager.scatterWithResult(
                world,
                players,
                dailyRun ? 180 : config.getScatterRadius(),
                dailyRun ? 32 : 0,
                dailyRun ? 40 : config.getScatterMaxTries(),
                rejected -> {
                    if (arrivals != placement || generation != captureGameGeneration()) return;
                    var failed =
                            rejected.stream()
                                    .filter(
                                            player ->
                                                    isCurrentParticipantConnection(
                                                                    generation, player)
                                                            && player.isOnline()
                                                            && isGameplayParticipant(player))
                                    .toList();
                    if (!failed.isEmpty()) retryScatter(placement, failed, retry);
                    done.run();
                });
    }

    private void retryScatter(BingoArrivals placement, List<Player> failed, boolean retried) {
        if (!retried) {
            scatter(failed, true);
            return;
        }
        if (getGameStageEnum() == GameStageEnum.PREPARATION) {
            failCurrentRun(
                    new IllegalStateException(
                            "Bingo scatter failed twice for " + failed.size() + " participants"));
            return;
        }
        // A late arrival must not stop a running match or earn progress in the lobby.
        for (Player player : failed) {
            placement.placing(List.of(player.getUniqueId()));
            scheduleGameplayAction(
                    player,
                    () -> {
                        if (arrivals == placement) scatter(List.of(player), true);
                    },
                    100L);
        }
    }

    /**
     * Called once the async scatter has placed every participant: starts the authoritative final
     * countdown.
     */
    private void beginRunningAfterScatter() {
        if (round == null) return;

        startFinalCountdown(
                BingoMessages.BINGO_START_PREPARATION_TITLE,
                BingoMessages.BINGO_GAME_START_TITLE,
                BingoMessages.BINGO_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        roundStartNanos = System.nanoTime();
        fireworkSupply = new BingoFireworkSupply();

        // PvP grace (design doc: first 3 minutes PvP off, then on). Enforced at the world level via
        // the
        // PVP gamerule - one toggle covers melee + projectiles, so no per-event cancellation is
        // needed.
        // Same-team friendly fire stays cancelled in BingoHandler throughout the whole round.
        setBingoPvP(false);
        pvpEnabled = false;
        if (!roundClock()
                .start(
                        activeDuration,
                        this::roundTicks,
                        seconds -> {
                            if (round == null) return;

                            int elapsed = Math.max(0, activeDuration - seconds);
                            int graceRemaining = Math.max(0, PVP_GRACE_SECONDS - elapsed);
                            if (!pvpEnabled && graceRemaining == 0 && seconds > 0) {
                                setBingoPvP(true);
                                pvpEnabled = true;
                                audience().actionBar(BingoMessages.BINGO_PVP_STARTED);
                            }
                            String timerTitle =
                                    pvpEnabled
                                            ? BingoMessages.BINGO_ACTION_BAR_COUNT_DOWN_PVP.replace(
                                                    "%time%", CoreMessages.bossBarTime(seconds))
                                            : BingoMessages.BINGO_ACTION_BAR_COUNT_DOWN_PROTECTION
                                                    .replace(
                                                            "%time%",
                                                            CoreMessages.bossBarTime(seconds))
                                                    .replace(
                                                            "%grace%",
                                                            CoreMessages.bossBarTime(
                                                                    graceRemaining));
                            timerBar.show(timerTitle, seconds, activeDuration);
                            if (!pvpEnabled && graceRemaining >= 1 && graceRemaining <= 10) {
                                audience()
                                        .actionBar(
                                                BingoMessages.BINGO_PVP_START_COUNT_DOWN.replace(
                                                        "%time%", String.valueOf(graceRemaining)));
                            }
                            if (seconds == 0) return;

                            boolean refillFireworks =
                                    getRunMode()
                                                    != ink.ziip.championshipscore.api.game.model
                                                            .GameRunMode.DAILY
                                            && fireworkSupply.shouldRefill(elapsed);
                            for (UUID uuid : gamePlayers) {
                                Player player = Bukkit.getPlayer(uuid);
                                if (player == null || !canObserve(player)) {
                                    round.eventTracker().pauseElapsed(uuid);
                                    continue;
                                }
                                if (refillFireworks) BingoFireworkSupply.give(player);
                                // Self-heal permanent effects
                                // (death/reconnect/temp-potion-overwrite all drop them).
                                ensurePermanentEffects(player);
                                checkPlayerProgress(player);
                            }
                        },
                        this::endGame)) return;
        startTimedRemix();
    }

    private void startTimedRemix() {
        var timing = RemixSchedule.forRemix(activeVariant.remix());
        if (timing.isEmpty()) return;
        var scheduledRound = round;
        roundTasks()
                .repeat(
                        GameStageEnum.PROGRESS,
                        timing.get().delayTicks(),
                        timing.get().periodTicks(),
                        () -> {
                            if (round != scheduledRound) return;
                            var change = scheduledRound.advanceRemix();
                            if (!change.cells().isEmpty()) {
                                String key =
                                        switch (activeVariant.remix()) {
                                            case BLIND -> "bingo-area.start-timed-remix-3";
                                            case VARIATION -> {
                                                for (UUID uuid : gamePlayers) {
                                                    Player player = Bukkit.getPlayer(uuid);
                                                    if (player != null
                                                            && isGameplayParticipant(player))
                                                        scheduledRound.ensureLayoutBaselines(
                                                                player);
                                                }
                                                yield "bingo-area.start-timed-remix-2";
                                            }
                                            case FINALE -> "bingo-area.start-timed-remix-1";
                                            default ->
                                                    throw new IllegalStateException(
                                                            "Unexpected remix");
                                        };
                                audience().message(MessageConfig.codeText(key));
                            }
                            if (change.end() != null) endGame();
                        });
    }

    private boolean canObserve(Player player) {
        return isGameplayParticipant(player)
                && (arrivals == null || !arrivals.pending(player.getUniqueId()));
    }

    /** Inventory changes settle next tick; duplicate events retain the first scheduled check. */
    void requestProgressCheck(Player player) {
        if (player == null
                || round == null
                || getGameStageEnum() != GameStageEnum.PROGRESS
                || !canObserve(player)) return;
        BingoRound requestedRound = round;
        var layout = requestedRound.layoutProgress();
        long generation = captureGameGeneration();
        if (progressChecks == null) progressChecks = new PlayerProgressChecks(plugin);
        progressChecks.request(
                player,
                layout,
                () ->
                        round == requestedRound
                                && requestedRound.layoutProgress() == layout
                                && isCurrentParticipantConnection(generation, player)
                                && getGameStageEnum() == GameStageEnum.PROGRESS
                                && canObserve(player),
                () -> checkPlayerProgress(player));
    }

    /**
     * Item + statistic progress check for one player; called every tracker tick and on inventory
     * events.
     */
    public void checkPlayerProgress(Player player) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS || round == null || player == null) return;
        if (!canObserve(player)) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return;

        long gameTick = roundTicks();
        if (gameTick >= activeDuration * 20L) return;

        for (var done : round.tryCompleteItems(player, team, gameTick)) {
            announceCompletion(player, done);
        }
        for (BingoRound.CompletionResult done :
                round.tryCompleteStatistics(player, team, gameTick)) {
            announceCompletion(player, done);
        }
        for (BingoRound.CompletionResult done :
                round.tryCompletePollableEvents(player, team, gameTick)) {
            announceCompletion(player, done);
        }
    }

    /** Routes a discrete EventTask signal through the same authoritative completion path. */
    public void onEventSignal(Player player, String trigger, String param) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS || round == null || player == null) return;
        if (!canObserve(player)) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return;
        long gameTick = roundTicks();
        if (gameTick >= activeDuration * 20L) return;
        round.tryCompleteEventSignal(player, team, trigger, param == null ? "" : param, gameTick)
                .ifPresent(task -> announceCompletion(player, task));
    }

    public void recordEventDistinct(Player player, String bucket, String value) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS || round == null || player == null) return;
        if (!canObserve(player)) return;
        round.eventTracker().recordDistinct(player, bucket, value);
        checkPlayerProgress(player);
    }

    public void recordRidingMovement(
            Player player,
            org.bukkit.Statistic statistic,
            double centimeters,
            BingoRidingTravel.Source source) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS || round == null || player == null) return;
        if (!canObserve(player)) return;
        round.recordRidingMovement(player, statistic, centimeters, source);
        checkPlayerProgress(player);
    }

    public void recordEventCount(Player player, String bucket) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS || round == null || player == null) return;
        if (!canObserve(player)) return;
        round.eventTracker().increment(player, bucket);
        checkPlayerProgress(player);
    }

    /** Advancement progress check; called from the advancement-done event via the handler. */
    public void onAdvancement(Player player, Advancement advancement) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS || round == null || player == null) return;
        if (!canObserve(player)) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return;
        long gameTick = roundTicks();
        if (gameTick >= activeDuration * 20L) return;
        round.eventTracker().recordAdvancement(player.getUniqueId(), advancement);
        round.tryCompleteAdvancement(player, team, advancement, gameTick)
                .ifPresent(task -> announceCompletion(player, task));
        for (BingoRound.CompletionResult done :
                round.tryCompletePollableEvents(player, team, gameTick)) {
            announceCompletion(player, done);
        }
    }

    /**
     * Credits the completing player with the cell's points, credits any line bonus to every team
     * member, and broadcasts the completion.
     */
    private void announceCompletion(Player player, BingoRound.CompletionResult completion) {
        if (round == null) return;
        GameTask task = completion.task();
        int cellDelta = completion.cellDelta();
        int lineDelta = completion.lineDelta();
        ChampionshipTeam team = completion.team();
        for (var award : completion.awards()) addPlayerPoints(award.playerId(), award.points());
        if (team != null && getRunMode() == GameRunMode.DAILY) {
            List<ChampionshipTeam> progressed =
                    round.variant().remix() == BingoRemix.COOP ? round.teams() : List.of(team);
            for (ChampionshipTeam member : progressed)
                plugin.getDailyManager()
                        .statsManager()
                        .recordBingoProgress(
                                this,
                                member,
                                round.countCompletedLines(member),
                                round.completedCount(member),
                                round.countFirstCompletions(member),
                                round.size().fullCardSize,
                                completion.observedGameTick(),
                                player.getUniqueId());
        }

        int delta = cellDelta + lineDelta;
        Component message =
                LegacyText.component(
                                BingoMessages.BINGO_TASK_COMPLETED
                                        .replace("%player%", CoreMessages.formatPlayerName(player))
                                        .replace("%points%", String.valueOf(delta)))
                        .replaceText(
                                builder ->
                                        builder.matchLiteral("%task%")
                                                .replacement(task.data.getName()));
        Set<UUID> audienceIds = new HashSet<>(gamePlayers);
        audienceIds.addAll(getSpectatorUniqueIds());
        for (UUID audienceId : audienceIds) {
            Player audience = Bukkit.getPlayer(audienceId);
            if (audience != null) audience.sendMessage(message);
        }
        if (team != null) {
            for (Player teammate : team.getOnlinePlayers()) {
                teammate.sendActionBar(message);
                teammate.playSound(teammate.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1F, 1.5F);
            }
        }
        if (completion.end() != null) {
            BingoRound completedRound = round;
            laterInGame(
                    1L,
                    () -> {
                        if (round == completedRound) endGame();
                    });
        }
    }

    private void applyVariantWorldRules() {
        for (String name :
                new String[] {
                    WorldManager.BINGO_OVERWORLD, WorldManager.BINGO_NETHER, WorldManager.BINGO_END
                }) {
            World variantWorld = Bukkit.getWorld(name);
            if (variantWorld != null) BingoWorldRules.applyVariant(variantWorld, activeVariant);
        }
    }

    /** Ensures the participant's card remains available without disturbing the starter kit. */
    public void ensureCardFor(Player player) {
        if (player == null || round == null || player.isDead()) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return;
        round.mapItem(player.getUniqueId(), team)
                .ifPresent(
                        map -> {
                            org.bukkit.inventory.PlayerInventory inventory = player.getInventory();
                            for (ItemStack item : inventory.getContents()) {
                                if (CardMapItem.isCard(item) && map.isSimilar(item)) return;
                            }
                            ItemStack card = map.clone();
                            if (isEmpty(inventory.getItemInOffHand()))
                                inventory.setItemInOffHand(card);
                            else if (!inventory.addItem(card).isEmpty())
                                player.getWorld().dropItemNaturally(player.getLocation(), card);
                        });
    }

    /** True when an inventory slot holds nothing (null or an air stack). */
    private static boolean isEmpty(ItemStack item) {
        return item == null || item.getType().isAir();
    }

    private long roundTicks() {
        return Math.max(0L, (System.nanoTime() - roundStartNanos) / 50_000_000L);
    }

    private static final int PVP_GRACE_SECONDS = 180;

    /**
     * Toggles PvP on every bingo dimension (overworld/nether/end) via the PVP gamerule
     * (World.setPVP is deprecated since 1.21.9). The gamerule covers melee and projectiles in one
     * toggle, so the grace needs no per-event cancellation.
     */
    private void setBingoPvP(boolean enabled) {
        BingoWorldRules.setPvp(
                Arrays.asList(
                        Bukkit.getWorld(WorldManager.BINGO_OVERWORLD),
                        Bukkit.getWorld(WorldManager.BINGO_NETHER),
                        Bukkit.getWorld(WorldManager.BINGO_END)),
                enabled);
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        Location set = gameConfig.getSpectatorSpawnPoint();
        if (set != null) return set;
        // Default to the bingo world spawn when no explicit spectator point is configured.
        World world = Bukkit.getWorld(getWorldName());
        return world != null ? world.getSpawnLocation() : CCConfig.LOBBY_LOCATION;
    }

    /** Bingo spectators use normal item rendering so they can inspect every live team card. */
    @Override
    protected void applySpectatorGameMode(@NotNull Player player) {
        ensureCardsForSpectator(player);
    }

    @Override
    protected void clearSpectatorGameMode(@NotNull Player player) {
        removeSpectatorCards(player);
    }

    private void ensureCardsForSpectator(Player player) {
        removeSpectatorCards(player);
        if (round == null) return;

        var card = cardViews.spectatorCard();
        if (card == null) return;
        player.getInventory().setItem(7, card);
        player.updateInventory();
    }

    private static void removeSpectatorCards(Player player) {
        var inventory = player.getInventory();
        if (CardMapItem.isCard(inventory.getItemInOffHand())) inventory.setItemInOffHand(null);
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (CardMapItem.isCard(inventory.getItem(slot))) inventory.setItem(slot, null);
        }
    }

    /**
     * Where a participant respawns after a death mid-round: the bingo overworld's spawn point.
     * Vanilla would send a bedless player to the main-world spawn (the lobby); this keeps them in
     * the game.
     */
    public Location getRespawnLocation() {
        World world =
                Bukkit.getWorld(
                        activeVariant.remix() == BingoRemix.NETHER
                                ? WorldManager.BINGO_NETHER
                                : getWorldName());
        return world != null ? world.getSpawnLocation() : null;
    }

    public void recoverRespawn(Player player, boolean death) {
        long generation = captureGameGeneration();
        if (!isCurrentParticipantConnection(generation, player) || !isGameplayParticipant(player))
            return;
        GameStageEnum stage = getGameStageEnum();
        if (stage != GameStageEnum.PREPARATION && stage != GameStageEnum.PROGRESS) return;
        if (respawnRecovery == null) respawnRecovery = new PlayerRespawnRecovery(plugin);
        java.util.function.BooleanSupplier current =
                () ->
                        isCurrentParticipantConnection(generation, player)
                                && isGameplayParticipant(player)
                                && (getGameStageEnum() == GameStageEnum.PREPARATION
                                        || getGameStageEnum() == GameStageEnum.PROGRESS);
        Runnable restore =
                () -> {
                    if (getGameStageEnum() == GameStageEnum.PROGRESS) ensureKitAndCard(player);
                };
        java.util.function.Supplier<Location> destination =
                () ->
                        ink.ziip.championshipscore.platform.bukkit.bingo.BingoRespawnLocations
                                .recoveryDestination(
                                        player, this::isBingoWorld, this::getRespawnLocation);
        var recovery =
                death
                        ? respawnRecovery.death(player, this, current, destination, restore)
                        : respawnRecovery.respawn(player, this, current, destination, restore);
        recovery.exceptionally(
                error -> {
                    plugin.getLogger().log(Level.WARNING, "Bingo respawn recovery failed", error);
                    return false;
                });
    }

    /** True for the bingo overworld and its nether/end dimensions. */
    private boolean isBingoWorld(World world) {
        return WorldManager.isBingoWorld(world);
    }

    /**
     * Bingo spans the whole world, so there is no area bounding box. A spectator is "in area"
     * anywhere in any bingo dimension (overworld/nether/end); only leaving the bingo worlds
     * entirely counts as out of area (and would pull them back). Uses the unified {@link
     * #isBingoWorld} so nether/end spectators aren't wrongly yanked back to the overworld spawn.
     */
    @Override
    public boolean notInArea(Location location) {
        if (location == null || location.getWorld() == null) return false;
        return !isBingoWorld(location.getWorld());
    }

    @Override
    public void endGame() {
        cancelLocalTasks();
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;

        setBingoPvP(true); // restore world PvP for between rounds / next round

        // Resolve the winner and stamp the outcome so the card-map renderer paints the win overlay.
        if (isSettlementAllowed() && round != null) {
            ChampionshipTeam winner = round.finish();
            if (getRunMode() == GameRunMode.DAILY)
                plugin.getDailyManager().statsManager().recordBingoWinner(this, winner);
            if (winner != null) {
                audience()
                        .message(
                                BingoMessages.BINGO_GAME_WINNER
                                        .replace("%team%", winner.getColoredName())
                                        .replace("%points%", String.valueOf(round.score(winner))));
            }
        }

        recovery().clearInventories();

        beginPostGameSettlement();

        setParticipantMode(GameMode.ADVENTURE);
        resetParticipants();

        finishGameSettlement(
                () -> {
                    announceGameEnd(
                            BingoMessages.BINGO_GAME_END_TITLE,
                            BingoMessages.BINGO_GAME_END_SUBTITLE);
                    audience().message(getTeamPointsRank());
                });
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        cancelTeammateTeleports(player.getUniqueId());
        if (notAreaPlayer(player)) return;
        if (activeVariant.difficulty().clearsInventoryOnDeath()) event.getDrops().clear();
    }

    @Override
    protected void onRuntimePlayerRemoved(UUID id, @Nullable Player player) {
        retireParticipant(id, player);
        lastQuitLocations.remove(id);
    }

    private void retireParticipant(UUID id, @Nullable Player player) {
        if (round != null) {
            round.layoutProgress().blocks().forget(id);
            round.eventTracker().pauseElapsed(id);
        }
        if (player != null) {
            if (respawnRecovery != null) respawnRecovery.cancel(player);
            if (progressChecks != null) progressChecks.cancel(player);
        }
        cancelTeammateTeleports(id);
        if (arrivals != null) arrivals.depart(id);
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        var current = Bukkit.getPlayer(player.getUniqueId());
        if (current != null && current != player) return;
        retireParticipant(player.getUniqueId(), player);
        if (notAreaPlayer(player)) return;
        // Record where the participant logged out so a mid-round reconnect puts them back here
        // rather
        // than re-scattering them. Only captured while in a bingo world - a player who crashed
        // during
        // the lobby->world teleport (still in the lobby) has no spot to return to and is scattered
        // in.
        if (getGameStageEnum() == GameStageEnum.PROGRESS && isBingoWorld(player.getWorld())) {
            lastQuitLocations.put(player.getUniqueId(), player.getLocation());
        }
    }

    /**
     * Bingo spectators survive a disconnect and are restored on reconnect; endGame releases them.
     */
    @Override
    public boolean keepSpectatorAcrossReconnect() {
        return true;
    }

    @Override
    public void handlePlayerJoin(@NotNull PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (notAreaPlayer(player)) return;

        GameStageEnum stage = getGameStageEnum();
        if (arrivals != null
                && round != null
                && (stage == GameStageEnum.PREPARATION
                        || stage == GameStageEnum.COUNTDOWN
                        || stage == GameStageEnum.PROGRESS)) {
            if (!prepareParticipant(player)) return;
            refreshVitals(player);
            var id = player.getUniqueId();
            Location last = lastQuitLocations.remove(id);
            if (last != null && last.getWorld() != null) {
                var placement = arrivals;
                var done = placement.placing(List.of(id));
                scheduleGameplayAction(
                        player,
                        () -> {
                            if (arrivals != placement) return;
                            if (player.teleport(last)) {
                                player.setFallDistance(0f);
                                player.setFireTicks(0);
                            } else scatter(List.of(player), false);
                            done.run();
                        },
                        1L);
            } else scatter(List.of(player), false);
            return;
        }
        // END / LOADING / WAITING (transitional, normally unreachable for a reconnect): benign
        // default.
        player.teleport(getSpectatorSpawnLocation());
        scheduleGameplayAction(player, () -> player.setGameMode(GameMode.ADVENTURE), 1L);
    }

    /**
     * Re-issues the starter kit (only when the player doesn't already have it - see {@link
     * BingoStarterKit#hasKit}) and ensures they hold their team's card map. The single kit
     * (re-)issuance path used on both death-respawn and mid-round reconnect, so the gating lives in
     * one place and the non-stacking tools can never duplicate.
     */
    public void ensureKitAndCard(Player player) {
        if (player == null || notAreaPlayer(player)) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return;
        if (!BingoStarterKit.hasKit(player)) {
            boolean dailyRun = getRunMode() == GameRunMode.DAILY;
            BingoStarterKit.give(player, team, activeVariant.remix(), dailyRun);
        }
        ensureCardFor(player);
        // Death clears potion effects in vanilla; restore the permanent ones on respawn.
        ensurePermanentEffects(player);
    }

    /**
     * Re-applies any permanent effect the participant is currently missing (no-op outside a round
     * where {@link #permanentEffects} is empty). Delegates to {@link BingoPermanentEffects#ensure},
     * which never overwrites active temporary buffs. Called from the per-second tracker, {@link
     * #ensureKitAndCard} (respawn) and {@link #refreshVitals} (reconnect) so effects survive every
     * kind of mid-round drop.
     */
    private void ensurePermanentEffects(Player player) {
        if (permanentEffects.isEmpty() || player == null) return;
        BingoPermanentEffects.ensure(player, permanentEffects);
    }

    /**
     * Sets a participant to SURVIVAL with full vitals and no potion effects (used on reconnect).
     */
    private void refreshVitals(Player player) {
        scheduleGameplayAction(
                player,
                () -> {
                    player.setGameMode(GameMode.SURVIVAL);
                    PlayerStateService.resetVitals(player);
                    PlayerStateService.clearEffects(player);
                    // The strip above just cleared the permanent effects too; re-apply them now
                    // (deferred, so
                    // this runs after the kit/card handed out synchronously in handlePlayerJoin).
                    BingoPermanentEffects.ensure(player, permanentEffects);
                },
                1L);
    }

    @Override
    public BingoConfig getGameConfig() {
        return (BingoConfig) gameConfig;
    }

    @Override
    public BingoHandler getGameHandler() {
        return (BingoHandler) gameHandler;
    }

    @Override
    public String getWorldName() {
        return "bingo";
    }
}
