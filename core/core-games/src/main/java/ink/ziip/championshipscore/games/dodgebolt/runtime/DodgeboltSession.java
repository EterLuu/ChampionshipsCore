package ink.ziip.championshipscore.games.dodgebolt.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.config.message.DodgeboltMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleOutcome;
import ink.ziip.championshipscore.core.finale.FinaleResolution;
import ink.ziip.championshipscore.core.game.flow.MultiBoutMatchFlow;
import ink.ziip.championshipscore.core.game.instance.RoundTasks;
import ink.ziip.championshipscore.core.game.session.PairedMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.games.dodgebolt.model.DodgeboltSide;
import ink.ziip.championshipscore.games.dodgebolt.presentation.DodgeboltSidebar;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import lombok.Getter;

import org.bukkit.*;
import org.bukkit.Sound;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.Map;
import java.util.logging.Level;

/** One complete, non-scoring best-of-five Dodgebolt final. */
public final class DodgeboltSession extends PairedMatchSession<DodgeboltConfig> {
    private final DodgeboltArrows arrows = new DodgeboltArrows(this);

    private int roundRemaining;

    @Override
    public int remainingSeconds() {
        return stage() == GameStageEnum.PROGRESS ? roundRemaining : super.remainingSeconds();
    }

    final NamespacedKey tokenKey;
    final NamespacedKey tokenSideKey;
    final Map<UUID, Flight> flights = new HashMap<>();
    final Map<UUID, DodgeboltSide> droppedTokens = new HashMap<>();
    final Map<UUID, List<ItemStack>> stowedTokens = new HashMap<>();
    DodgeboltRoster seats = DodgeboltRoster.empty();
    private final Map<UUID, Location> pauseLocations = new HashMap<>();

    void monitorArrows(long delay, Runnable task) {
        eachGameTick(delay, task);
    }

    private final DodgeboltPlatform platform = new DodgeboltPlatform(this, this::roundTasks);

    @Getter private int roundNumber;

    @Getter private int rightWins;
    @Getter private int leftWins;
    @Getter private int shotsThisRound;
    @Getter boolean paused;
    @Getter private @Nullable ChampionshipTeam champion;

    private ChampionshipTeam firstRoundArrowTeam;
    private final DodgeboltCelebration celebration = new DodgeboltCelebration();
    private RoundTasks.Handle roundTransitionTask;

    private final String eventId;
    private FinaleResolution resolution = FinaleResolution.PLAYED;

    public DodgeboltSession(SessionContext<DodgeboltConfig> request) {
        super(
                request,
                new MultiBoutMatchFlow(
                        s -> ((DodgeboltSession) s).won(),
                        true,
                        s -> ((DodgeboltSession) s).showWinningScore()));
        tokenKey = new NamespacedKey(plugin, "dodgebolt_arrow_token");
        tokenSideKey = new NamespacedKey(plugin, "dodgebolt_arrow_side");
        seats =
                DodgeboltRoster.select(
                                rightTeam().getMembers(),
                                leftTeam().getMembers(),
                                Set.copyOf(request.participants()))
                        .orElseThrow();
        firstRoundArrowTeam = ((DodgeboltSlot) slot).takeSeed();
        eventId = FinaleOutcome.eventId(plugin, context);
    }

    @Override
    protected void onOpen() {
        var bindings = new DodgeboltEvents(this);
        events.listen(bindings);
        events.onMove(org.bukkit.event.EventPriority.HIGH, bindings::handleRoutedPlayerMoveHigh);
    }

    @Override
    public void prepareArena() {
        platform.prepare(rightTeam(), leftTeam());
    }

    @Override
    public void prepareBout(int index) {
        roundNumber = index + 1;
        if (index > 0) {
            slot.publishTestState();
            prepareRound(Math.max(1, config.getRoundRestartDelay()) + 5);
            return;
        }
        champion = null;
        paused = false;
        restoreParticipantCollisions();
        audience.preparation(DodgeboltMessages.DODGEBOLT_START_PREPARATION);
        prepareRound();
    }

