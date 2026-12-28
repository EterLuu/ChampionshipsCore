package ink.ziip.championshipscore.games.bingo.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.BingoMessages;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.bingo.game.BingoRound;
import ink.ziip.championshipscore.games.bingo.gui.CardMapItem;
import ink.ziip.championshipscore.games.bingo.mechanics.BingoPermanentEffects;
import ink.ziip.championshipscore.games.bingo.mechanics.BingoStarterKit;
import ink.ziip.championshipscore.games.bingo.presentation.BingoSidebar;
import ink.ziip.championshipscore.games.bingo.task.GameTask;
import ink.ziip.championshipscore.platform.bukkit.bingo.kit.BingoFireworkSupply;
import ink.ziip.championshipscore.platform.bukkit.bingo.kit.BingoStarterKitService;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoWorldRules;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerRespawnRecovery;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerTargetTeleports;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlayerProgressChecks;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.generation.SafeScatterService;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.protocol.bingo.rules.RemixSchedule;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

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
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** Runs local Bingo in persistent dimensions. Placement must finish before the final countdown. */
public class BingoSession extends MultiTeamMatchSession<BingoConfig> {
    ink.ziip.championshipscore.core.game.instance.RoundTasks phaseTasks() {
        return roundTasks();
    }

    private final BingoPlacement placementFlow = new BingoPlacement(this, plugin);

    @Getter @Nullable BingoRound round;
    private long roundStartTick;
    final BingoVariantRules preparedVariant;
    BingoVariantRules activeVariant = BingoVariantRules.FIXED_POINTS;
    int activeDuration;
    BingoStartRules startRules;

    private BingoFireworkSupply fireworkSupply;

    private boolean pvpSuppressed;

    final BingoCardViews cardViews = new BingoCardViews();

    BingoArrivals arrivals;

    /**
     * Last recorded position of each participant who disconnected mid-round, so a reconnect
     * restores them to where they logged out instead of re-scattering them. Cleared on reset.
     */
    private final Map<UUID, Location> lastQuitLocations = new HashMap<>();

    SafeScatterService scatterManager;
    private PlayerProgressChecks progressChecks;
    private PlayerTargetTeleports teammateTeleports;
    private PlayerRespawnRecovery respawnRecovery;

    List<PotionEffect> permanentEffects = List.of();

    private final ink.ziip.championshipscore.platform.bukkit.world.WorldTriad generation;
    private Runnable closePassage = () -> {};

    ink.ziip.championshipscore.platform.bukkit.world.WorldTriad generation() {
        return generation;
    }

    public BingoSession(SessionContext<BingoConfig> request) {
        super(request);
        generation = java.util.Objects.requireNonNull(config.triad(), "Bingo generation not ready");
        config.worlds().markUsed(generation);
        preparedVariant = ((BingoSlot) slot).takeVariant();
    }

    @Override
    protected void onOpen() {
        var bindings = new BingoEvents(this);
        events.listen(bindings);
        events.onMove(org.bukkit.event.EventPriority.HIGH, bindings::handleRoutedPlayerMoveHigh);
    }

    @Override
    protected void onClose() {
        closePassage.run();
        try {
            restorePvP();
            if (respawnRecovery != null) respawnRecovery.close();
            if (progressChecks != null) progressChecks.close();
            if (teammateTeleports != null) teammateTeleports.close();
            cancelLocalTasks();
            releaseCardViews();
        } finally {
            if (plugin.isEnabled() && config.triad() == generation)
                config.worlds()
                        .promote()
                        .whenComplete(
                                (v, error) -> {
                                    if (error != null)
                                        plugin.getLogger()
                                                .log(
                                                        java.util.logging.Level.SEVERE,
                                                        "Bingo generation failed",
                                                        error);
                                });
        }
    }

    private void restorePvP() {
        if (pvpSuppressed && round != null) {
            setBingoPvP(true);
            pvpSuppressed = false;
        }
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
        deliveredRevision = Long.MIN_VALUE;
    }

    void cancelScatter() {
        if (arrivals != null) arrivals.cancel();
        arrivals = null;
        if (scatterManager != null) scatterManager.cancelPending();
        scatterManager = null;
    }

