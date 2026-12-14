package ink.ziip.championshipscore.api.game.dodgebolt.runtime;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.api.game.dodgebolt.model.DodgeboltSide;
import ink.ziip.championshipscore.api.game.instance.RoundTasks;
import ink.ziip.championshipscore.api.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.api.game.spi.FinaleGameAdapter;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.DodgeboltMessages;
import ink.ziip.championshipscore.configuration.config.message.EventMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.ScheduleMessageConfig;
import ink.ziip.championshipscore.configuration.location.LocationConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import lombok.Getter;

import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.logging.Level;

/** One complete, non-scoring best-of-five Dodgebolt final. */
public final class DodgeboltArea extends BasePairedGameInstance implements FinaleGameAdapter {
    private static final int WINS_TO_CHAMPION = 3;
    private static final int PROJECTILE_MAX_TICKS = 240;

    private final NamespacedKey tokenKey;
    private final NamespacedKey tokenSideKey;
    private final Map<UUID, Flight> flights = new HashMap<>();
    private final Map<UUID, DodgeboltSide> droppedTokens = new HashMap<>();
    private final Map<UUID, List<ItemStack>> stowedTokens = new HashMap<>();
    private DodgeboltRoster roster = DodgeboltRoster.empty();
    private final Map<UUID, Location> pauseLocations = new HashMap<>();
    private final DodgeboltPlatform platform = new DodgeboltPlatform(this, this::roundTasks);

    @Getter private int roundNumber;
    @Getter private int rightWins;
    @Getter private int leftWins;
    @Getter private int shotsThisRound;
    @Getter private boolean paused;
    @Getter private @Nullable ChampionshipTeam champion;

    private ChampionshipTeam firstRoundArrowTeam;
    private final DodgeboltCelebration celebration = new DodgeboltCelebration();
    private RoundTasks.Handle roundTransitionTask;

    public DodgeboltArea(
            CorePlugin plugin, DodgeboltConfig config, boolean firstTime, String areaName) {
        super(plugin, GameTypeEnum.Dodgebolt, new DodgeboltHandler(plugin), config);
        tokenKey = new NamespacedKey(plugin, "dodgebolt_arrow_token");
        tokenSideKey = new NamespacedKey(plugin, "dodgebolt_arrow_side");
        getGameHandler().setArea(this);
        config.setAreaName(areaName);
        if (firstTime) {
            transitionTo(GameStageEnum.WAITING);
        }
    }

    public void preloadMap() {
        loadPublishedMapOrDraft(World.Environment.NORMAL);
    }

    public void setFirstRoundArrowTeam(@Nullable ChampionshipTeam team) {
        firstRoundArrowTeam = team;
    }

    @Override
    public boolean tryStartGame(ChampionshipTeam rightTeam, ChampionshipTeam leftTeam) {
        return tryStartGame(rightTeam, leftTeam, Set.of());
    }

    public boolean tryStartGame(
            ChampionshipTeam rightTeam, ChampionshipTeam leftTeam, Set<UUID> onlineSubset) {
        if (getGameStageEnum() != GameStageEnum.WAITING
                || rightTeam == null
                || leftTeam == null
                || rightTeam.equals(leftTeam)) return false;
        var admitted =
                DodgeboltRoster.select(rightTeam.getMembers(), leftTeam.getMembers(), onlineSubset);
        if (admitted.isEmpty()) return false;
        roster = admitted.get();
        boolean started = super.tryStartGame(rightTeam, leftTeam);
        if (!started) roster = DodgeboltRoster.empty();
        return started;
    }

    @Override
    protected void prepareArena() {
        platform.prepare(rightChampionshipTeam, leftChampionshipTeam);
    }

    @Override
    protected void startFormalPreparation() {
        roundNumber = 1;
        champion = null;
        paused = false;
        restoreParticipantCollisions();
        announceGamePreparation(DodgeboltMessages.DODGEBOLT_START_PREPARATION);
        prepareRound();
    }