    private void prepareRound() {
        prepareRound(5);
    }

    /**
     * @param countdownSeconds seconds the final countdown runs before the round goes live.
     */
    private void prepareRound(int countdownSeconds) {
        if (slot.isDisposed() || stage() == GameStageEnum.WAITING || stage() == GameStageEnum.END)
            return;
        cleanupRoundEntities();
        roundPoint = null;
        arrows.beginRound();
        platform.startRound();
        shotsThisRound = 0;
        seats.startRound();
        recovery.resetParticipants();
        if (!teleportTeamsToRoundSpawns()) {
            abortAndReset();
            return;
        }
        startFinalCountdown(
                countdownSeconds,
                DodgeboltMessages.DODGEBOLT_GAME_START_SOON_TITLE,
                DodgeboltMessages.DODGEBOLT_GAME_START_TITLE,
                DodgeboltMessages.DODGEBOLT_GAME_START_SUBTITLE,
                this::beginRound);
    }

    private void beginRound() {
        UUID disconnected = firstOfflineAlivePlayer();
        if (disconnected != null) {
            // The shared countdown changes the stage to PROGRESS immediately before this callback.
            // Re-check connectivity in that same tick so a quit during COUNTDOWN/intermission can
            // never
            // expose even one live tick in which the remaining players are allowed to shoot.
            pauseMatch(disconnected, null);
        }
        if (roundNumber == 1) {
            DodgeboltSide side = sideOf(firstRoundArrowTeam);
            if (side == null) side = DodgeboltSide.RIGHT;
            arrows.spawnArrowToken(side);
            arrows.spawnArrowToken(side);
        } else {
            arrows.spawnArrowToken(DodgeboltSide.RIGHT);
            arrows.spawnArrowToken(DodgeboltSide.LEFT);
        }
        roundRemaining = config.getTimer();
        roundTasks()
                .repeat(
                        GameStageEnum.PROGRESS,
                        20L,
                        20L,
                        () -> {
                            if (paused || roundRemaining <= 0) return;
                            roundRemaining--;
                            updateScoreBar();
                            if (roundRemaining == 0) {
                                int right = getAliveCount(DodgeboltSide.RIGHT),
                                        left = getAliveCount(DodgeboltSide.LEFT);
                                // A tie stays live until the normal elimination condition settles
                                // it.
                                if (right != left)
                                    finishRound(
                                            right > left
                                                    ? DodgeboltSide.RIGHT
                                                    : DodgeboltSide.LEFT);
                            }
                        });
        arrows.startFlightMonitor();
        updateScoreBar();
    }

    public boolean isAlive(@NotNull Player player) {
        return seats.alive(player.getUniqueId());
    }

    public boolean isTokenArrow(@Nullable ItemStack stack) {
        return arrows.isTokenArrow(stack);
    }

    public @Nullable DodgeboltSide tokenSide(@Nullable ItemStack stack) {
        return arrows.tokenSide(stack);
    }

    /** Ground ownership belongs to this round. The shared item tags only describe held arrows. */
    @Nullable
    DodgeboltSide droppedTokenSide(Item item) {
        return droppedTokens.get(item.getUniqueId());
    }

    boolean canPickUpToken(Player player, DodgeboltSide side) {
        return stage() == GameStageEnum.PROGRESS
                && !paused
                && isGameplayParticipant(player)
                && isAlive(player)
                && side == sideOf(player)
                && contains(sideArea(side), player.getLocation());
    }

