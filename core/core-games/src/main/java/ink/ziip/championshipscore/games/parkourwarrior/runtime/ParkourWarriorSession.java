package ink.ziip.championshipscore.games.parkourwarrior.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ParkourWarriorMessages;
import ink.ziip.championshipscore.core.game.instance.multiteam.RaceCompletion;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.PresentationLease;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourCourseLoader;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.parkourwarrior.model.CCSelection;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckPointTypeEnum;
import ink.ziip.championshipscore.games.parkourwarrior.model.PKWCheckpoint;
import ink.ziip.championshipscore.games.parkourwarrior.presentation.ParkourWarriorSidebar;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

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

public class ParkourWarriorSession extends MultiTeamMatchSession<ParkourWarriorConfig> {
    private final Map<UUID, ParkourRunner> runners = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Long> backConfirmUntil = new java.util.concurrent.ConcurrentHashMap<>();
    private List<PKWCheckpoint> checkpoints = List.of();
    private final Map<ChampionshipTeam, Double> gamePointsMultiplier = new HashMap<>();
    private final String visibilityOwner = "game:parkour-warrior:" + UUID.randomUUID();

    private final CheckpointSound checkpointSound;

    @FunctionalInterface
    interface CheckpointSound {
        void play(Player player, boolean completed);
    }

    private boolean timedOut;
    private boolean suddenDeath;
    private long roundGeneration;
    private PresentationLease collisions;

    boolean terminal(UUID id) {
        var runner = runners.get(id);
        return runner != null && runner.terminal();
    }

    private void invalidateRecovery() {
        roundGeneration++;
        suddenDeath = false;
        backConfirmUntil.clear();
    }

    boolean eliminateOnFailure(Player player) {
        if (!suddenDeath || stage() != GameStageEnum.PROGRESS || !current()) return false;
        UUID id = player.getUniqueId();
        var runner = runners.get(id);
        if (runner != null && runner.eliminate()) {
            backConfirmUntil.remove(id);
            respawns.sideline(player, SidelineReason.ELIMINATED, spectatorSpawn());
            hideAndShowPlayer(player);
            checkCompletion();
        }
        return true;
    }

    /** PROGRESS start of the current run; the zero point for DAILY fastest-finish records. */
    private long progressStartTick = -1L;

    private final ParkourWarriorEvents bindings = new ParkourWarriorEvents(this);

    @Override
    protected void onOpen() {
        bindings.open(events);
    }

    public ParkourWarriorSession(SessionContext<ParkourWarriorConfig> request) {
        this(
                request,
                (player, completed) -> {
                    // A section ending the obstacle also emits the completion callback.
                    if (!completed) SoundCueProfile.step().play(player);
                });
    }

    ParkourWarriorSession(SessionContext<ParkourWarriorConfig> request, CheckpointSound sound) {
        super(request);
        checkpointSound = Objects.requireNonNull(sound);
    }

    @Override
    public Collection<Location> preloadLocations() {
        checkpoints = ParkourCourseLoader.load(config);
        List<Location> destinations = new ArrayList<>();
        var start = config.getPlayerSpawnPoint();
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
        return current()
                && stage() == GameStageEnum.PROGRESS
                && isGameplayParticipant(player)
                && !terminal(player.getUniqueId());
    }