    @Override
    public void resetArena() {
        cancelLocalTasks();
        releaseCardViews();
        startRules = null;
        restorePvP();
        round = null;
        fireworkSupply = null;
        lastQuitLocations.clear();
        permanentEffects = List.of();

        activeVariant = BingoVariantRules.FIXED_POINTS;
        activeDuration = 0;
    }

    public boolean canUseTeammateCompass(
            Player player, ChampionshipTeam team, BingoRound expected, long generation) {
        return expected != null
                && round == expected
                && stage() == GameStageEnum.PROGRESS
                && team != null
                && team.getMembers().contains(player.getUniqueId())
                && plugin.getTeamManager().getTeamByPlayer(player) == team
                && slot.isCurrentParticipantConnection(generation, player)
                && isGameplayParticipant(player)
                && player.isOnline()
                && !player.isDead()
                && containsWorld(player.getWorld());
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
                            "games.Bingo.unreachable",
                            MapEditorMessages.MAP_EDITOR_BINGO_UNREACHABLE));
            return;
        }
        String name = CoreMessages.formatPlayerName(plugin, target);
        teammateTeleports
                .request(
                        player,
                        targetId,
                        () -> canUseTeammateCompass(player, team, expected, generation),
                        candidate -> canUseTeammateCompass(candidate, team, expected, generation),
                        () ->
                                round == expected
                                        && stage() == GameStageEnum.PROGRESS
                                        && team.getMembers().contains(targetId)
                                        && plugin.getTeamManager().getTeamByPlayer(targetId)
                                                == team,
                        () ->
                                player.sendMessage(
                                        CoreMessages.styled(
                                                        "games.Bingo.sent-to",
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

    @Override
    public void prepareBout(int index) {
        startRules = config.startRules(slot.getRunMode());
        slot.teleportAllPlayers(spectatorSpawn());
        recovery.setMode(GameMode.ADVENTURE);

        recovery.resetParticipants();

        audience.preparation(
                BingoMessages.BINGO_START_PREPARATION,
                BingoMessages.BINGO_START_PREPARATION_TITLE,
                BingoMessages.BINGO_START_PREPARATION_SUBTITLE);

        roundClock()
                .start(
                        startRules.preparationSeconds(),
                        remaining -> {
                            try {
                                if (remaining > 0) audience.preparationCountdown(remaining);
                                else timerBar.clear();
                            } catch (RuntimeException failure) {
                                slot.failCurrentRun(failure);
                            }
                        },
                        () -> {
                            try {
                                placementFlow.placeParticipants();
                            } catch (RuntimeException failure) {
                                slot.failCurrentRun(failure);
                            }
                        });
    }

    /**
     * Called once the async scatter has placed every participant: starts the authoritative final
     * countdown.
     */
    void beginRunningAfterScatter() {
        if (round == null) return;

        startFinalCountdown(
                startRules.finalCountdownSeconds(),
                BingoMessages.BINGO_START_PREPARATION_TITLE,
                BingoMessages.BINGO_GAME_START_TITLE,
                BingoMessages.BINGO_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    void failPlacement(Throwable failure) {
        slot.failCurrentRun(failure);
    }

    void missingWorld() {
        slot.log(
                Level.WARNING,
                MessageConfig.logText("logs.games.Bingo.session.world-tag"),
                MessageConfig.logText(
                        "logs.games.Bingo.session.world-missing", slot.getWorldName()));
        failPlacement(new IllegalStateException("Bingo world unavailable: " + slot.getWorldName()));
    }

    private void beginGameProgress() {
        closePassage = config.worlds().openPortals(generation, (entity, from, to) -> {});
        roundStartTick = ServerTickClock.currentTick();
        fireworkSupply = new BingoFireworkSupply();

        // The world rule covers melee and projectiles. BingoEvents protects teammates throughout.
        setBingoPvP(false);
        pvpSuppressed = true;
        if (!roundClock()
                .start(
                        activeDuration,
                        this::roundTicks,
                        seconds -> {
                            if (round == null) return;

                            int elapsed = Math.max(0, activeDuration - seconds);
                            int graceRemaining =
                                    Math.max(0, startRules.pvpGraceSeconds() - elapsed);
                            if (pvpSuppressed && graceRemaining == 0 && seconds > 0) {
                                setBingoPvP(true);
                                pvpSuppressed = false;
                                audience.actionBar(BingoMessages.BINGO_PVP_STARTED);
                            }
                            String timerTitle =
                                    !pvpSuppressed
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
                            // The boss bar carries the grace clock; only the last moments
                            // interrupt.
                            if (pvpSuppressed && graceRemaining >= 1 && graceRemaining <= 3) {
                                audience.actionBar(
                                        BingoMessages.BINGO_PVP_START_COUNT_DOWN.replace(
                                                "%time%", String.valueOf(graceRemaining)));
                            }
                            if (seconds == 0) return;

                            boolean refillFireworks =
                                    slot.getRunMode()
                                                    != ink.ziip.championshipscore.spi.game
                                                            .GameRunMode.DAILY
                                            && fireworkSupply.shouldRefill(elapsed);
                            for (UUID uuid : participants()) {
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
                        this::finishBout)) return;
        roundTasks().repeat(GameStageEnum.PROGRESS, 1L, 4L, this::pushCards);
        startTimedRemix();
    }

    private long deliveredRevision = Long.MIN_VALUE;

    private void pushCards() {
        if (round == null || round.displayRevision() == deliveredRevision) return;
        for (var id : participants()) {
            var p = Bukkit.getPlayer(id);
            if (p != null) pushCard(p);
        }
        for (var p : slot.getOnlineSpectators()) cardViews.push(p, null);
        deliveredRevision = round.displayRevision();
    }

    void pushCard(Player p) {
        if (round == null) return;
        if (slot.isManagedSpectator(p)) {
            cardViews.push(p, null);
            return;
        }
        if (!contains(p.getUniqueId())) return;
        var team = plugin.getTeamManager().getTeamByPlayer(p);
        if (team != null) cardViews.push(p, team);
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
                                            case BLIND -> "games.Bingo.remix-blind";
                                            case VARIATION -> {
                                                for (UUID uuid : participants()) {
                                                    Player player = Bukkit.getPlayer(uuid);
                                                    if (player != null
                                                            && isGameplayParticipant(player))
                                                        scheduledRound.ensureLayoutBaselines(
                                                                player);
                                                }
                                                yield "games.Bingo.remix-variation";
                                            }
                                            case FINALE -> "games.Bingo.remix-finale";
                                            default ->
                                                    throw new IllegalStateException(
                                                            "Unexpected remix");
                                        };
                                audience.message(MessageConfig.codeText(key));
                            }
                            if (change.end() != null) settle();
                        });
    }

    boolean canObserve(Player player) {
        return player != null
                && round != null
                && stage() == GameStageEnum.PROGRESS
                && Bukkit.getPlayer(player.getUniqueId()) == player
                && isGameplayParticipant(player)
                && (arrivals == null || !arrivals.pending(player.getUniqueId()));
    }

    /** Inventory changes settle next tick; duplicate events retain the first scheduled check. */
    void requestProgressCheck(Player player) {
        if (!canObserve(player)) return;
        BingoRound requestedRound = round;
        var layout = requestedRound.layoutProgress();
        long generation = slot.captureGameGeneration();
        if (progressChecks == null) progressChecks = new PlayerProgressChecks(plugin);
        progressChecks.request(
                player,
                layout,
                () ->
                        round == requestedRound
                                && requestedRound.layoutProgress() == layout
                                && slot.isCurrentParticipantConnection(generation, player)
                                && canObserve(player),
                () -> checkPlayerProgress(player));
    }

    private record Observation(ChampionshipTeam team, long tick) {}

    private @Nullable Observation observe(Player player) {
        if (!canObserve(player)) return null;
        long tick = roundTicks();
        if (tick >= activeDuration * 20L) return null;
        var team = plugin.getTeamManager().getTeamByPlayer(player);
        return team == null ? null : new Observation(team, tick);
    }

    public void checkPlayerProgress(Player player) {
        var check = observe(player);
        if (check == null) return;
        for (var done : round.tryCompleteItems(player, check.team(), check.tick()))
            announceCompletion(player, done);
        for (var done : round.tryCompleteStatistics(player, check.team(), check.tick()))
            announceCompletion(player, done);
        pollEvents(player, check);
    }

    private void pollEvents(Player player, Observation check) {
        for (var done : round.tryCompletePollableEvents(player, check.team(), check.tick()))
            announceCompletion(player, done);
    }

    void onEventSignal(Player player, String trigger, String param) {
        var check = observe(player);
        if (check != null)
            round.tryCompleteEventSignal(
                            player, check.team(), trigger, param == null ? "" : param, check.tick())
                    .ifPresent(task -> announceCompletion(player, task));
    }

    void recordEventDistinct(Player player, String bucket, String value) {
        var check = observe(player);
        if (check == null) return;
        round.eventTracker().recordDistinct(player.getUniqueId(), bucket, value);
        pollEvents(player, check);
    }

    void recordRidingMovement(
            Player player,
            org.bukkit.Statistic statistic,
            double centimeters,
            BingoRidingTravel.Source source) {
        var check = observe(player);
        if (check == null) return;
        for (var done :
                round.riding(player, check.team(), statistic, centimeters, source, check.tick()))
            announceCompletion(player, done);
    }

    void recordEventCount(Player player, String bucket) {
        var check = observe(player);
        if (check == null) return;
        round.eventTracker().increment(player.getUniqueId(), bucket);
        pollEvents(player, check);
    }

    void onAdvancement(Player player, Advancement advancement) {
        var check = observe(player);
        if (check == null) return;
        round.eventTracker().recordAdvancement(player.getUniqueId(), advancement);
        round.tryCompleteAdvancement(player, check.team(), advancement, check.tick())
                .ifPresent(task -> announceCompletion(player, task));
        pollEvents(player, check);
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
        if (team != null && slot.getRunMode() == GameRunMode.DAILY) {
            List<ChampionshipTeam> progressed =
                    round.variant().remix() == BingoRemix.COOP ? round.teams() : List.of(team);
            for (ChampionshipTeam member : progressed)
                plugin.getDailyManager()
                        .statsManager()
                        .recordBingoProgress(
                                slot,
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
                                        .replace(
                                                "%player%",
                                                CoreMessages.formatPlayerName(plugin, player))
                                        .replace("%points%", String.valueOf(delta)))
                        .replaceText(
                                builder ->
                                        builder.matchLiteral("%task%")
                                                .replacement(task.data.getName()));
        Set<UUID> audienceIds = new HashSet<>(participants());
        audienceIds.addAll(slot.getSpectatorUniqueIds());
        for (UUID audienceId : audienceIds) {
            Player audience = Bukkit.getPlayer(audienceId);
            if (audience != null) audience.sendMessage(message);
        }
        if (team != null) {
            // Anyone who earned points already heard their score cue.
            Set<UUID> scored = new HashSet<>();
            for (var award : completion.awards()) scored.add(award.playerId());
            for (Player teammate : team.getOnlinePlayers())
                if (!scored.contains(teammate.getUniqueId())
                        && isGameplayParticipant(teammate)
                        && !teammate.isDead())
                    teammate.playSound(
                            teammate.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, .3F, 1.5F);
        }
        if (completion.end() != null) {
            BingoRound completedRound = round;
            laterInGame(
                    1L,
                    () -> {
                        if (round == completedRound) settle();
                    });
        }
    }

    /** Ensures the participant's card remains available without disturbing the starter kit. */
    public void ensureCardFor(Player player) {
        if (player == null || round == null || player.isDead()) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return;
        cardViews.push(player, team);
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
        return Math.max(0L, ServerTickClock.currentTick() - roundStartTick);
    }

    /**
     * Toggles PvP on every bingo dimension (overworld/nether/end) via the PVP gamerule
     * (World.setPVP is deprecated since 1.21.9). The gamerule covers melee and projectiles in one
     * toggle, so the grace needs no per-event cancellation.
     */
    private void setBingoPvP(boolean enabled) {
        BingoWorldRules.setPvp(generation.worlds(), enabled);
    }

    @Override
    public Location spectatorSpawn() {
        return generation.overworld().getSpawnLocation();
    }

    @Override
    public void showSpectatorOverlay(@NotNull Player player) {
        cardViews.forget(player.getUniqueId());
        ensureCardsForSpectator(player);
    }

    @Override
    public void clearSpectatorOverlay(@NotNull Player player) {
        cardViews.resetSelection(player.getUniqueId());
        cardViews.forget(player.getUniqueId());
        removeSpectatorCards(player);
    }

    static final int SPECTATOR_CARD_SLOT = 7;

    public ChampionshipTeam spectatorCardTeam(UUID viewer) {
        return cardViews.selectedTeam(viewer);
    }

    public boolean handleSpectatorTool(Player player, SpectatorControlAction action) {
        if (!slot.isManagedSpectator(player) || round == null) return false;
        if (action.slot() != SPECTATOR_CARD_SLOT
                || !CardMapItem.isCard(player.getInventory().getItem(action.slot()))) return false;
        if (action.rightClick() || action.inventoryClick())
            ink.ziip.championshipscore.games.bingo.gui.CardItemListener.openSpectatorCard(
                    player, this);
        else {
            cardViews.cycle(player.getUniqueId());
            if (plugin.getSidebarManager() != null) plugin.getSidebarManager().invalidate(player);
            ensureCardsForSpectator(player);
        }
        return true;
    }

    private void ensureCardsForSpectator(Player player) {
        removeSpectatorCards(player);
        if (round == null) return;

        var card = cardViews.spectatorCard(player);
        if (card == null) return;
        player.getInventory().setItem(SPECTATOR_CARD_SLOT, card);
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
                activeVariant.remix() == BingoRemix.NETHER
                        ? generation.nether()
                        : generation.overworld();
        return world != null ? world.getSpawnLocation() : null;
    }

    public void recoverRespawn(Player player, boolean death) {
        long generation = slot.captureGameGeneration();
        if (!slot.isCurrentParticipantConnection(generation, player)
                || !isGameplayParticipant(player)) return;
        GameStageEnum stage = stage();
        if (stage != GameStageEnum.PREPARATION
                && stage != GameStageEnum.COUNTDOWN
                && stage != GameStageEnum.PROGRESS) return;
        cardViews.forget(player.getUniqueId());
        if (respawnRecovery == null) respawnRecovery = new PlayerRespawnRecovery(plugin);
        java.util.function.BooleanSupplier current =
                () ->
                        slot.isCurrentParticipantConnection(generation, player)
                                && isGameplayParticipant(player)
                                && (stage() == GameStageEnum.PREPARATION
                                        || stage() == GameStageEnum.COUNTDOWN
                                        || stage() == GameStageEnum.PROGRESS);
        Runnable restore =
                () -> {
                    if (stage() == GameStageEnum.PROGRESS || stage() == GameStageEnum.COUNTDOWN)
                        ensureKitAndCard(player);
                };
        java.util.function.Supplier<Location> destination =
                () ->
                        ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRespawnLocations
                                .recoveryDestination(
                                        player, this::containsWorld, this::getRespawnLocation);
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
    boolean containsWorld(World world) {
        return generation.contains(world);
    }

    @Override
    protected void beforeSettlement() {
        cancelLocalTasks();
        if (stage() == GameStageEnum.WAITING || stage() == GameStageEnum.END) return;

        restorePvP();

        // Resolve the winner and stamp the outcome so the card-map renderer paints the win overlay.

        if (round != null) {
            ChampionshipTeam winner = round.finish();
            pushCards();
            if (slot.getRunMode() == GameRunMode.DAILY)
                plugin.getDailyManager().statsManager().recordBingoWinner(slot, winner);
            if (winner != null) {
                winnerAnnouncement =
                        BingoMessages.BINGO_GAME_WINNER
                                .replace("%team%", winner.getColoredName())
                                .replace("%points%", String.valueOf(round.score(winner)));
            }
        }

        recovery.clearInventories();
    }

    @Override
    protected void publishResult() {
        if (winnerAnnouncement != null) audience.message(winnerAnnouncement);
        audience.end(BingoMessages.BINGO_GAME_END_TITLE, BingoMessages.BINGO_GAME_END_SUBTITLE);
        audience.message(slot.getTeamPointsRank());
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        cancelTeammateTeleports(player.getUniqueId());
        if (slot.notAreaPlayer(player)) return;
        if (activeVariant.difficulty().clearsInventoryOnDeath()) event.getDrops().clear();
    }

    @Override
    protected void onRuntimePlayerRemoved(UUID id, @Nullable Player player) {
        retireParticipant(id, player);
        lastQuitLocations.remove(id);
    }

    private void retireParticipant(UUID id, @Nullable Player player) {
        cardViews.forget(id);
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
        if (slot.notAreaPlayer(player)) return;
        // Before live play, a new connection joins the placement batch instead.
        if (stage() == GameStageEnum.PROGRESS
                && !PlayerStateService.needsRespawn(player)
                && containsWorld(player.getWorld())) {
            lastQuitLocations.put(player.getUniqueId(), player.getLocation());
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        cardViews.forget(player.getUniqueId());
        if (slot.notAreaPlayer(player)) return;

        GameStageEnum stage = stage();
        if (arrivals != null
                && round != null
                && (stage == GameStageEnum.PREPARATION
                        || stage == GameStageEnum.COUNTDOWN
                        || stage == GameStageEnum.PROGRESS)) {
            if (!placementFlow.prepareParticipant(player)) return;
            refreshVitals(player);
            var id = player.getUniqueId();
            Location last = lastQuitLocations.remove(id);
            if (last != null && last.getWorld() != null) {
                var placement = arrivals;
                var done = placement.placing(List.of(id));
                slot.scheduleGameplayAction(
                        player,
                        () -> {
                            if (arrivals != placement) return;
                            if (player.teleport(last)) {
                                player.setFallDistance(0f);
                                player.setFireTicks(0);
                            } else placementFlow.scatter(List.of(player), false);
                            done.run();
                        },
                        1L);
            } else placementFlow.scatter(List.of(player), false);
            return;
        }
        // Loading, introduction and results are owned by ParticipantRecovery. During the
        // preparation timer the roster will be read again when placement begins.
        if (stage == GameStageEnum.PREPARATION
                && arrivals == null
                && slot.isCurrentParticipantConnection(slot.captureGameGeneration(), player)
                && isGameplayParticipant(player)) {
            player.setGameMode(GameMode.ADVENTURE);
            player.teleport(spectatorSpawn());
        }
    }

    /**
     * Re-issues the starter kit (only when the player doesn't already have it - see {@link
     * BingoStarterKit#hasKit}) and ensures they hold their team's card map. The single kit
     * (re-)issuance path used on both death-respawn and mid-round reconnect, so the gating lives in
     * one place and the non-stacking tools can never duplicate.
     */
    public void ensureKitAndCard(Player player) {
        if (player == null || slot.notAreaPlayer(player)) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return;
        BingoStarterKitService.ensureKitAndCard(
                player,
                () -> {
                    boolean dailyRun = slot.getRunMode() == GameRunMode.DAILY;
                    BingoStarterKit.give(
                            plugin.getMovementAuthority(),
                            player,
                            team,
                            activeVariant.remix(),
                            dailyRun);
                },
                () -> ensureCardFor(player));
        ensurePermanentEffects(player);
    }

    /**
     * Re-applies any permanent effect the participant is currently missing (no-op outside a round
     * where {@link #permanentEffects} is empty). Delegates to {@link BingoPermanentEffects#ensure},
     * which never overwrites active temporary buffs. Called from the per-second tracker, {@link
     * #ensureKitAndCard} (respawn) and {@link #refreshVitals} (reconnect) so effects survive every
     * kind of mid-round drop.
     */
    void ensurePermanentEffects(Player player) {
        if (permanentEffects.isEmpty() || player == null) return;
        BingoPermanentEffects.ensure(player, permanentEffects);
    }

    /**
     * Sets a participant to SURVIVAL with full vitals and no potion effects (used on reconnect).
     */
    private void refreshVitals(Player player) {
        slot.scheduleGameplayAction(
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

    private String winnerAnnouncement;

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        BingoSidebar.contribute(this, sidebar);
    }

    @Override
    public ChampionshipTeam inspectedTeam(UUID viewer) {
        return spectatorCardTeam(viewer);
    }
}