    void tokenPickedUp(Player player, Item item) {
        var side = droppedTokens.remove(item.getUniqueId());
        if (side == null || !canPickUpToken(player, side)) return;
        var pill =
                CoreMessages.pill(
                        "games.Dodgebolt.arrow-taken", Map.of("player", player.getName()));
        for (var member :
                (side == DodgeboltSide.RIGHT ? rightTeam() : leftTeam()).getOnlinePlayers())
            if (contains(member.getUniqueId())) CoreMessages.pushToast(member, "arrow", pill);
        player.playSound(player.getLocation(), "minecraft:entity.item.pickup", .20f, 1.25f);
    }

    void clearDroppedTokens() {
        for (UUID id : Set.copyOf(droppedTokens.keySet())) {
            droppedTokens.remove(id);
            if (Bukkit.getEntity(id) instanceof Item item) item.remove();
        }
    }

    public boolean canShoot(@NotNull Player player) {
        return arrows.canShoot(player);
    }

    boolean canShootFromArea(@NotNull Player player, @Nullable DodgeboltSide side) {
        return side != null
                && stage() == GameStageEnum.PROGRESS
                && !paused
                && isGameplayParticipant(player)
                && isAlive(player)
                && contains(shootArea(side), player.getLocation());
    }

    public boolean canShoot(@NotNull Player player, @Nullable ItemStack consumedArrow) {
        return arrows.canShoot(player, consumedArrow);
    }

    public void registerShot(@NotNull Player shooter, @NotNull Entity projectile) {
        if (!(projectile instanceof Arrow arrow)) return;
        DodgeboltSide shooterSide = sideOf(shooter);
        if (!canShootFromArea(shooter, shooterSide)) return;
        flights.put(arrow.getUniqueId(), new Flight(arrow, shooterSide.opposite()));
        shotsThisRound++;
        platform.shot();
        updateScoreBar();
    }

    public boolean isTrackedProjectile(@NotNull Entity projectile) {
        return flights.containsKey(projectile.getUniqueId());
    }

    public void resolveProjectile(@NotNull Arrow arrow, @Nullable Player hitPlayer) {
        Flight flight = flights.remove(arrow.getUniqueId());
        if (flight == null) return;
        arrow.remove();
        if (hitPlayer != null && isAlive(hitPlayer) && sideOf(hitPlayer) == flight.destination) {
            eliminate(hitPlayer, true);
        }
        if (stage() == GameStageEnum.PROGRESS && !roundWon()) {
            laterInGame(
                    1L,
                    () -> {
                        if (!roundWon()) arrows.spawnArrowToken(flight.destination);
                    });
        }
    }