    private void enterCheckpoint(Player player, PKWCheckpoint checkpoint, ParkourRunner runner) {
        runner.enter(checkpoint, checkpoint.getEnter().getLocation(checkpointYaw(checkpoint)));
        if (checkpoint.getType() == PKWCheckPointTypeEnum.main) {
            player.sendMessage(
                    checkpointMessage(
                            player,
                            checkpoint,
                            ParkourWarriorMessages.PARKOUR_WARRIOR_SUB_CHECKPOINT_ENTERED,
                            -1));
            player.getInventory().remove(Material.BARRIER);
            backConfirmUntil.remove(player.getUniqueId());
        } else {
            giveBackToolToPlayer(player);
            CoreMessages.sendActionBar(
                    player,
                    MessageConfig.codeText(
                            "games.ParkourWarrior.branch-hint", checkpoint.getName()));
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
        boolean last = index == checkpoint.getSubCheckpoints().size() - 1;
        if (checkpoint.getType() != PKWCheckPointTypeEnum.fin
                && runner.firstClear(checkpoint, index)) {
            CoreMessages.pushToast(
                    player,
                    "parkour-stage",
                    CoreMessages.pill(
                            "games.ParkourWarrior.stage-cleared",
                            Map.of("stage", checkpoint.getName(), "part", index + 1)));
            // Completing the whole checkpoint has its own sound below.
            if (!last) checkpointSound.play(player, false);
        } else if (!last)
            CoreMessages.sendActionBar(
                    player,
                    checkpointMessage(
                            player,
                            checkpoint,
                            ParkourWarriorMessages.PARKOUR_WARRIOR_SUB_CHECKPOINT_ARRIVED,
                            index));
        if (!last) return;
        if (checkpoint.getType() == PKWCheckPointTypeEnum.fin) {
            finishRun(player, checkpoint);
            return;
        }
        if (checkpoint.getType() == PKWCheckPointTypeEnum.sub) {
            runner.returnToBranch(false);
            player.teleport(spawn(uuid));
        }
        announceCheckpoint(
                player,
                checkpoint,
                ParkourWarriorMessages.PARKOUR_WARRIOR_SUB_CHECKPOINT_COMPLETED);
        checkpointSound.play(player, true);
        player.getInventory().remove(Material.BARRIER);
    }

    private static float checkpointYaw(PKWCheckpoint checkpoint) {
        return checkpoint.getType() == PKWCheckPointTypeEnum.sub ? 90f : 0f;
    }

    private String checkpointMessage(
            Player player, PKWCheckpoint checkpoint, String template, int index) {
        return MessageTemplate.render(
                template,
                Map.of(
                        "%player%",
                                CoreMessages.formatPlayerName(
                                        player.getName(),
                                        plugin.getTeamManager().getTeamByPlayer(player)),
                        "%checkpoint%", checkpoint.getName(),
                        "%sub-checkpoint%", String.valueOf(index + 1)));
    }

    /** Whole checkpoints are worth rereading, for the runner and for spectators alike. */
    private void announceCheckpoint(Player player, PKWCheckpoint checkpoint, String template) {
        String message = checkpointMessage(player, checkpoint, template, -1);
        audience.spectatorMessage(message);
        player.sendMessage(message);
    }

    private void recordDailyProgress(UUID uuid, boolean finished) {
        if (slot.getRunMode() != GameRunMode.DAILY) return;
        long durationMillis =
                finished && progressStartTick >= 0L
                        ? Math.max(0L, (ServerTickClock.currentTick() - progressStartTick) * 50L)
                        : -1L;
        plugin.getDailyManager()
                .statsManager()
                .recordParkourWarriorProgress(
                        slot, uuid, getPlayerProgress(uuid).stars(), finished, durationMillis);
    }

    private void finishRun(Player player, PKWCheckpoint checkpoint) {
        UUID uuid = player.getUniqueId();
        // Mark completion before spectator transitions or messages can cause another callback.
        var runner = runners.get(uuid);
        if (runner == null || !runner.finish(checkpoint)) return;
        recordDailyProgress(uuid, true);
        if (slot.getRunMode() != GameRunMode.DAILY) {
            var team = plugin.getTeamManager().getTeamByPlayer(player);
            if (team != null)
                gamePointsMultiplier.merge(
                        team, checkpoint.getPointMultiplier(config), Double::sum);
        }
        respawns.sideline(player, SidelineReason.FINISHED, spectatorSpawn());
        hideAndShowPlayer(player);
        announceCheckpoint(
                player,
                checkpoint,
                ParkourWarriorMessages.PARKOUR_WARRIOR_END_CHECKPOINT_COMPLETED);
        checkpointSound.play(player, true);
        checkCompletion();
    }

    @Override
    protected void checkCompletion() {
        if (RaceCompletion.ready(slot, this::terminal)) finishBout();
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
        if (!canAdvance(player) || eliminateOnFailure(player)) return;
        UUID uuid = player.getUniqueId();
        var runner = runners.get(uuid);
        if (runner == null || runner.current() == null) return;
        long now = ServerTickClock.currentTick();
        Long deadline = backConfirmUntil.get(uuid);
        if (deadline == null || now > deadline) {
            backConfirmUntil.put(uuid, now + 60L);
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("games.ParkourWarrior.back-confirm"));
            playCue(player, () -> Sound.UI_BUTTON_CLICK, 0.35F, 1.0F);
            return;
        }
        backToMainSpawnPoint(player);
    }

