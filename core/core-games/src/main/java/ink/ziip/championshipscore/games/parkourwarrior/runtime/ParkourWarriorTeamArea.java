package ink.ziip.championshipscore.games.parkourwarrior.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ParkourWarriorMessages;
import ink.ziip.championshipscore.core.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.core.game.instance.multiteam.RaceCompletion;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourCourseLoader;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.parkourwarrior.model.CCSelection;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckPointTypeEnum;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckpoint;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.Map;

public class ParkourWarriorTeamArea extends BaseMultiTeamGameInstance {
    private final Map<UUID, ParkourRunner> runners = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Long> backConfirmUntil = new java.util.concurrent.ConcurrentHashMap<>();
    private List<PKWCheckpoint> checkpoints = List.of();
    private final Map<ChampionshipTeam, Double> gamePointsMultiplier = new HashMap<>();
    private final String visibilityOwner = "game:parkour-warrior:" + UUID.randomUUID();
    private final int copyIndex;
    private final CheckpointSound checkpointSound;

    @FunctionalInterface
    interface CheckpointSound {
        void play(Player player, boolean completed);
    }

    private boolean timedOut;

    /** PROGRESS start of the current run; the zero point for DAILY fastest-finish records. */
    private long progressStartNanos;

    public ParkourWarriorTeamArea(RuntimePlugin plugin, ParkourWarriorConfig parkourWarriorConfig) {
        this(plugin, parkourWarriorConfig, 0, true);
    }

    public ParkourWarriorTeamArea(
            RuntimePlugin plugin,
            ParkourWarriorConfig parkourWarriorConfig,
            int copyIndex,
            boolean initializeConfig) {
        this(
                plugin,
                parkourWarriorConfig,
                copyIndex,
                initializeConfig,
                (player, completed) ->
                        player.playSound(
                                player,
                                completed
                                        ? Sound.ENTITY_PLAYER_LEVELUP
                                        : Sound.ENTITY_FIREWORK_ROCKET_LAUNCH,
                                1,
                                1));
    }

    ParkourWarriorTeamArea(
            RuntimePlugin plugin,
            ParkourWarriorConfig parkourWarriorConfig,
            int copyIndex,
            boolean initializeConfig,
            CheckpointSound checkpointSound) {
        super(
                plugin,
                GameTypeEnum.ParkourWarrior,
                new ParkourWarriorHandler(plugin),
                parkourWarriorConfig);
        if (initializeConfig) getGameConfig().initializeConfiguration(plugin.getFolder());

        this.copyIndex = copyIndex;
        this.checkpointSound = Objects.requireNonNull(checkpointSound);

        getGameHandler().setParkourWarriorTeamArea(this);

        transitionTo(GameStageEnum.WAITING);
    }

    @Override
    public int getCopyIndex() {
        return copyIndex;
    }

    @Override
    protected boolean sharesOverlappingTrackCoordinates() {
        var manager = plugin.getGameManager().getAreaManager(GameTypeEnum.ParkourWarrior);
        return manager != null
                && manager.getMapInstances(getGameConfig().getConfigName()).size() > 1;
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        checkpoints = ParkourCourseLoader.load(getGameConfig());
        List<Location> destinations = new ArrayList<>();
        var start = getGameConfig().getPlayerSpawnPoint();
        if (start != null) destinations.add(start);
        for (var checkpoint : checkpoints)
            if (checkpoint.getSpawn() != null) destinations.add(checkpoint.getSpawn());
        return destinations;
    }

    public synchronized void handlePlayerMove(Player player) {
        if (!canAdvance(player)) return;
        UUID uuid = player.getUniqueId();
        var runner = runners.get(uuid);
        if (runner == null) return;

        Location location = player.getLocation();
        var current = runner.current();
        for (PKWCheckpoint checkpoint : checkpoints) {
            if (checkpoint == current || !checkpoint.getEnter().isInside(location)) continue;
            Integer completed = runner.reached(checkpoint);
            if (completed != null && completed == checkpoint.getSubCheckpoints().size() - 1) return;
            enterCheckpoint(player, checkpoint, runner);
            return;
        }
        if (current == null) return;
        int completed = runner.reached(current);
        List<CCSelection> sections = current.getSubCheckpoints();
        for (int index = completed + 1; index < sections.size(); index++) {
            if (!sections.get(index).isInside(location)) continue;
            advanceCheckpoint(player, current, index, runner);
            return;
        }
    }