    public boolean eliminate(@NotNull Player player, boolean arrowHit) {
        if (stage() != GameStageEnum.PROGRESS
                || paused
                || !isGameplayParticipant(player)
                || !seats.eliminate(player.getUniqueId())) return false;
        DodgeboltSide side = sideOf(player);
        arrows.preserveHeldTokens(player, side);
        player.playHurtAnimation(0F);
        Location deathLoc = player.getLocation();
        if (deathLoc != null && deathLoc.getWorld() != null) {
            deathLoc.getWorld()
                    .spawnParticle(
                            Particle.FIREWORK,
                            deathLoc.clone().add(0, 1, 0),
                            30,
                            0.4,
                            0.6,
                            0.4,
                            0.12);
            deathLoc.getWorld()
                    .spawnParticle(
                            Particle.SMOKE,
                            deathLoc.clone().add(0, 1, 0),
                            16,
                            0.35,
                            0.5,
                            0.35,
                            0.04);
            deathLoc.getWorld().playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.9F, 1.0F);
        }
        player.sendTitle(
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("games.common.elimination.hit-title")),
                LegacyText.translateColorCodes(
                        MessageConfig.codeText(
                                arrowHit
                                        ? "games.common.elimination.hit-arrow-sub"
                                        : "games.common.elimination.hit-hazard-sub")),
                0,
                35,
                10);
        kits.clear(player);
        teleportToSpectatorArea(player);
        audience.message(
                (arrowHit
                                ? DodgeboltMessages.DODGEBOLT_HIT
                                : DodgeboltMessages.DODGEBOLT_ELIMINATED)
                        .replace("%player%", CoreMessages.formatPlayerName(plugin, player)));
        audience.participantSound(Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.9F, 1.2F);

        if (roundWon()) {
            finishRound(
                    getAliveCount(DodgeboltSide.RIGHT) > 0
                            ? DodgeboltSide.RIGHT
                            : DodgeboltSide.LEFT);
        } else {
            platform.elimination(seats.eliminations());
            updateScoreBar();
        }
        return true;
    }

    public boolean pauseMatch(@Nullable Player disconnected) {
        return pauseMatch(
                disconnected == null ? null : disconnected.getUniqueId(),
                disconnected == null ? null : disconnected.getLocation());
    }

    private boolean pauseMatch(
            @Nullable UUID disconnected, @Nullable Location disconnectedLocation) {
        if (stage() != GameStageEnum.PROGRESS || paused) return false;
        paused = true;
        pauseLocations.clear();
        for (UUID uuid : seats.alive()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline())
                pauseLocations.put(uuid, player.getLocation().clone());
        }
        if (disconnected != null && disconnectedLocation != null)
            pauseLocations.put(disconnected, disconnectedLocation.clone());
        for (Flight flight : flights.values()) {
            flight.savedVelocity = flight.arrow.getVelocity().clone();
            flight.arrow.setVelocity(new Vector());
            flight.arrow.setGravity(false);
        }
        String playerName =
                disconnected == null
                        ? MessageConfig.codeText("games.Dodgebolt.pause-admin")
                        : CoreMessages.formatPlayerName(plugin, disconnected);
        audience.message(DodgeboltMessages.DODGEBOLT_PAUSED.replace("%player%", playerName));
        sendPauseTitle(disconnected);
        updateScoreBar();
        return true;
    }

    private void sendPauseTitle(@Nullable UUID disconnected) {
        String playerName =
                disconnected == null
                        ? MessageConfig.codeText("games.Dodgebolt.pause-admin")
                        : CoreMessages.formatPlayerName(plugin, disconnected);
        audience.title(
                DodgeboltMessages.DODGEBOLT_PAUSED_TITLE,
                DodgeboltMessages.DODGEBOLT_PAUSED_SUBTITLE.replace("%player%", playerName));
    }

    public boolean resumeMatch() {
        if (!paused || stage() != GameStageEnum.PROGRESS) return false;
        for (UUID uuid : seats.alive()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) return false;
        }
        for (UUID uuid : seats.alive()) {
            Player player = Bukkit.getPlayer(uuid);
            Location location = pauseLocations.get(uuid);
            if (player == null || !place(player, location)) return false;
        }
        for (UUID id : seats.alive()) {
            var player = Bukkit.getPlayer(id);
            if (player == null
                    || !player.isOnline()
                    || player.isDead()
                    || !isGameplayParticipant(player)
                    || !inside(player.getLocation())
                    || !inOwnArea(player, player.getLocation())) return false;
            player.setGameMode(GameMode.SURVIVAL);
            player.setCollidable(true);
            if (!player.getInventory().contains(Material.BOW)) arrows.giveBow(player);
        }
        for (Flight flight : flights.values()) {
            flight.arrow.setGravity(true);
            if (flight.savedVelocity != null) flight.arrow.setVelocity(flight.savedVelocity);
            flight.savedVelocity = null;
        }
        paused = false;
        pauseLocations.clear();
        audience.message(DodgeboltMessages.DODGEBOLT_RESUMED);
        audience.title(
                DodgeboltMessages.DODGEBOLT_RESUMED_TITLE,
                DodgeboltMessages.DODGEBOLT_RESUMED_SUBTITLE);
        updateScoreBar();
        return true;
    }

    public boolean restartCurrentRound() {
        if (stage() != GameStageEnum.PROGRESS
                && stage() != GameStageEnum.COUNTDOWN
                && stage() != GameStageEnum.STOPPING) return false;
        cancelRoundTasks();
        rollbackRound();
        paused = false;
        intermission();
        audience.message(DodgeboltMessages.DODGEBOLT_ROUND_RESTARTED);
        scheduleRoundTransition(() -> prepareRound(5), 20L);
        return true;
    }

    public boolean forceChampion(@NotNull ChampionshipTeam team) {
        DodgeboltSide side = sideOf(team);
        if (!current()
                || side == null
                || stage() == GameStageEnum.WAITING
                || stage() == GameStageEnum.END) return false;
        if (side == DodgeboltSide.RIGHT)
            rightWins = config.games().dodgebolt().rules().winsToChampion();
        else leftWins = config.games().dodgebolt().rules().winsToChampion();
        resolution = FinaleResolution.FORCE_WIN;
        champion = team;
        settle();
        return true;
    }

    public boolean stopMatch() {
        if (!current() || stage() == GameStageEnum.WAITING || stage() == GameStageEnum.END)
            return false;
        champion = null;
        settle();
        return true;
    }

    private void finishRound(DodgeboltSide winner) {
        if (stage() != GameStageEnum.PROGRESS) return;
        cleanupRoundEntities();
        roundPoint = winner;
        if (winner == DodgeboltSide.RIGHT) rightWins++;
        else leftWins++;
        ChampionshipTeam winningTeam = teamOf(winner);
        audience.message(
                DodgeboltMessages.DODGEBOLT_ROUND_WIN
                        .replace("%round%", String.valueOf(roundNumber))
                        .replace("%team%", winningTeam == null ? "-" : winningTeam.getColoredName())
                        .replace("%right_wins%", String.valueOf(rightWins))
                        .replace("%left_wins%", String.valueOf(leftWins)));
        audience.title(
                DodgeboltMessages.DODGEBOLT_ROUND_WIN_TITLE,
                DodgeboltMessages.DODGEBOLT_ROUND_WIN_SUBTITLE
                        .replace("%team%", winningTeam == null ? "-" : winningTeam.getColoredName())
                        .replace("%right_wins%", String.valueOf(rightWins))
                        .replace("%left_wins%", String.valueOf(leftWins)));

        finishBout();
    }

    private void showWinningScore() {
        champion =
                rightWins >= config.games().dodgebolt().rules().winsToChampion()
                        ? rightTeam()
                        : leftTeam();
        intermission();
        scheduleRoundTransition(this::settle, 60L);
    }

    private boolean won() {
        return rightWins >= config.games().dodgebolt().rules().winsToChampion()
                || leftWins >= config.games().dodgebolt().rules().winsToChampion();
    }

    @Override
    protected void beforeSettlement() {
        if (stage() == GameStageEnum.WAITING || stage() == GameStageEnum.END) return;
        FinaleOutcome.record(plugin, eventId, slot.getGameTypeEnum(), champion, resolution);
        if (champion != null) {
            int points = config.games().dodgebolt().scoring().championTeamPoints();
            if (points > 0) slot.addPlayerPointsToAllTeamMembers(champion, points);
        }
        cancelRoundTasks();
    }

    @Override
    public void onSettlementStarted() {

        restoreParticipantCollisions();
        super.onSettlementStarted();
    }

    @Override
    protected void publishResult() {
        if (champion != null) {
            timerBar.clear();
            audience.actionBar(
                    ink.ziip.championshipscore.core.config.message.GameMessages.GAME_END_ACTION_BAR
                            .replace("%game%", slot.getGameTypeEnum().toString()));
            celebration.show(this, roundTasks(), champion, rightWins, leftWins);
        } else {
            CoreMessages.sendMessageToAllPlayers(DodgeboltMessages.DODGEBOLT_STOPPED);
            audience.end(
                    DodgeboltMessages.DODGEBOLT_GAME_END_TITLE,
                    DodgeboltMessages.DODGEBOLT_GAME_END_SUBTITLE);
        }
    }

    void logPlatform(Level level, String event, String details) {
        slot.log(level, event, details);
    }

    /** Keeps a live arrow unavailable outside the permitted shooting strip without deleting it. */
    public void updateArrowAccess(@NotNull Player player, @NotNull Location location) {
        arrows.updateArrowAccess(player, location);
    }

    public String cantShootReason(@NotNull Player player) {
        return arrows.cantShootReason(player);
    }

    private void cleanupRoundEntities() {
        platform.cancelShrinkWarning();
        for (Flight flight : flights.values()) flight.arrow.remove();
        flights.clear();
        clearDroppedTokens();
        stowedTokens.clear();
        for (Player player : onlineParticipants()) {
            player.getInventory().remove(Material.ARROW);
        }
    }

    private void scheduleRoundTransition(Runnable action, long delay) {
        cancelTask(roundTransitionTask);
        roundTransitionTask =
                roundTasks()
                        .later(
                                GameStageEnum.STOPPING,
                                delay,
                                () -> {
                                    roundTransitionTask = null;
                                    action.run();
                                });
    }

    private void cancelRoundTasks() {
        cancelTask(roundTransitionTask);
        roundTransitionTask = null;
        slot.cancelIntroduction();
        slot.cancelFinalCountdown();
        celebration.close();
        cleanupRoundEntities();
    }

    void updateScoreBar() {
        String state =
                paused
                        ? DodgeboltMessages.DODGEBOLT_STATE_PAUSED
                        : DodgeboltMessages.DODGEBOLT_STATE_LIVE;
        timerBar.show(
                DodgeboltMessages.DODGEBOLT_SCORE_BAR
                        .replace("%round%", String.valueOf(roundNumber))
                        .replace(
                                "%right%", rightTeam() == null ? "-" : rightTeam().getColoredName())
                        .replace("%left%", leftTeam() == null ? "-" : leftTeam().getColoredName())
                        .replace("%right_wins%", String.valueOf(rightWins))
                        .replace("%left_wins%", String.valueOf(leftWins))
                        .replace(
                                "%right_alive%", String.valueOf(getAliveCount(DodgeboltSide.RIGHT)))
                        .replace("%left_alive%", String.valueOf(getAliveCount(DodgeboltSide.LEFT)))
                        .replace("%state%", state),
                roundRemaining,
                config.getTimer());
    }

    public @Nullable DodgeboltSide sideOf(@Nullable Player player) {
        return player == null ? null : seats.sideOf(player.getUniqueId());
    }

    public @Nullable DodgeboltSide sideOf(@Nullable ChampionshipTeam team) {
        if (team == null) return null;
        if (team.equals(rightTeam())) return DodgeboltSide.RIGHT;
        if (team.equals(leftTeam())) return DodgeboltSide.LEFT;
        return null;
    }

    public boolean inOwnArea(@NotNull Player player, @NotNull Location location) {
        DodgeboltSide side = sideOf(player);
        return side != null && contains(sideArea(side), location);
    }

    private boolean outside(@NotNull Location location) {
        Vector areaPos1 = config.getAreaPos1();
        Vector areaPos2 = config.getAreaPos2();
        Location spectatorSpawn = config.getSpectatorSpawnPoint();
        return areaPos1 == null
                || areaPos2 == null
                || location.getWorld() == null
                || spectatorSpawn == null
                || spectatorSpawn.getWorld() == null
                || !location.getWorld().getName().equals(spectatorSpawn.getWorld().getName())
                || !contains(box(areaPos1, areaPos2), location);
    }

    /** A knocked-out finalist uses the common spectator identity and protection. */
    public boolean isEliminatedPlayer(@NotNull Player player) {
        return seats.eliminated(player.getUniqueId());
    }

    public void teleportToSpectatorArea(@NotNull Player player) {
        slot.recoveryMechanic().eliminate(player, spectatorSpawn());
    }

    @Override
    public boolean allowsSpectator(@NotNull Location location) {
        Vector pos1 = config.getSpectatorAreaPos1();
        Vector pos2 = config.getSpectatorAreaPos2();
        Location spectatorSpawn = config.getSpectatorSpawnPoint();
        return pos1 != null
                && pos2 != null
                && spectatorSpawn != null
                && location.getWorld() != null
                && spectatorSpawn.getWorld() != null
                && location.getWorld().getName().equals(spectatorSpawn.getWorld().getName())
                && contains(box(pos1, pos2), location)
                && slot.notInArea(location);
    }

    private BoundingBox sideArea(DodgeboltSide side) {
        return side == DodgeboltSide.RIGHT
                ? box(config.getRightAreaPos1(), config.getRightAreaPos2())
                : box(config.getLeftAreaPos1(), config.getLeftAreaPos2());
    }

    BoundingBox shootArea(DodgeboltSide side) {
        return side == DodgeboltSide.RIGHT
                ? box(config.getRightShootPos1(), config.getRightShootPos2())
                : box(config.getLeftShootPos1(), config.getLeftShootPos2());
    }

    private static BoundingBox box(Vector a, Vector b) {
        return BoundingBox.of(
                Vector.getMinimum(a, b), Vector.getMaximum(a, b).add(new Vector(1, 1, 1)));
    }

    static boolean contains(BoundingBox box, Location location) {
        return location.getWorld() != null && box.contains(location.toVector());
    }

    private void restoreParticipantCollisions() {
        for (Player player : onlineParticipants()) player.setCollidable(true);
    }

    public int getAliveCount(@NotNull DodgeboltSide side) {
        return seats.aliveCount(side);
    }

    private @Nullable UUID firstOfflineAlivePlayer() {
        for (UUID uuid : seats.alive()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) return uuid;
        }
        return null;
    }

    private boolean roundWon() {
        return getAliveCount(DodgeboltSide.RIGHT) == 0 || getAliveCount(DodgeboltSide.LEFT) == 0;
    }

    private ChampionshipTeam teamOf(DodgeboltSide side) {
        return side == DodgeboltSide.RIGHT ? rightTeam() : leftTeam();
    }

    private List<Player> onlineParticipants() {
        return seats.ids().stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList();
    }

    private boolean teleportTeamsToRoundSpawns() {
        return teleportTeam(DodgeboltSide.RIGHT, config.uniqueSpawns(true))
                && teleportTeam(DodgeboltSide.LEFT, config.uniqueSpawns(false));
    }

    private boolean teleportTeam(DodgeboltSide side, List<ConfiguredLocation> spawns) {
        if (spawns.isEmpty()) return false;
        int index = 0;
        for (Player player : onlineParticipants()) {
            if (sideOf(player) != side) continue;
            int spawnIndex = index++;
            Location spawn = config.runtimePoint(spawns.get(spawnIndex % spawns.size()));
            Location destination =
                    TeleportPositions.getCollisionSafeTeleportLocation(
                            spawn, spawnIndex / spawns.size());
            var ready = new java.util.concurrent.atomic.AtomicBoolean();
            respawns.restore(
                    player,
                    () -> place(player, destination),
                    GameMode.SURVIVAL,
                    () -> {
                        player.setCollidable(true);
                        if (isAlive(player)) arrows.giveBow(player);
                        ready.set(true);
                    });
            if (!ready.get()) return false;
        }
        return true;
    }

    public boolean teleportParticipant(Player player) {
        if (slot.isIntroductionPhase() && config.getIntroductionSpawnPoint() != null) {
            return player.teleport(config.getIntroductionSpawnPoint());
        }
        DodgeboltSide side = sideOf(player);
        if (side == null) {
            return player.teleport(spectatorSpawn());
        }
        List<ConfiguredLocation> spawns =
                side == DodgeboltSide.RIGHT
                        ? config.uniqueSpawns(true)
                        : config.uniqueSpawns(false);
        return spawns != null
                && !spawns.isEmpty()
                && player.teleport(config.runtimePoint(spawns.getFirst()));
    }

    private static void cancelTask(@Nullable RoundTasks.Handle task) {
        if (task != null) task.cancel();
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        if (isAlive(event.getPlayer()) && stage() == GameStageEnum.PROGRESS)
            pauseMatch(event.getPlayer());
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (slot.notAreaPlayer(player)) return;
        arrows.purge(player);
        if (stage() == GameStageEnum.PROGRESS) {
            if (isAlive(player)) {
                Location saved = pauseLocations.get(player.getUniqueId());
                if (!place(player, saved)) return;
                player.setGameMode(GameMode.SURVIVAL);
                player.setCollidable(true);
                arrows.giveBow(player);
            } else {
                teleportToSpectatorArea(player);
            }
            return;
        }
        if (stage() == GameStageEnum.PREPARATION || stage() == GameStageEnum.COUNTDOWN) {
            if (!place(player, null)) return;
            if (stage() == GameStageEnum.COUNTDOWN && isAlive(player)) arrows.giveBow(player);
            player.setGameMode(
                    stage() == GameStageEnum.COUNTDOWN ? GameMode.SURVIVAL : GameMode.ADVENTURE);
            return;
        }
        kits.clear(player);
        recovery.teleportToLobby(player);
        player.setGameMode(GameMode.ADVENTURE);
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setDroppedExp(0);
        Player player = event.getEntity();
        if (stage() == GameStageEnum.PROGRESS && isAlive(player) && !paused)
            eliminate(player, false);
        slot.scheduleParticipantRespawn(player, () -> handlePlayerJoin(player));
    }

    @Override
    public Location spectatorSpawn() {
        var configured = config.getSpectatorSpawnPoint();
        var low = config.getSpectatorAreaPos1();
        var high = config.getSpectatorAreaPos2();
        if (configured == null || low == null || high == null) return configured;
        var stands = box(low, high);
        if (contains(stands, configured) && slot.notInArea(configured)) return configured;
        var center =
                stands.getCenter()
                        .toLocation(
                                configured.getWorld(), configured.getYaw(), configured.getPitch());
        return slot.notInArea(center) ? center : configured;
    }

    @Override
    protected void onClose() {
        clearDroppedTokens();
    }

    @Override
    public void resetArena() {
        cancelRoundTasks();
        roundNumber = 0;
        rightWins = 0;
        leftWins = 0;
        shotsThisRound = 0;
        paused = false;
        champion = null;
        firstRoundArrowTeam = null;
        seats = DodgeboltRoster.empty();
        pauseLocations.clear();
        stowedTokens.clear();
        platform.close();
        slot.loadPublishedMapOrDraft(World.Environment.NORMAL);
    }

    static final class Flight {
        final Arrow arrow;
        private final DodgeboltSide destination;
        int ticks;
        private Vector savedVelocity;

        private Flight(Arrow arrow, DodgeboltSide destination) {
            this.arrow = arrow;
            this.destination = destination;
        }
    }

    @Override
    public ChampionshipTeam getMatchWinner() {
        return champion;
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        DodgeboltSidebar.contribute(this, sidebar);
    }

    @Override
    public boolean inside(Location location) {
        return location != null && !outside(location);
    }

    private DodgeboltSide roundPoint;

    void rollbackRound() {
        if (roundPoint == DodgeboltSide.RIGHT) rightWins--;
        if (roundPoint == DodgeboltSide.LEFT) leftWins--;
        roundPoint = null;
        champion = null;
    }

    private boolean place(Player player, Location saved) {
        return (saved == null ? teleportParticipant(player) : player.teleport(saved))
                && inside(player.getLocation())
                && inOwnArea(player, player.getLocation());
    }
}