    private void prepareRound() {
        prepareRound(5);
    }

    /**
     * @param countdownSeconds seconds the final countdown runs before the round goes live.
     */
    private void prepareRound(int countdownSeconds) {
        if (isDisposed()
                || getGameStageEnum() == GameStageEnum.WAITING
                || getGameStageEnum() == GameStageEnum.END) return;
        cleanupRoundEntities();
        platform.startRound();
        shotsThisRound = 0;
        roster.startRound();

        restoreParticipantCollisions();
        resetParticipants();
        setParticipantMode(GameMode.SURVIVAL);
        teleportTeamsToRoundSpawns();
        giveBowsToAlivePlayers();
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
            spawnArrowToken(side);
            spawnArrowToken(side);
        } else {
            spawnArrowToken(DodgeboltSide.RIGHT);
            spawnArrowToken(DodgeboltSide.LEFT);
        }
        startFlightMonitor();
        updateScoreBar();
    }

    public boolean isAlive(@NotNull Player player) {
        return roster.alive(player.getUniqueId());
    }

    public boolean isTokenArrow(@Nullable ItemStack stack) {
        if (stack == null || stack.getType() != Material.ARROW || !stack.hasItemMeta())
            return false;
        return stack.getItemMeta()
                .getPersistentDataContainer()
                .has(tokenKey, PersistentDataType.STRING);
    }

    public @Nullable DodgeboltSide tokenSide(@Nullable ItemStack stack) {
        if (!isTokenArrow(stack)) return null;
        String value =
                stack.getItemMeta()
                        .getPersistentDataContainer()
                        .get(tokenSideKey, PersistentDataType.STRING);
        if (value == null) return null;
        try {
            return DodgeboltSide.valueOf(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** Ground ownership belongs to this round. The shared item tags only describe held arrows. */
    @Nullable
    DodgeboltSide droppedTokenSide(Item item) {
        return droppedTokens.get(item.getUniqueId());
    }

    boolean canPickUpToken(Player player, DodgeboltSide side) {
        return getGameStageEnum() == GameStageEnum.PROGRESS
                && !paused
                && isGameplayParticipant(player)
                && isAlive(player)
                && side == sideOf(player)
                && contains(sideArea(side), player.getLocation());
    }

    void tokenPickedUp(Item item) {
        droppedTokens.remove(item.getUniqueId());
    }

    void clearDroppedTokens() {
        for (UUID id : Set.copyOf(droppedTokens.keySet())) {
            droppedTokens.remove(id);
            if (Bukkit.getEntity(id) instanceof Item item) item.remove();
        }
    }

    public boolean canShoot(@NotNull Player player) {
        DodgeboltSide side = sideOf(player);
        return canShootFromArea(player, side) && hasTokenArrow(player, side);
    }

    private boolean canShootFromArea(@NotNull Player player, @Nullable DodgeboltSide side) {
        return side != null
                && getGameStageEnum() == GameStageEnum.PROGRESS
                && !paused
                && isGameplayParticipant(player)
                && isAlive(player)
                && contains(shootArea(side), player.getLocation());
    }

    public boolean canShoot(@NotNull Player player, @Nullable ItemStack consumedArrow) {
        DodgeboltSide side = sideOf(player);
        return canShootFromArea(player, side) && tokenSide(consumedArrow) == side;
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
        if (getGameStageEnum() == GameStageEnum.PROGRESS && !roundWon()) {
            laterInGame(
                    1L,
                    () -> {
                        if (!roundWon()) spawnArrowToken(flight.destination);
                    });
        }
    }

    public boolean eliminate(@NotNull Player player, boolean arrowHit) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || paused
                || !isGameplayParticipant(player)
                || !roster.eliminate(player.getUniqueId())) return false;
        DodgeboltSide side = sideOf(player);
        preserveHeldTokens(player, side);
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
                LegacyText.translateColorCodes(MessageConfig.codeText("elimination.hit-title")),
                LegacyText.translateColorCodes(
                        MessageConfig.codeText(
                                arrowHit
                                        ? "elimination.hit-arrow-sub"
                                        : "elimination.hit-hazard-sub")),
                0,
                35,
                10);
        player.getInventory().clear();
        teleportToSpectatorArea(player);
        audience()
                .message(
                        (arrowHit
                                        ? DodgeboltMessages.DODGEBOLT_HIT
                                        : DodgeboltMessages.DODGEBOLT_ELIMINATED)
                                .replace(
                                        "%player%", CoreMessages.formatPlayerName(plugin, player)));
        audience().participantSound(Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.9F, 1.2F);

        if (roundWon()) {
            finishRound(
                    getAliveCount(DodgeboltSide.RIGHT) > 0
                            ? DodgeboltSide.RIGHT
                            : DodgeboltSide.LEFT);
        } else {
            platform.elimination(roster.eliminations());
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
        if (getGameStageEnum() != GameStageEnum.PROGRESS || paused) return false;
        paused = true;
        pauseLocations.clear();
        for (UUID uuid : roster.alive()) {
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
                        ? MessageConfig.codeText("dodgebolt-area.pause-match-1")
                        : CoreMessages.formatPlayerName(plugin, disconnected);
        audience().message(DodgeboltMessages.DODGEBOLT_PAUSED.replace("%player%", playerName));
        sendPauseTitle(disconnected);
        updateScoreBar();
        return true;
    }

    private void sendPauseTitle(@Nullable UUID disconnected) {
        String playerName =
                disconnected == null
                        ? MessageConfig.codeText("dodgebolt-area.pause-match-1")
                        : CoreMessages.formatPlayerName(plugin, disconnected);
        audience()
                .title(
                        DodgeboltMessages.DODGEBOLT_PAUSED_TITLE,
                        DodgeboltMessages.DODGEBOLT_PAUSED_SUBTITLE.replace(
                                "%player%", playerName));
    }

    public boolean resumeMatch() {
        if (!paused || getGameStageEnum() != GameStageEnum.PROGRESS) return false;
        for (UUID uuid : roster.alive()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) return false;
        }
        for (UUID uuid : roster.alive()) {
            Player player = Bukkit.getPlayer(uuid);
            Location location = pauseLocations.get(uuid);
            if (player != null && location != null) player.teleport(location);
        }
        for (Flight flight : flights.values()) {
            flight.arrow.setGravity(true);
            if (flight.savedVelocity != null) flight.arrow.setVelocity(flight.savedVelocity);
            flight.savedVelocity = null;
        }
        paused = false;
        pauseLocations.clear();
        audience().message(DodgeboltMessages.DODGEBOLT_RESUMED);
        audience()
                .title(
                        DodgeboltMessages.DODGEBOLT_RESUMED_TITLE,
                        DodgeboltMessages.DODGEBOLT_RESUMED_SUBTITLE);
        updateScoreBar();
        return true;
    }

    public boolean restartCurrentRound() {
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                && getGameStageEnum() != GameStageEnum.COUNTDOWN
                && getGameStageEnum() != GameStageEnum.STOPPING) return false;
        cancelRoundTasks();
        paused = false;
        transitionTo(GameStageEnum.STOPPING);
        audience().message(DodgeboltMessages.DODGEBOLT_ROUND_RESTARTED);
        scheduleRoundTransition(() -> prepareRound(5), 20L);
        return true;
    }

    public boolean forceChampion(@NotNull ChampionshipTeam team) {
        DodgeboltSide side = sideOf(team);
        if (side == null || getGameStageEnum() == GameStageEnum.WAITING) return false;
        if (side == DodgeboltSide.RIGHT) rightWins = WINS_TO_CHAMPION;
        else leftWins = WINS_TO_CHAMPION;
        champion = team;
        finishMatch();
        return true;
    }

    public boolean stopMatch() {
        if (getGameStageEnum() == GameStageEnum.WAITING) return false;
        champion = null;
        finishMatch();
        return true;
    }

    private void finishRound(DodgeboltSide winner) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS) return;
        transitionTo(GameStageEnum.STOPPING);
        cleanupRoundEntities();
        if (winner == DodgeboltSide.RIGHT) rightWins++;
        else leftWins++;
        ChampionshipTeam winningTeam = teamOf(winner);
        audience()
                .message(
                        DodgeboltMessages.DODGEBOLT_ROUND_WIN
                                .replace("%round%", String.valueOf(roundNumber))
                                .replace(
                                        "%team%",
                                        winningTeam == null ? "-" : winningTeam.getColoredName())
                                .replace("%right_wins%", String.valueOf(rightWins))
                                .replace("%left_wins%", String.valueOf(leftWins)));
        audience()
                .title(
                        DodgeboltMessages.DODGEBOLT_ROUND_WIN_TITLE,
                        DodgeboltMessages.DODGEBOLT_ROUND_WIN_SUBTITLE
                                .replace(
                                        "%team%",
                                        winningTeam == null ? "-" : winningTeam.getColoredName())
                                .replace("%right_wins%", String.valueOf(rightWins))
                                .replace("%left_wins%", String.valueOf(leftWins)));

        if (rightWins >= WINS_TO_CHAMPION || leftWins >= WINS_TO_CHAMPION) {
            champion = rightWins >= WINS_TO_CHAMPION ? rightChampionshipTeam : leftChampionshipTeam;
            scheduleRoundTransition(this::finishMatch, 60L);
            return;
        }

        // The inter-round wait is folded into the final countdown: restart-delay seconds plus
        // the normal pre-round countdown, all spent frozen on the restored round spawns.
        roundNumber++;
        int countdownSeconds = Math.max(1, getGameConfig().getRoundRestartDelay()) + 5;
        prepareRound(countdownSeconds);
    }

    private void finishMatch() {
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;
        cancelRoundTasks();
        beginPostGameSettlement();
        ChampionshipTeam settledChampion = champion;
        int finalRightWins = rightWins;
        int finalLeftWins = leftWins;
        boolean settled = isSettlementAllowed();
        restoreParticipantCollisions();
        setParticipantMode(GameMode.ADVENTURE);
        resetParticipants();

        finishGameSettlement(
                () -> {
                    if (settled && settledChampion != null) {
                        timerBar.clear();
                        audience()
                                .actionBar(
                                        ink.ziip.championshipscore.configuration.config.message
                                                .GameMessages.GAME_END_ACTION_BAR
                                                .replace("%game%", gameTypeEnum.toString()));
                        celebration.show(
                                this, roundTasks(), settledChampion, finalRightWins, finalLeftWins);
                    } else {
                        if (settled) {
                            CoreMessages.sendMessageToAllPlayers(
                                    DodgeboltMessages.DODGEBOLT_STOPPED);
                        }
                        announceGameEnd(
                                DodgeboltMessages.DODGEBOLT_GAME_END_TITLE,
                                DodgeboltMessages.DODGEBOLT_GAME_END_SUBTITLE);
                    }
                });
    }

    void logPlatform(Level level, String event, String details) {
        logGame(level, event, details);
    }

    private void spawnArrowToken(DodgeboltSide side) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS) return;
        String configured = arrowSpawn(side);
        if (configured == null || configured.isBlank()) return;
        Location location = LocationConfig.readLocation(configured);
        if (location.getWorld() == null) return;
        ItemStack stack = new ItemStack(Material.ARROW);
        ItemMeta meta = stack.getItemMeta();
        meta.getPersistentDataContainer()
                .set(tokenKey, PersistentDataType.STRING, UUID.randomUUID().toString());
        meta.getPersistentDataContainer().set(tokenSideKey, PersistentDataType.STRING, side.name());
        meta.displayName(
                LegacyText.component(MessageConfig.codeText("dodgebolt-area.spawn-arrow-token-1")));
        stack.setItemMeta(meta);
        Item item = location.getWorld().dropItem(location, stack);
        item.setPickupDelay(0);
        item.setUnlimitedLifetime(true);
        item.setVelocity(new Vector());
        item.setPersistent(false);
        item.setGlowing(true);
        droppedTokens.put(item.getUniqueId(), side);
        ChampionshipTeam receiving =
                side == DodgeboltSide.RIGHT ? rightChampionshipTeam : leftChampionshipTeam;
        if (receiving != null) {
            for (Player receiver : receiving.getOnlinePlayers()) {
                receiver.playSound(
                        receiver.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.55F, 1.35F);
            }
        }
    }

    private void preserveHeldTokens(Player player, @Nullable DodgeboltSide side) {
        int count = countTokenArrows(player);
        stowedTokens.remove(player.getUniqueId());
        if (side == null) return;
        for (int i = 0; i < count; i++) spawnArrowToken(side);
    }

    private void giveBowsToAlivePlayers() {
        for (UUID uuid : roster.alive()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) continue;
            ItemStack bow = new ItemStack(Material.BOW);
            ItemMeta meta = bow.getItemMeta();
            meta.setUnbreakable(true);
            meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
            meta.displayName(
                    LegacyText.component(
                            MessageConfig.codeText("dodgebolt-area.give-bows-to-alive-players-1")));
            bow.setItemMeta(meta);
            player.getInventory().setItem(0, bow);
            player.getInventory().setHeldItemSlot(0);
        }
    }

    private boolean hasTokenArrow(@NotNull Player player, @Nullable DodgeboltSide side) {
        if (side == null) return false;
        for (ItemStack stack : player.getInventory().getContents()) {
            if (tokenSide(stack) == side) return true;
        }
        return false;
    }

    /** Keeps a live arrow unavailable outside the permitted shooting strip without deleting it. */
    public void updateArrowAccess(@NotNull Player player, @NotNull Location location) {
        DodgeboltSide side = sideOf(player);
        if (side == null
                || getGameStageEnum() != GameStageEnum.PROGRESS
                || paused
                || !isGameplayParticipant(player)
                || !isAlive(player)) return;
        if (contains(shootArea(side), location)) {
            restoreStowedTokens(player);
        } else {
            stashTokenArrows(player);
        }
    }

    private void stashTokenArrows(@NotNull Player player) {
        List<ItemStack> stored = null;
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!isTokenArrow(stack)) continue;
            if (stored == null) {
                stored =
                        stowedTokens.computeIfAbsent(
                                player.getUniqueId(), ignored -> new ArrayList<>());
            }
            stored.add(stack.clone());
            player.getInventory().setItem(slot, null);
        }
        if (stored != null && !stored.isEmpty()) {
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("ux-p3.dodgebolt-arrow-stashed"));
        }
    }

    private void restoreStowedTokens(@NotNull Player player) {
        List<ItemStack> stored = stowedTokens.remove(player.getUniqueId());
        if (stored == null || stored.isEmpty()) return;
        List<ItemStack> remaining = new ArrayList<>();
        for (ItemStack stack : stored) {
            remaining.addAll(player.getInventory().addItem(stack.clone()).values());
        }
        if (!remaining.isEmpty()) stowedTokens.put(player.getUniqueId(), remaining);
        CoreMessages.sendActionBar(
                player, MessageConfig.codeText("ux-p3.dodgebolt-arrow-restored"));
    }

    public String cantShootReason(@NotNull Player player) {
        if (paused) return MessageConfig.codeText("ux-p3.dodgebolt-cant-shoot-paused");
        List<ItemStack> stowed = stowedTokens.get(player.getUniqueId());
        if (stowed != null && !stowed.isEmpty())
            return MessageConfig.codeText("ux-p3.dodgebolt-cant-shoot-stowed");
        DodgeboltSide side = sideOf(player);
        if (side != null && !contains(shootArea(side), player.getLocation()))
            return MessageConfig.codeText("ux-p3.dodgebolt-cant-shoot-stowed");
        if (!hasTokenArrow(player, side))
            return MessageConfig.codeText("ux-p3.dodgebolt-cant-shoot-no-arrow");
        return DodgeboltMessages.DODGEBOLT_CANT_SHOOT;
    }

    private int countTokenArrows(@NotNull Player player) {
        int count = 0;
        for (ItemStack stack : player.getInventory().getContents()) {
            if (isTokenArrow(stack)) count += stack.getAmount();
        }
        for (ItemStack stack : stowedTokens.getOrDefault(player.getUniqueId(), List.of())) {
            count += stack.getAmount();
        }
        return count;
    }

    private void startFlightMonitor() {
        eachGameTick(
                1L,
                () -> {
                    if (paused || getGameStageEnum() != GameStageEnum.PROGRESS) return;
                    for (Flight flight : new ArrayList<>(flights.values())) {
                        flight.ticks++;
                        Arrow arrow = flight.arrow;
                        if (!arrow.isValid()
                                || arrow.isDead()
                                || flight.ticks > PROJECTILE_MAX_TICKS
                                || notInArea(arrow.getLocation())) {
                            resolveProjectile(arrow, null);
                        }
                    }
                });
    }

    private void cleanupRoundEntities() {
        platform.cancelShrinkWarning();
        for (Flight flight : flights.values()) flight.arrow.remove();
        flights.clear();
        clearDroppedTokens();
        stowedTokens.clear();
        for (Player player : participants()) {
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
        cancelIntroduction();
        cancelFinalCountdown();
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
                                "%right%",
                                rightChampionshipTeam == null
                                        ? "-"
                                        : rightChampionshipTeam.getColoredName())
                        .replace(
                                "%left%",
                                leftChampionshipTeam == null
                                        ? "-"
                                        : leftChampionshipTeam.getColoredName())
                        .replace("%right_wins%", String.valueOf(rightWins))
                        .replace("%left_wins%", String.valueOf(leftWins))
                        .replace(
                                "%right_alive%", String.valueOf(getAliveCount(DodgeboltSide.RIGHT)))
                        .replace("%left_alive%", String.valueOf(getAliveCount(DodgeboltSide.LEFT)))
                        .replace("%state%", state),
                1D);
    }

    public @Nullable DodgeboltSide sideOf(@Nullable Player player) {
        return player == null ? null : roster.sideOf(player.getUniqueId());
    }

    public @Nullable DodgeboltSide sideOf(@Nullable ChampionshipTeam team) {
        if (team == null) return null;
        if (team.equals(rightChampionshipTeam)) return DodgeboltSide.RIGHT;
        if (team.equals(leftChampionshipTeam)) return DodgeboltSide.LEFT;
        return null;
    }

    public boolean inOwnArea(@NotNull Player player, @NotNull Location location) {
        DodgeboltSide side = sideOf(player);
        return side != null && contains(sideArea(side), location);
    }

    @Override
    public boolean notInArea(@NotNull Location location) {
        Vector areaPos1 = getGameConfig().getAreaPos1();
        Vector areaPos2 = getGameConfig().getAreaPos2();
        Location spectatorSpawn = getSpectatorSpawnLocation();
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
        return roster.eliminated(player.getUniqueId());
    }

    public void teleportToSpectatorArea(@NotNull Player player) {
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(player, this, getSpectatorSpawnLocation());
    }

    @Override
    public boolean isSpectatorLocationAllowed(@NotNull Location location) {
        Vector pos1 = getGameConfig().getSpectatorAreaPos1();
        Vector pos2 = getGameConfig().getSpectatorAreaPos2();
        Location spectatorSpawn = getSpectatorSpawnLocation();
        return pos1 != null
                && pos2 != null
                && spectatorSpawn != null
                && location.getWorld() != null
                && spectatorSpawn.getWorld() != null
                && location.getWorld().getName().equals(spectatorSpawn.getWorld().getName())
                && contains(box(pos1, pos2), location)
                && notInArea(location);
    }

    private BoundingBox sideArea(DodgeboltSide side) {
        return side == DodgeboltSide.RIGHT
                ? box(getGameConfig().getRightAreaPos1(), getGameConfig().getRightAreaPos2())
                : box(getGameConfig().getLeftAreaPos1(), getGameConfig().getLeftAreaPos2());
    }

    private BoundingBox shootArea(DodgeboltSide side) {
        return side == DodgeboltSide.RIGHT
                ? box(getGameConfig().getRightShootPos1(), getGameConfig().getRightShootPos2())
                : box(getGameConfig().getLeftShootPos1(), getGameConfig().getLeftShootPos2());
    }

    private static BoundingBox box(Vector a, Vector b) {
        return BoundingBox.of(
                Vector.getMinimum(a, b), Vector.getMaximum(a, b).add(new Vector(1, 1, 1)));
    }

    private static boolean contains(BoundingBox box, Location location) {
        return location.getWorld() != null && box.contains(location.toVector());
    }

    private void restoreParticipantCollisions() {
        for (Player player : participants()) player.setCollidable(true);
    }

    public int getAliveCount(@NotNull DodgeboltSide side) {
        return roster.aliveCount(side);
    }

    private @Nullable UUID firstOfflineAlivePlayer() {
        for (UUID uuid : roster.alive()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) return uuid;
        }
        return null;
    }

    private boolean roundWon() {
        return getAliveCount(DodgeboltSide.RIGHT) == 0 || getAliveCount(DodgeboltSide.LEFT) == 0;
    }

    private ChampionshipTeam teamOf(DodgeboltSide side) {
        return side == DodgeboltSide.RIGHT ? rightChampionshipTeam : leftChampionshipTeam;
    }

    private String arrowSpawn(DodgeboltSide side) {
        return side == DodgeboltSide.RIGHT
                ? getGameConfig().getRightArrowSpawnPoint()
                : getGameConfig().getLeftArrowSpawnPoint();
    }

    private List<Player> participants() {
        return roster.ids().stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList();
    }

    private void teleportTeamsToRoundSpawns() {
        teleportTeam(DodgeboltSide.RIGHT, getGameConfig().getRightSpawnPoints());
        teleportTeam(DodgeboltSide.LEFT, getGameConfig().getLeftSpawnPoints());
    }

    private void teleportTeam(DodgeboltSide side, List<String> spawns) {
        if (spawns == null || spawns.isEmpty()) return;
        int index = 0;
        for (Player player : participants()) {
            if (sideOf(player) != side) continue;
            int spawnIndex = index++;
            Location spawn = LocationConfig.readLocation(spawns.get(spawnIndex % spawns.size()));
            player.teleport(
                    TeleportPositions.getCollisionSafeTeleportLocation(
                            spawn, spawnIndex / spawns.size()));
        }
    }

    @Override
    public boolean notAreaPlayer(@NotNull Player player) {
        return !roster.ids().contains(player.getUniqueId());
    }

    @Override
    public Collection<UUID> getParticipantUniqueIds() {
        return roster.ids();
    }

    public void teleportParticipant(Player player) {
        if (isIntroductionPhase() && getGameConfig().getIntroductionSpawnPoint() != null) {
            player.teleport(getGameConfig().getIntroductionSpawnPoint());
            return;
        }
        DodgeboltSide side = sideOf(player);
        if (side == null) {
            player.teleport(getSpectatorSpawnLocation());
            return;
        }
        List<String> spawns =
                side == DodgeboltSide.RIGHT
                        ? getGameConfig().getRightSpawnPoints()
                        : getGameConfig().getLeftSpawnPoints();
        if (spawns != null && !spawns.isEmpty())
            player.teleport(LocationConfig.readLocation(spawns.getFirst()));
    }

    private static void cancelTask(@Nullable RoundTasks.Handle task) {
        if (task != null) task.cancel();
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        if (isAlive(event.getPlayer()) && getGameStageEnum() == GameStageEnum.PROGRESS)
            pauseMatch(event.getPlayer());
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (notAreaPlayer(player)) return;
        if (getGameStageEnum() == GameStageEnum.PROGRESS) {
            if (isAlive(player)) {
                Location saved = pauseLocations.get(player.getUniqueId());
                if (saved != null) player.teleport(saved);
                else teleportParticipant(player);
                player.setGameMode(GameMode.SURVIVAL);
                player.setCollidable(true);
            } else {
                teleportToSpectatorArea(player);
            }
            return;
        }
        if (getGameStageEnum() == GameStageEnum.PREPARATION
                || getGameStageEnum() == GameStageEnum.COUNTDOWN) {
            teleportParticipant(player);
            player.setGameMode(
                    getGameStageEnum() == GameStageEnum.COUNTDOWN
                            ? GameMode.SURVIVAL
                            : GameMode.ADVENTURE);
            return;
        }
        player.getInventory().clear();
        recovery().teleportToLobby(player);
        player.setGameMode(GameMode.ADVENTURE);
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setDroppedExp(0);
        Player player = event.getEntity();
        if (getGameStageEnum() == GameStageEnum.PROGRESS && isAlive(player) && !paused)
            eliminate(player, false);
        scheduleParticipantRespawn(
                player,
                () -> {
                    teleportToSpectatorArea(player);
                });
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return getGameConfig().getSpectatorSpawnPoint();
    }

    @Override
    public String getWorldName() {
        return getGameConfig().getConfiguredWorld();
    }

    @Override
    public DodgeboltConfig getGameConfig() {
        return (DodgeboltConfig) gameConfig;
    }

    @Override
    public DodgeboltHandler getGameHandler() {
        return (DodgeboltHandler) gameHandler;
    }

    @Override
    public void endGame() {
        stopMatch();
    }

    @Override
    public void dispose() {
        clearDroppedTokens();
        super.dispose();
    }

    @Override
    public void resetArea() {
        cancelRoundTasks();
        roundNumber = 0;
        rightWins = 0;
        leftWins = 0;
        shotsThisRound = 0;
        paused = false;
        champion = null;
        firstRoundArrowTeam = null;
        roster = DodgeboltRoster.empty();
        pauseLocations.clear();
        stowedTokens.clear();
        platform.close();
        preloadMap();
    }

    private static final class Flight {
        private final Arrow arrow;
        private final DodgeboltSide destination;
        private int ticks;
        private Vector savedVelocity;

        private Flight(Arrow arrow, DodgeboltSide destination) {
            this.arrow = arrow;
            this.destination = destination;
        }
    }

    @Override
    public void announceFinalists(
            CommandSender requester,
            String area,
            ChampionshipTeam right,
            ChampionshipTeam left,
            ChampionshipTeam higherSeed,
            boolean tied,
            boolean forcePartialRoster) {
        if (tied)
            CoreMessages.sendAdminInfo(requester, EventMessages.SCHEDULE_FINALE_DODGEBOLT_TIE_SEED);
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

    @Override
    public List<String> finaleIntroduction() {
        return ScheduleMessageConfig.DODGEBOLT;
    }

    @Override
    public List<String> finaleRules() {
        return ScheduleMessageConfig.DODGEBOLT_POINTS;
    }

    @Override
    public String finaleStartFailure(boolean forced) {
        return forced
                ? EventMessages.SCHEDULE_FINALE_DODGEBOLT_FORCED_START_FAILED
                : EventMessages.SCHEDULE_FINALE_DODGEBOLT_START_FAILED;
    }

    @Override
    public boolean requiresSeed() {
        return true;
    }

    @Override
    public void prepareSeed(ChampionshipTeam seed) {
        setFirstRoundArrowTeam(seed);
    }

    @Override
    public boolean startFinalists(
            ChampionshipTeam right, ChampionshipTeam left, Set<UUID> partialRoster) {
        return tryStartGame(right, left, partialRoster);
    }

    @Override
    public boolean pauseMatch() {
        return pauseMatch(null);
    }
}