    private boolean canAdvance(Player player) {
        return !isDisposed()
                && getGameStageEnum() == GameStageEnum.PROGRESS
                && isGameplayParticipant(player)
                && !isFinishedPlayer(player.getUniqueId());
    }

    private void enterCheckpoint(Player player, PKWCheckpoint checkpoint, ParkourRunner runner) {
        runner.enter(checkpoint, checkpoint.getEnter().getLocation(checkpointYaw(checkpoint)));
        announceCheckpoint(
                player,
                checkpoint,
                ParkourWarriorMessages.PARKOUR_WARRIOR_SUB_CHECKPOINT_ENTERED,
                -1);
        if (checkpoint.getType() == PKWCheckPointTypeEnum.main) {
            player.getInventory().remove(Material.BARRIER);
            backConfirmUntil.remove(player.getUniqueId());
        } else {
            giveBackToolToPlayer(player);
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("ux-p0.pkw-branch-hint", checkpoint.getName()));
        }
        checkpointSound.play(player, false);
    }

    private void advanceCheckpoint(
            Player player, PKWCheckpoint checkpoint, int index, ParkourRunner runner) {
        UUID uuid = player.getUniqueId();
        runner.advance(
                index,
                checkpoint.getSubCheckpoints().get(index).getLocation(checkpointYaw(checkpoint)));
        recordDailyProgress(uuid, false);
        checkpointSound.play(player, false);
        announceCheckpoint(
                player,
                checkpoint,
                ParkourWarriorMessages.PARKOUR_WARRIOR_SUB_CHECKPOINT_ARRIVED,
                index);
        if (index != checkpoint.getSubCheckpoints().size() - 1) return;
        if (checkpoint.getType() == PKWCheckPointTypeEnum.fin) {
            finishRun(player, checkpoint);
            return;
        }
        if (checkpoint.getType() == PKWCheckPointTypeEnum.sub) {
            runner.returnToBranch(false);
            teleportPlayerToSpawnPoint(player, false);
        }
        announceCheckpoint(
                player,
                checkpoint,
                ParkourWarriorMessages.PARKOUR_WARRIOR_SUB_CHECKPOINT_COMPLETED,
                -1);
        checkpointSound.play(player, true);
        player.getInventory().remove(Material.BARRIER);
    }

    private static float checkpointYaw(PKWCheckpoint checkpoint) {
        return checkpoint.getType() == PKWCheckPointTypeEnum.sub ? 90f : 0f;
    }

    private void announceCheckpoint(
            Player player, PKWCheckpoint checkpoint, String template, int index) {
        String message =
                MessageTemplate.render(
                        template,
                        Map.of(
                                "%player%",
                                        CoreMessages.formatPlayerName(
                                                player.getName(),
                                                plugin.getTeamManager().getTeamByPlayer(player)),
                                "%checkpoint%", checkpoint.getName(),
                                "%sub-checkpoint%", String.valueOf(index + 1)));
        audience().spectatorMessage(message);
        player.sendMessage(message);
    }

    private void recordDailyProgress(UUID uuid, boolean finished) {
        if (getRunMode() != GameRunMode.DAILY) return;
        long durationMillis =
                finished && progressStartNanos > 0L
                        ? Math.max(0L, (System.nanoTime() - progressStartNanos) / 1_000_000L)
                        : -1L;
        plugin.getDailyManager()
                .statsManager()
                .recordParkourWarriorProgress(
                        this, uuid, getPlayerProgress(uuid).stars(), finished, durationMillis);
    }

    private void finishRun(Player player, PKWCheckpoint checkpoint) {
        UUID uuid = player.getUniqueId();
        // Mark completion before spectator transitions or messages can cause another callback.
        var runner = runners.get(uuid);
        if (runner == null || !runner.finish(checkpoint)) return;
        recordDailyProgress(uuid, true);
        if (getRunMode() != GameRunMode.DAILY) {
            var team = plugin.getTeamManager().getTeamByPlayer(player);
            if (team != null)
                gamePointsMultiplier.merge(
                        team, checkpoint.getPointMultiplier(getGameConfig()), Double::sum);
        }
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(player, this, getSpectatorSpawnLocation());
        hideAndShowPlayer(player);
        announceCheckpoint(
                player,
                checkpoint,
                ParkourWarriorMessages.PARKOUR_WARRIOR_END_CHECKPOINT_COMPLETED,
                -1);
        checkpointSound.play(player, true);
        checkCompletion();
    }

    @Override
    protected void checkCompletion() {
        if (RaceCompletion.ready(this, this::isFinishedPlayer)) endGame();
    }

    @Override
    protected void onRuntimePlayerRemoved(
            UUID id, @org.jetbrains.annotations.Nullable Player player) {
        runners.remove(id);
        backConfirmUntil.remove(id);
        plugin.getVisibilityManager().release(id, visibilityOwner);
    }

    public ParkourTally getPlayerProgress(UUID id) {
        var runner = runners.get(id);
        return runner == null ? ParkourTally.EMPTY : runner.tally();
    }

    public boolean isFinishedPlayer(@NotNull UUID id) {
        var runner = runners.get(id);
        return runner != null && runner.finished();
    }

    static boolean shouldRestoreFinishedPlayerAsSpectator(GameStageEnum stage, boolean finished) {
        return stage == GameStageEnum.PROGRESS && finished;
    }

    public synchronized void requestBackToMainSpawnPoint(Player player) {
        if (!canAdvance(player)) return;
        UUID uuid = player.getUniqueId();
        var runner = runners.get(uuid);
        if (runner == null || runner.current() == null) return;
        long now = System.currentTimeMillis();
        Long deadline = backConfirmUntil.get(uuid);
        if (deadline == null || now > deadline) {
            backConfirmUntil.put(uuid, now + 3000L);
            CoreMessages.sendActionBar(player, MessageConfig.codeText("ux-p0.pkw-back-confirm"));
            playCue(player, () -> Sound.UI_BUTTON_CLICK, 0.65F, 1.0F);
            return;
        }
        backToMainSpawnPoint(player);
    }

    public synchronized void backToMainSpawnPoint(Player player) {
        if (!canAdvance(player)) return;
        UUID uuid = player.getUniqueId();
        var runner = runners.get(uuid);
        if (runner == null || runner.current() == null) return;
        backConfirmUntil.remove(uuid);
        runner.returnToBranch(true);
        player.getInventory().remove(Material.BARRIER);
        player.teleport(runner.spawn());
        CoreMessages.sendActionBar(player, MessageConfig.codeText("ux-p0.pkw-back-returned"));
        playCue(player, () -> Sound.BLOCK_NOTE_BLOCK_PLING, 0.65F, 1.15F);
    }

    private static void playCue(
            Player player, java.util.function.Supplier<Sound> sound, float volume, float pitch) {
        try {
            player.playSound(player.getLocation(), sound.get(), volume, pitch);
        } catch (LinkageError | RuntimeException ignored) {
            // Headless unit test environments do not bootstrap Paper's Sound registry.
        }
    }

    public void giveBackToolToPlayer(Player player) {
        ItemStack barrier = new ItemStack(Material.BARRIER);
        ItemMeta meta = barrier.getItemMeta();
        if (meta != null) {
            meta.displayName(
                    LegacyText.component(ParkourWarriorMessages.PARKOUR_WARRIOR_KITS_BACK_TOOL_NAME)
                            .decoration(TextDecoration.ITALIC, false));
            meta.lore(
                    List.of(
                            LegacyText.component(MessageConfig.codeText("ux-p0.pkw-back-tool-lore"))
                                    .decoration(TextDecoration.ITALIC, false)));
        }
        barrier.setItemMeta(meta);

        player.getInventory().setItem(8, barrier);
    }

    public void calculatePoints() {
        for (UUID id : getGamePlayers()) {
            var runner = runners.get(id);
            if (runner == null) continue;
            long points = runner.tally().points(getGameConfig());
            if (points == 0) continue;
            var team = plugin.getTeamManager().getTeamByPlayer(id);
            if (team == null) continue;
            double multiplier =
                    getRunMode() == GameRunMode.DAILY
                            ? runner.dailyMultiplier(timedOut)
                            : 1 + gamePointsMultiplier.getOrDefault(team, 0d);
            addPlayerPoints(
                    id,
                    BigDecimal.valueOf(points)
                            .multiply(BigDecimal.valueOf(multiplier))
                            .setScale(2, RoundingMode.HALF_UP)
                            .doubleValue());
        }
    }

    private Location spawn(UUID id) {
        var runner = runners.get(id);
        return runner == null ? getGameConfig().getPlayerSpawnPoint() : runner.spawn();
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return getGameConfig().getSpectatorSpawnPoint();
    }

    @Override
    protected void prepareArena() {
        // Players may enter from map editing/creative mode. Changing to ADVENTURE does not
        // clear Bukkit's allowFlight flag, so explicitly revoke flight before the run starts.
        disableFlightForGamePlayers();
    }

    @Override
    protected void startFormalPreparation() {
        runners.clear();
        for (UUID id : getGamePlayers())
            runners.put(id, new ParkourRunner(getGameConfig().getPlayerSpawnPoint()));

        teleportAllPlayers(getGameConfig().getPlayerSpawnPoint());
        setParticipantMode(GameMode.ADVENTURE);
        disableFlightForGamePlayers();

        resetParticipants();

        giveBootToAllPlayers();

        for (UUID uuid : getGamePlayers())
            plugin.getVisibilityManager()
                    .seeTeammates(
                            uuid,
                            visibilityOwner,
                            MessageConfig.codeText(
                                    "parkour-warrior-team-area.start-formal-preparation-1"));

        plugin.getTeamManager().setCollision(false);

        announceGamePreparation(ParkourWarriorMessages.PARKOUR_WARRIOR_START_PREPARATION);

        startGameProgress();
    }

    protected void startGameProgress() {
        startFinalCountdown(
                ParkourWarriorMessages.PARKOUR_WARRIOR_GAME_START_SOON_TITLE,
                ParkourWarriorMessages.PARKOUR_WARRIOR_GAME_START_TITLE,
                ParkourWarriorMessages.PARKOUR_WARRIOR_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        timedOut = false;
        progressStartNanos = System.nanoTime();
        roundClock()
                .start(
                        getGameConfig().getTimer(),
                        seconds -> {
                            int suddenDeathWarning = seconds - getGameConfig().getSuddenDeath();
                            if (suddenDeathWarning >= 1 && suddenDeathWarning <= 10) {
                                audience()
                                        .actionBar(
                                                ParkourWarriorMessages
                                                        .PARKOUR_WARRIOR_SUDDEN_DEATH_START_COUNT_DOWN
                                                        .replace(
                                                                "%time%",
                                                                String.valueOf(
                                                                        suddenDeathWarning)));
                            }
                            if (seconds == getGameConfig().getSuddenDeath()) {
                                audience()
                                        .actionBar(
                                                ParkourWarriorMessages
                                                        .PARKOUR_WARRIOR_START_SUDDEN_DEATH);
                                audience()
                                        .title(
                                                ParkourWarriorMessages
                                                        .PARKOUR_WARRIOR_START_SUDDEN_DEATH_TITLE,
                                                ParkourWarriorMessages
                                                        .PARKOUR_WARRIOR_START_SUDDEN_DEATH_SUBTITLE);
                                audience().participantSound(Sound.BLOCK_BELL_USE, 1, 1.2F);
                            }

                            String timerTemplate =
                                    seconds <= getGameConfig().getSuddenDeath()
                                            ? ParkourWarriorMessages
                                                    .PARKOUR_WARRIOR_SUDDEN_DEATH_COUNT_DOWN
                                            : ParkourWarriorMessages
                                                    .PARKOUR_WARRIOR_ACTION_BAR_COUNT_DOWN;
                            timerBar.show(
                                    timerTemplate.replace(
                                            "%time%", CoreMessages.bossBarTime(seconds)),
                                    seconds,
                                    getGameConfig().getTimer());
                        },
                        () -> {
                            timedOut = true;
                            endGame();
                        });
    }

    private void giveBootToAllPlayers() {
        for (UUID uuid : getGamePlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) giveTeamBoots(player);
        }
    }

    private void giveTeamBoots(Player player) {
        if (!isGameplayParticipant(player)) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team != null) player.getInventory().setBoots(team.getBoots());
    }

    public void hideOnlinePlayers(Player player) {
        if (player != null)
            plugin.getVisibilityManager()
                    .seeTeammates(
                            player.getUniqueId(),
                            visibilityOwner,
                            MessageConfig.codeText(
                                    "parkour-warrior-team-area.start-formal-preparation-1"));
    }

    public void showOnlinePlayers(Player player) {
        if (player != null)
            plugin.getVisibilityManager().release(player.getUniqueId(), visibilityOwner);
    }

    public void hideAndShowPlayer(Player player) {
        UUID uuid = player.getUniqueId();
        boolean activeRunner = getGamePlayers().contains(uuid) && !isFinishedPlayer(uuid);
        if (activeRunner) hideOnlinePlayers(player);
        else showOnlinePlayers(player);
        plugin.getVisibilityManager().reconcilePlayer(uuid);
    }

    @Override
    public void endGame() {
        // END guard keeps the timer and the all-finished early end from settling twice.
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;

        roundClock().cancel();

        if (isSettlementAllowed()) calculatePoints();

        recovery().clearInventories();

        // Concurrent DAILY copies share the global collision switch; only the last running copy may
        // restore it, otherwise players of the still-running copy would start pushing each other.
        boolean anotherCopyRunning =
                plugin
                        .getGameManager()
                        .manager(GameModule.PARKOUR_WARRIOR)
                        .getRuntimeInstances()
                        .stream()
                        .anyMatch(
                                area ->
                                        area != this
                                                && area.getGameStageEnum() != GameStageEnum.WAITING
                                                && area.getGameStageEnum() != GameStageEnum.END);
        if (!anotherCopyRunning) plugin.getTeamManager().setCollision(true);

        plugin.getVisibilityManager().releaseAll(getGamePlayers(), visibilityOwner);

        beginPostGameSettlement();

        setParticipantMode(GameMode.ADVENTURE);

        resetParticipants();

        finishGameSettlement(
                () -> {
                    announceGameEnd(
                            ParkourWarriorMessages.PARKOUR_WARRIOR_GAME_END_TITLE,
                            ParkourWarriorMessages.PARKOUR_WARRIOR_GAME_END_SUBTITLE);
                    audience().message(getTeamPointsRank());
                });
    }

    public void teleportPlayerToSpawnPoint(Player player, boolean broadcast) {
        player.teleport(spawn(player.getUniqueId()));
        if (broadcast) {
            String name = CoreMessages.formatPlayerName(plugin, player);
            player.sendActionBar(
                    LegacyText.component(
                            ParkourWarriorMessages.PARKOUR_WARRIOR_FALL_INTO_VOID.replace(
                                    "%player%", name)));
        }
    }

    @Override
    public void resetArea() {
        plugin.getVisibilityManager().releaseAll(getGamePlayers(), visibilityOwner);
        runners.clear();
        checkpoints = List.of();
        gamePointsMultiplier.clear();
        timedOut = false;
        progressStartNanos = 0L;
    }

    @Override
    public ParkourWarriorConfig getGameConfig() {
        return (ParkourWarriorConfig) gameConfig;
    }

    @Override
    public ParkourWarriorHandler getGameHandler() {
        return (ParkourWarriorHandler) gameHandler;
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {}

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {}

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (notAreaPlayer(player)) return;
        GameStageEnum stage = getGameStageEnum();
        if (shouldRestoreFinishedPlayerAsSpectator(stage, isFinishedPlayer(player.getUniqueId()))) {
            plugin.getGameManager()
                    .getSpectatorManager()
                    .enterParticipantSpectator(player, this, getSpectatorSpawnLocation());
            hideAndShowPlayer(player);
            return;
        }
        if (stage == GameStageEnum.PREPARATION
                || stage == GameStageEnum.COUNTDOWN
                || stage == GameStageEnum.PROGRESS) {
            player.teleport(spawn(player.getUniqueId()));
            player.setGameMode(GameMode.ADVENTURE);
            player.setFlying(false);
            player.setAllowFlight(false);
            giveTeamBoots(player);
            if (stage == GameStageEnum.PROGRESS) {
                var runner = runners.get(player.getUniqueId());
                if (runner != null
                        && runner.current() != null
                        && runner.current().getType() != PKWCheckPointTypeEnum.main) {
                    giveBackToolToPlayer(player);
                }
                hideAndShowPlayer(player);
            }
            return;
        }
        recovery().teleportToLobby(player);
        player.setGameMode(GameMode.ADVENTURE);
        player.setFlying(false);
        player.setAllowFlight(false);
    }

    private void disableFlightForGamePlayers() {
        for (UUID uuid : getGamePlayers()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                player.setFlying(false);
                player.setAllowFlight(false);
            }
        }
    }
}