    public synchronized void backToMainSpawnPoint(Player player) {
        if (!canAdvance(player) || eliminateOnFailure(player)) return;
        UUID uuid = player.getUniqueId();
        var runner = runners.get(uuid);
        if (runner == null || runner.current() == null) return;
        backConfirmUntil.remove(uuid);
        runner.returnToBranch(true);
        player.getInventory().remove(Material.BARRIER);
        player.teleport(runner.spawn());
        CoreMessages.sendActionBar(
                player, MessageConfig.codeText("games.ParkourWarrior.back-returned"));
        playCue(player, () -> Sound.BLOCK_NOTE_BLOCK_PLING, 0.35F, 1.15F);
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
                            LegacyText.component(
                                            MessageConfig.codeText(
                                                    "games.ParkourWarrior.back-tool-lore"))
                                    .decoration(TextDecoration.ITALIC, false)));
        }
        barrier.setItemMeta(meta);

        player.getInventory().setItem(8, barrier);
    }

    @Override
    public Optional<Map<UUID, Double>> provisionalScores() {
        return stage() == GameStageEnum.PROGRESS
                ? Optional.of(projectedPoints())
                : Optional.empty();
    }

    public void calculatePoints() {
        projectedPoints().forEach(this::addPlayerPoints);
    }

    private Map<UUID, Double> projectedPoints() {
        Map<UUID, Double> result = new LinkedHashMap<>();
        for (UUID id : participants()) {
            var runner = runners.get(id);
            if (runner == null) continue;
            long points = runner.tally().points(config);
            if (points == 0) continue;
            var team = plugin.getTeamManager().getTeamByPlayer(id);
            if (team == null) continue;
            double multiplier =
                    slot.getRunMode() == GameRunMode.DAILY
                            ? runner.dailyMultiplier(timedOut)
                            : 1 + gamePointsMultiplier.getOrDefault(team, 0d);
            result.put(
                    id,
                    BigDecimal.valueOf(points)
                            .multiply(BigDecimal.valueOf(multiplier))
                            .setScale(2, RoundingMode.HALF_UP)
                            .doubleValue());
        }
        return result;
    }

    private Location spawn(UUID id) {
        var runner = runners.get(id);
        return runner == null ? config.getPlayerSpawnPoint() : runner.spawn();
    }

    @Override
    public void prepareArena() {
        // Players may enter from map editing/creative mode. Changing to ADVENTURE does not
        // clear Bukkit's allowFlight flag, so explicitly revoke flight before the run starts.
        disableFlightForGamePlayers();
    }

    @Override
    public void prepareBout(int index) {
        invalidateRecovery();
        runners.clear();
        for (UUID id : participants())
            runners.put(id, new ParkourRunner(config.getPlayerSpawnPoint()));

        slot.teleportAllPlayers(config.getPlayerSpawnPoint());
        recovery.setMode(GameMode.ADVENTURE);
        disableFlightForGamePlayers();

        recovery.resetParticipants();

        giveBootToAllPlayers();

        visibilityActive = true;
        for (UUID uuid : participants())
            plugin.getVisibilityManager()
                    .seeTeammates(
                            uuid,
                            visibilityOwner,
                            MessageConfig.logText(
                                    "logs.games.ParkourWarrior.visibility.teammates-only"));

        if (collisions != null) collisions.close();
        collisions = new PresentationLease();
        for (var team : teams()) collisions.disableCollision(team.getTeam());

        audience.preparation(ParkourWarriorMessages.PARKOUR_WARRIOR_START_PREPARATION);

        startGameProgress();
    }

    protected void startGameProgress() {
        startFinalCountdown(
                5,
                ParkourWarriorMessages.PARKOUR_WARRIOR_GAME_START_SOON_TITLE,
                ParkourWarriorMessages.PARKOUR_WARRIOR_GAME_START_TITLE,
                ParkourWarriorMessages.PARKOUR_WARRIOR_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        bindings.progress(phaseEvents(GameStageEnum.PROGRESS));

        timedOut = false;
        progressStartTick = ServerTickClock.currentTick();
        roundClock()
                .start(
                        config.getTimer(),
                        seconds -> {
                            int suddenDeathWarning =
                                    seconds
                                            - config.games()
                                                    .parkourWarrior()
                                                    .rules()
                                                    .suddenDeathSeconds();
                            if (suddenDeathWarning >= 1 && suddenDeathWarning <= 10) {
                                audience.actionBar(
                                        ParkourWarriorMessages
                                                .PARKOUR_WARRIOR_SUDDEN_DEATH_START_COUNT_DOWN
                                                .replace(
                                                        "%time%",
                                                        String.valueOf(suddenDeathWarning)));
                            }
                            if (!suddenDeath && suddenDeathWarning <= 0 && seconds > 0) {
                                suddenDeath = true;
                                backConfirmUntil.clear();
                                audience.title(
                                        ParkourWarriorMessages
                                                .PARKOUR_WARRIOR_START_SUDDEN_DEATH_TITLE,
                                        ParkourWarriorMessages
                                                .PARKOUR_WARRIOR_START_SUDDEN_DEATH_SUBTITLE);
                                audience.participantSound(Sound.BLOCK_BELL_USE, .5F, 1.2F);
                            }

                            String timerTemplate =
                                    seconds
                                                    <= config.games()
                                                            .parkourWarrior()
                                                            .rules()
                                                            .suddenDeathSeconds()
                                            ? ParkourWarriorMessages
                                                    .PARKOUR_WARRIOR_SUDDEN_DEATH_COUNT_DOWN
                                            : ParkourWarriorMessages
                                                    .PARKOUR_WARRIOR_ACTION_BAR_COUNT_DOWN;
                            timerBar.show(
                                    timerTemplate.replace(
                                            "%time%", CoreMessages.bossBarTime(seconds)),
                                    seconds,
                                    config.getTimer());
                        },
                        () -> {
                            timedOut = true;
                            finishBout();
                        });
    }

    private void giveBootToAllPlayers() {
        for (UUID uuid : participants()) {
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
                            MessageConfig.logText(
                                    "logs.games.ParkourWarrior.visibility.teammates-only"));
    }

    public void showOnlinePlayers(Player player) {
        if (player != null)
            plugin.getVisibilityManager().release(player.getUniqueId(), visibilityOwner);
    }

    public void hideAndShowPlayer(Player player) {
        UUID uuid = player.getUniqueId();
        boolean activeRunner = visibilityActive && contains(uuid) && !terminal(uuid);
        if (activeRunner) hideOnlinePlayers(player);
        else showOnlinePlayers(player);
        plugin.getVisibilityManager().reconcilePlayer(uuid);
    }

    @Override
    protected void beforeSettlement() {
        roundClock().cancel();

        calculatePoints();

        recovery.clearInventories();

        releaseVisibility();
    }

    @Override
    protected void publishResult() {
        audience.end(
                ParkourWarriorMessages.PARKOUR_WARRIOR_GAME_END_TITLE,
                ParkourWarriorMessages.PARKOUR_WARRIOR_GAME_END_SUBTITLE);
        audience.message(slot.getTeamPointsRank());
    }

    public void teleportPlayerToSpawnPoint(Player player, boolean broadcast) {
        if (terminal(player.getUniqueId()) || eliminateOnFailure(player)) return;
        player.teleport(spawn(player.getUniqueId()));
        if (broadcast) {
            String name = CoreMessages.formatPlayerName(plugin, player);
            player.sendActionBar(
                    LegacyText.component(
                            ParkourWarriorMessages.PARKOUR_WARRIOR_FALL_INTO_VOID.replace(
                                    "%player%", name)));
        }
    }

    private boolean visibilityActive;

    private void releaseVisibility() {
        invalidateRecovery();
        if (collisions != null) {
            collisions.close();
            collisions = null;
        }
        if (!visibilityActive) return;
        plugin.getVisibilityManager().releaseAll(participants(), visibilityOwner);
        visibilityActive = false;
    }

    @Override
    protected void onClose() {
        releaseVisibility();
    }

    @Override
    public void resetArena() {
        releaseVisibility();
        runners.clear();
        checkpoints = List.of();
        gamePointsMultiplier.clear();
        timedOut = false;
        progressStartTick = -1L;
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (slot.notAreaPlayer(player)) return;
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setDroppedExp(0);

        long generation = roundGeneration;
        var phase = stage();
        slot.scheduleParticipantRespawn(
                player,
                () -> {
                    if (generation != roundGeneration
                            || !current()
                            || (phase == GameStageEnum.PROGRESS && phase != stage())) return;
                    if (!terminal(player.getUniqueId()) && eliminateOnFailure(player)) return;
                    handlePlayerJoin(player);
                });
        eliminateOnFailure(player);
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {}

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (slot.notAreaPlayer(player)) return;
        GameStageEnum stage = stage();
        if (shouldRestoreFinishedPlayerAsSpectator(stage, terminal(player.getUniqueId()))) {
            respawns.sideline(
                    player,
                    runners.get(player.getUniqueId()).finished()
                            ? SidelineReason.FINISHED
                            : SidelineReason.ELIMINATED,
                    spectatorSpawn());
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
        recovery.teleportToLobby(player);
        player.setGameMode(GameMode.ADVENTURE);
        player.setFlying(false);
        player.setAllowFlight(false);
    }

    private void disableFlightForGamePlayers() {
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                player.setFlying(false);
                player.setAllowFlight(false);
            }
        }
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        ParkourWarriorSidebar.contribute(this, sidebar);
    }
}
