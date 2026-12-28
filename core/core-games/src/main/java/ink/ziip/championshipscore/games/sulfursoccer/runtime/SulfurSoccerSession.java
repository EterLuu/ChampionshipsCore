package ink.ziip.championshipscore.games.sulfursoccer.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.SulfurSoccerMessages;
import ink.ziip.championshipscore.core.finale.FinaleOutcome;
import ink.ziip.championshipscore.core.finale.FinaleResolution;
import ink.ziip.championshipscore.core.game.flow.MultiBoutMatchFlow;
import ink.ziip.championshipscore.core.game.session.PairedMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.games.sulfursoccer.geometry.SulfurSoccerGeometry;
import ink.ziip.championshipscore.games.sulfursoccer.geometry.SulfurSoccerPenaltyLayout;
import ink.ziip.championshipscore.games.sulfursoccer.mechanics.SulfurSoccerPenaltyBarrier;
import ink.ziip.championshipscore.games.sulfursoccer.mechanics.SulfurSoccerShootout;
import ink.ziip.championshipscore.games.sulfursoccer.mechanics.SulfurSoccerSpawns;
import ink.ziip.championshipscore.games.sulfursoccer.model.SulfurSoccerSide;
import ink.ziip.championshipscore.games.sulfursoccer.presentation.SulfurSoccerSidebar;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.Sound;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.SulfurCube;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.logging.Level;

/** A timed first-to-N finale, using native cube physics and alternating penalties on a tie. */
public final class SulfurSoccerSession extends PairedMatchSession<SulfurSoccerConfig> {
    private SulfurScoreDisplay scoreDisplay;

    private SulfurScoreDisplay scoreDisplay() {
        if (scoreDisplay == null) scoreDisplay = new SulfurScoreDisplay(this, timerBar);
        return scoreDisplay;
    }

    private SulfurShootout penalties;

    private SulfurShootout penalties() {
        if (penalties == null) penalties = new SulfurShootout(this);
        return penalties;
    }

    static final int WARMUP_SECONDS = GamesConfig.defaults().sulfurSoccer().rules().warmupSeconds();
    static final int PEARL_COOLDOWN_TICKS = 160;
    private final NamespacedKey ballKey;
    final Map<UUID, Location> spawns = new LinkedHashMap<>();
    private final Map<UUID, Integer> pearlReadyTicks = new HashMap<>();
    private final Map<UUID, EnderPearl> pearls = new HashMap<>();
    SulfurSoccerMatch match;
    SulfurSoccerShootout shootout;
    SulfurSoccerPenaltyLayout rightPenalty;
    SulfurSoccerPenaltyLayout leftPenalty;
    final SulfurSoccerPenaltyBarrier penaltyBarrier = new SulfurSoccerPenaltyBarrier();
    int keeperSlot = 1;
    SulfurCube ball;
    Vector previousBallCenter;
    private BoundingBox field;
    BoundingBox rightGoal;
    BoundingBox leftGoal;
    boolean paused;
    boolean manuallyPaused;
    private Location pausedBallLocation;
    private Vector pausedBallVelocity;
    int ticks;
    private ChampionshipTeam champion;
    private boolean openingKickoff;
    private double pitchFloorY;
    private long pearlGeneration;

    /** Original smooth-quartz goal blocks, restored when this match leaves the field. */
    private final Map<Vector, Material> originalGoalBlocks = new LinkedHashMap<>();

    private final String eventId;
    private FinaleResolution resolution = FinaleResolution.PLAYED;

    public SulfurSoccerSession(SessionContext<SulfurSoccerConfig> request) {
        super(
                request,
                new MultiBoutMatchFlow(s -> ((SulfurSoccerSession) s).champion != null, true));
        ballKey = new NamespacedKey(plugin, "sulfursoccer_ball");
        eventId = FinaleOutcome.eventId(plugin, context);
    }

    @Override
    protected void onOpen() {
        var bindings = new SulfurSoccerEvents(this);
        events.listen(bindings);
        events.onMove(org.bukkit.event.EventPriority.HIGH, bindings::handleRoutedPlayerMoveHigh);
    }

    @Override
    public Location spectatorSpawn() {
        return config.bind(config.getSpectatorSpawnPoint());
    }

    @Override
    public int remainingSeconds() {
        return match == null
                ? 0
                : isWarmingUp()
                        ? match.warmupSeconds()
                        : isShootout() ? shootout.secondsRemaining() : match.regulationSeconds();
    }

    public int getRightGoals() {
        return match == null ? 0 : match.goals(SulfurSoccerSide.RIGHT);
    }

    public int getLeftGoals() {
        return match == null ? 0 : match.goals(SulfurSoccerSide.LEFT);
    }

    public boolean isPaused() {
        return paused;
    }

    public boolean isWarmingUp() {
        return match != null && match.warmingUp();
    }

    public boolean isShootout() {
        return shootout != null && stage() == GameStageEnum.PROGRESS;
    }

    public boolean isPlayPhase() {
        return stage() == GameStageEnum.PROGRESS
                || stage() == GameStageEnum.PREPARATION && isWarmingUp();
    }

    public String getStateText() {
        return scoreDisplay().getStateText();
    }

    /** Force a valid finalist to win when a referee must settle the finale. */
    public boolean forceChampion(ChampionshipTeam team) {
        if (team == null
                || stage() == GameStageEnum.WAITING
                || stage() == GameStageEnum.END
                || (!team.equals(rightTeam()) && !team.equals(leftTeam()))) return false;
        resolution = FinaleResolution.FORCE_WIN;
        champion = team;
        if (stage() == GameStageEnum.PROGRESS) finishBout();
        else settle();
        return true;
    }

    /** Administrative controls shared by finale commands. */
    public boolean pauseMatch() {
        if (match == null || stage() != GameStageEnum.PROGRESS || manuallyPaused) return false;
        manuallyPaused = true;
        setPaused(true);
        return true;
    }

    public boolean resumeMatch() {
        if (match == null || stage() != GameStageEnum.PROGRESS || !manuallyPaused) return false;
        manuallyPaused = false;
        refreshPauseState();
        return true;
    }

    public boolean restartCurrentRound() {
        if (match == null || stage() != GameStageEnum.PROGRESS || isShootout()) return false;
        finishBout();
        return true;
    }

    @Override
    public Collection<Location> preloadLocations() {
        field = SulfurSoccerGeometry.box(config.getAreaPos1(), config.getAreaPos2());
        rightGoal = SulfurSoccerGeometry.box(config.getRightGoalPos1(), config.getRightGoalPos2());
        leftGoal = SulfurSoccerGeometry.box(config.getLeftGoalPos1(), config.getLeftGoalPos2());

        List<Location> points = new ArrayList<>();
        points.add(spectatorSpawn());
        points.add(config.bind(config.getBallSpawnPoint()));
        for (var raw : config.getRightSpawnPoints())
            points.add(config.bind(config.parseSpawn(raw)));
        for (var raw : config.getLeftSpawnPoints()) points.add(config.bind(config.parseSpawn(raw)));
        Set<Long> colorChunks = new HashSet<>();
        World world = Bukkit.getWorld(slot.getWorldName());
        // Preload the entire pitch, including keeper markers outside the player spawn chunks.
        for (int x = ((int) Math.floor(field.getMinX())) >> 4;
                x <= ((int) Math.ceil(field.getMaxX()) - 1) >> 4;
                x++)
            for (int z = ((int) Math.floor(field.getMinZ())) >> 4;
                    z <= ((int) Math.ceil(field.getMaxZ()) - 1) >> 4;
                    z++)
                points.add(
                        new Location(
                                world, x * 16 + 8, config.getBallSpawnPoint().getY(), z * 16 + 8));
        for (List<Vector> blocks :
                List.of(config.getRightTeamColorBlocks(), config.getLeftTeamColorBlocks())) {
            for (var raw : blocks) {
                Vector block = SulfurSoccerConfig.parseColorBlock(raw);
                int x = block.getBlockX() >> 4, z = block.getBlockZ() >> 4;
                if (colorChunks.add(((long) x << 32) | (z & 0xffffffffL)))
                    points.add(new Location(world, x * 16 + 8, block.getY(), z * 16 + 8));
            }
        }
        return points;
    }

    @Override
    public void prepareArena() {
        World world = Bukkit.getWorld(slot.getWorldName());
        SulfurSoccerSpawns.Layout layout;
        try {
            layout = SulfurSoccerSpawns.resolve(world, config);
        } catch (IllegalArgumentException failure) {
            slot.log(
                    Level.WARNING,
                    MessageConfig.logText("logs.games.SulfurSoccer.session.spawn-tag"),
                    failure.getMessage());
            audience.message(
                    SulfurSoccerMessages.SULFUR_SOCCER_START_FAILED + " " + failure.getMessage());
            abortAndReset();
            return;
        }
        World stadium = Bukkit.getWorld(slot.getWorldName());
        applyTeamColors(
                stadium,
                config,
                rightTeam().getColorName(),
                leftTeam().getColorName(),
                originalGoalBlocks);
        rememberGoalColors(stadium, rightGoal, concreteMaterial(rightTeam().getColorName()));
        rememberGoalColors(stadium, leftGoal, concreteMaterial(leftTeam().getColorName()));
        champion = null;
        openingKickoff = true;
        pitchFloorY = layout.floorY();
        match = new SulfurSoccerMatch(config.getGoalsToWin(), config.getTimer());
        shootout = null;
        try {
            rightPenalty =
                    SulfurSoccerPenaltyLayout.resolve(field, rightGoal, leftGoal, pitchFloorY);
            leftPenalty =
                    SulfurSoccerPenaltyLayout.resolve(field, leftGoal, rightGoal, pitchFloorY);
            penalties().validatePenaltySpace(world, rightPenalty);
            penalties().validatePenaltySpace(world, leftPenalty);
        } catch (IllegalArgumentException failure) {
            slot.log(
                    Level.WARNING,
                    MessageConfig.logText("logs.games.SulfurSoccer.session.penalty-field-tag"),
                    failure.getMessage());
            audience.message(
                    SulfurSoccerMessages.SULFUR_SOCCER_START_FAILED + " " + failure.getMessage());
            abortAndReset();
            return;
        }
        assignSpawns(rightTeam(), layout.right());
        assignSpawns(leftTeam(), layout.left());
    }

    @Override
    public void prepareBout(int index) {
        if (index > 0) {
            prepareKickoff(true);
            return;
        }
        if (slot.isEventRun()) beginWarmup();
        else {
            audience.preparation(MessageConfig.codeText("games.SulfurSoccer.start-preparation"));
            prepareKickoff();
        }
    }

    static Material concreteMaterial(String colorName) {
        Material material =
                colorName == null
                        ? null
                        : Material.getMaterial(colorName.toUpperCase(Locale.ROOT) + "_CONCRETE");
        if (material == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.SulfurSoccer.field.unknown-team-color"));
        return material;
    }

    /** Explicit accents remain owned by their side even when both teams share or swap colours. */
    static int applyTeamColors(
            World world, SulfurSoccerConfig config, String rightColor, String leftColor) {
        return applyTeamColors(world, config, rightColor, leftColor, new LinkedHashMap<>());
    }

    static int applyTeamColors(
            World world,
            SulfurSoccerConfig config,
            String rightColor,
            String leftColor,
            Map<Vector, Material> original) {
        Material right = concreteMaterial(rightColor), left = concreteMaterial(leftColor);
        int changed = 0;
        for (SulfurSoccerSide side : SulfurSoccerSide.values()) {
            List<Vector> blocks =
                    side == SulfurSoccerSide.RIGHT
                            ? config.getRightTeamColorBlocks()
                            : config.getLeftTeamColorBlocks();
            Material material = side == SulfurSoccerSide.RIGHT ? right : left;
            for (var raw : blocks) {
                Vector point = SulfurSoccerConfig.parseColorBlock(raw);
                org.bukkit.block.Block block =
                        world.getBlockAt(point.getBlockX(), point.getBlockY(), point.getBlockZ());
                if (block.getType().name().endsWith("_CONCRETE") && block.getType() != material) {
                    original.putIfAbsent(point.clone(), block.getType());
                    block.setType(material, false);
                    changed++;
                }
            }
        }
        return changed;
    }

    /**
     * Recolours only the smooth-quartz shell immediately around a goal's configured empty volume.
     * The returned map records the original material so a later match can restore the template.
     */
    static Map<Vector, Material> applyGoalColors(World world, BoundingBox goal, Material concrete) {
        if (world == null
                || goal == null
                || concrete == null
                || !concrete.name().endsWith("_CONCRETE"))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.SulfurSoccer.field.invalid-goal-colors"));
        Map<Vector, Material> original = new LinkedHashMap<>();
        BoundingBox shell = goal.clone().expand(1.0, 1.0, 1.0);
        int minX = (int) Math.floor(shell.getMinX());
        int minY = (int) Math.floor(shell.getMinY());
        int minZ = (int) Math.floor(shell.getMinZ());
        int maxX = (int) Math.ceil(shell.getMaxX());
        int maxY = (int) Math.ceil(shell.getMaxY());
        int maxZ = (int) Math.ceil(shell.getMaxZ());
        for (int x = minX; x < maxX; x++)
            for (int y = minY; y < maxY; y++)
                for (int z = minZ; z < maxZ; z++) {
                    org.bukkit.block.Block block = world.getBlockAt(x, y, z);
                    if (block.getType() != Material.SMOOTH_QUARTZ) continue;
                    Vector point = new Vector(x, y, z);
                    original.put(point, Material.SMOOTH_QUARTZ);
                    block.setType(concrete, false);
                }
        return original;
    }

    static void restoreGoalColors(World world, Map<Vector, Material> original) {
        if (world == null || original == null) return;
        for (Map.Entry<Vector, Material> entry : original.entrySet()) {
            Vector point = entry.getKey();
            world.getBlockAt(point.getBlockX(), point.getBlockY(), point.getBlockZ())
                    .setType(entry.getValue(), false);
        }
    }

    private void rememberGoalColors(World world, BoundingBox goal, Material concrete) {
        originalGoalBlocks.putAll(applyGoalColors(world, goal, concrete));
    }

    private void assignSpawns(ChampionshipTeam team, List<Location> points) {
        int index = 0;
        for (UUID player : team.getMembers())
            spawns.put(player, points.get(index++ % points.size()).clone());
    }

    List<Player> players() {
        return participants().stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList();
    }

    private void prepareKickoff() {
        prepareKickoff(false);
    }

    private void prepareKickoff(boolean showGoal) {
        match.stopPlay();
        if (stage() == GameStageEnum.PROGRESS) intermission();
        removeBall();
        removePearls();
        recovery.resetParticipants();
        for (Player player : players()) restorePlayer(player);
        updateScore();
        Runnable countdown =
                () ->
                        startFinalCountdown(
                                config.getKickoffCountdown(),
                                slot.getGameTypeEnum().toString(),
                                openingKickoff
                                        ? SulfurSoccerMessages.SULFUR_SOCCER_OPENING_TITLE
                                        : SulfurSoccerMessages.SULFUR_SOCCER_RESTART_TITLE,
                                openingKickoff ? GameMessages.GAME_START_SUBTITLE : "",
                                this::beginPlay);
        ((SulfurSoccerSlot) slot).transition(this, GameStageEnum.COUNTDOWN);
        // Regulation continues through goal celebrations and restart countdowns.
        if (!openingKickoff || slot.isEventRun())
            roundTasks().repeat(GameStageEnum.COUNTDOWN, 1L, 1L, this::tick);
        if (showGoal) roundTasks().later(GameStageEnum.COUNTDOWN, 40L, countdown);
        else countdown.run();
    }

    private void beginPlay() {
        boolean firstKickoff = openingKickoff;
        openingKickoff = false;
        match.kickOff();
        paused = manuallyPaused || !everyoneOnline();
        if (firstKickoff) startPearlCooldown();
        spawnBall();
        eachGameTick(1L, this::tick);
        updateScore();
    }

    private void beginWarmup() {
        match.startWarmup(config.games().sulfurSoccer().rules().warmupSeconds());
        paused = manuallyPaused || !everyoneOnline();
        recovery.resetParticipants();
        for (Player player : players()) restorePlayer(player);
        startPearlCooldown();
        spawnBall();
        roundTasks().repeat(GameStageEnum.PREPARATION, 1L, 1L, this::tick);
        audience.message(SulfurSoccerMessages.SULFUR_SOCCER_WARMUP_START);
        updateScore();
    }

    void spawnBall() {
        spawnBall(config.bind(config.getBallSpawnPoint()));
    }

    void spawnBall(Location spawn) {
        removeBall();
        ball =
                spawn.getWorld()
                        .spawn(
                                spawn,
                                SulfurCube.class,
                                cube -> {
                                    cube.setAdult();
                                    cube.setAgeLock(true);
                                    cube.setSize(2);
                                    cube.setWander(false);
                                    // BODY is the swallowed block slot in the project's Paper 26.2
                                    // API.
                                    // A wood block selects the native bouncy archetype and disables
                                    // autonomous movement.
                                    cube.getEquipment()
                                            .setItem(
                                                    EquipmentSlot.BODY,
                                                    new ItemStack(Material.BIRCH_PLANKS));
                                    cube.setCanPickupItems(false);
                                    cube.setRemoveWhenFarAway(false);
                                    cube.setPersistent(false);
                                    cube.setCollidable(true);
                                    cube.setVelocity(new Vector());
                                    cube.getPersistentDataContainer()
                                            .set(
                                                    ballKey,
                                                    PersistentDataType.STRING,
                                                    config.getAreaName());
                                });
        previousBallCenter = ball.getBoundingBox().getCenter();
        if (paused) freezeBall();
    }

    public boolean isBall(Entity entity) {
        return entity != null && ball != null && entity.getUniqueId().equals(ball.getUniqueId());
    }

    public boolean canKick(Player player) {
        return isPlayPhase()
                && match != null
                && !paused
                && (isShootout() ? shootout.canStrike(player.getUniqueId()) : match.playing())
                && !slot.notAreaPlayer(player)
                && !slot.isManagedSpectator(player)
                && player.getGameMode() == GameMode.ADVENTURE
                && !slot.notInArea(player.getLocation());
    }

    /**
     * Consume the sole shot at the native attack-push event, after attack eligibility has been
     * checked.
     */
    public boolean allowAttackPush(Player player) {
        return canKick(player) && (!isShootout() || shootout.strike(player.getUniqueId()));
    }

    public boolean canContactBall(Player player) {
        return !isShootout() && canKick(player);
    }

    void startShootoutClock() {
        if (stage() != GameStageEnum.PROGRESS)
            ((SulfurSoccerSlot) slot).transition(this, GameStageEnum.PROGRESS);
        eachGameTick(1L, this::tick);
    }

    private void tick() {
        ticks++;
        if (match == null || stage() == GameStageEnum.END || stage() == GameStageEnum.WAITING)
            return;
        refreshPauseState();
        if (!paused
                && isPlayPhase()
                && match.lastRegulationTick()
                && ball != null
                && ball.isValid()
                && !ball.isDead()) {
            var goal =
                    match.finalCrossing(
                            rightGoal,
                            leftGoal,
                            previousBallCenter,
                            ball.getBoundingBox().getCenter());
            if (goal != null) {
                announceGoal(goal);
                if (match.winner() != null) {
                    finishWithWinner(match.winner());
                    return;
                }
            }
        }
        if (!paused && !isShootout() && match.tickRegulation()) {
            slot.cancelFinalCountdown();
            removeBall();
            removePearls();
            if (match.winner() != null) {
                audience.message(scoreText(SulfurSoccerMessages.SULFUR_SOCCER_TIME_UP));
                finishWithWinner(match.winner());
            } else penalties().beginShootout();
            return;
        }
        if (isShootout()) {
            penalties().tickShootout();
            return;
        }
        if (!isPlayPhase() || !match.playing()) {
            if (ticks % 20 == 0) updateScore();
            return;
        }
        if (!paused && isWarmingUp() && match.tickWarmup()) {
            run.completedWarmup();
            pearlReadyTicks.clear();
            prepareKickoff();
            return;
        }
        if (ball == null || !ball.isValid() || ball.isDead()) {
            resetLostBall();
            return;
        }
        if (paused) {
            holdPausedBall();
            return;
        }
        Vector center = ball.getBoundingBox().getCenter();
        SulfurSoccerSide goal =
                SulfurSoccerGeometry.crossedGoal(rightGoal, leftGoal, previousBallCenter, center);
        previousBallCenter = center;
        if (goal != null) {
            scoreGoal(goal);
        } else if (slot.notInArea(ball.getLocation())) {
            resetLostBall();
        } else if (ticks % 20 == 0) {
            updateScore();
        }
    }

    private void scoreGoal(SulfurSoccerSide defending) {
        if (isWarmingUp()) {
            spawnBall();
            return;
        }
        if (!match.enterGoal(defending)) return;
        announceGoal(defending);
        if (match.winner() != null) finishWithWinner(match.winner());
        else finishBout();
    }

    private void announceGoal(SulfurSoccerSide defending) {
        removeBall();
        ChampionshipTeam scoringTeam =
                defending == SulfurSoccerSide.RIGHT ? leftTeam() : rightTeam();
        audience.message(
                scoreText(SulfurSoccerMessages.SULFUR_SOCCER_GOAL)
                        .replace("%team%", scoringTeam.getColoredName()));
        audience.title(
                SulfurSoccerMessages.SULFUR_SOCCER_GOAL_TITLE,
                scoreText(SulfurSoccerMessages.SULFUR_SOCCER_GOAL_SUBTITLE)
                        .replace("%team%", scoringTeam.getColoredName()));
        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !isGameplayParticipant(player) || player.isDead()) continue;
            boolean scored = scoringTeam.getMembers().contains(id);
            player.playSound(
                    player.getLocation(),
                    scored ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS,
                    0.4F,
                    scored ? 1F : 0.75F);
        }
    }

    private void resetLostBall() {
        if (isWarmingUp()) spawnBall();
        else {
            audience.message(SulfurSoccerMessages.SULFUR_SOCCER_BALL_RESET);
            prepareKickoff();
        }
    }

    boolean everyoneOnline() {
        // Keep the reconnect pause behavior after a successful start.
        return pendingPlacement.isEmpty()
                && rightTeam() != null
                && leftTeam() != null
                && rightTeam().getOnlinePlayers().size() == rightTeam().getMembers().size()
                && leftTeam().getOnlinePlayers().size() == leftTeam().getMembers().size();
    }

    void finishWithWinner(SulfurSoccerSide winner) {
        champion = winner == SulfurSoccerSide.RIGHT ? rightTeam() : leftTeam();
        if (stage() == GameStageEnum.PROGRESS) finishBout();
        else settle();
    }

    public boolean selectPenaltyDirection(Player player, int slot) {
        return penalties().selectPenaltyDirection(player, slot);
    }

    public boolean isShootoutPreparingShooter(Player player) {
        return penalties().isShootoutPreparingShooter(player);
    }

    public Location penaltyMoveDestination(Player player, Location from, Location to) {
        return penalties().penaltyMoveDestination(player, from, to);
    }

    void holdPausedBall() {
        if (ball != null && pausedBallLocation != null) {
            ball.teleport(pausedBallLocation);
            ball.setVelocity(new Vector());
        }
    }

    private void freezeBall() {
        if (ball == null) return;
        pausedBallLocation = ball.getLocation();
        pausedBallVelocity = ball.getVelocity();
        ball.setGravity(false);
        ball.setVelocity(new Vector());
    }

    private void refreshPauseState() {
        if (!pendingPlacement.isEmpty() && ticks % 20 == 0)
            for (var id : Set.copyOf(pendingPlacement)) {
                var p = Bukkit.getPlayer(id);
                if (p != null && p.isOnline() && !p.isDead() && isGameplayParticipant(p))
                    restorePlayer(p);
            }
        setPaused(manuallyPaused || !everyoneOnline());
    }

    private void setPaused(boolean value) {
        if (paused == value) return;
        paused = value;
        if (!paused && !isShootout() && isPlayPhase() && !spawns.isEmpty())
            for (var player : players())
                if (isGameplayParticipant(player)
                        && !player.getInventory().contains(Material.ENDER_PEARL)) givePearl(player);
        if (paused) {
            freezeBall();
            removePearls();
        } else if (ball != null && pausedBallVelocity != null) {
            ball.setGravity(!isShootout() || shootout.struck());
            ball.setVelocity(pausedBallVelocity);
            previousBallCenter = ball.getBoundingBox().getCenter();
        }
        audience.message(
                paused
                        ? SulfurSoccerMessages.SULFUR_SOCCER_PAUSED
                        : SulfurSoccerMessages.SULFUR_SOCCER_RESUMED);
        updateScore();
    }

    String scoreText(String message) {
        return scoreDisplay().scoreText(message);
    }

    String penaltyText(String message) {
        return scoreDisplay().penaltyText(message);
    }

    void updateScore() {
        scoreDisplay().updateScore();
    }

    String regulationTime() {
        int seconds = match == null ? config.getTimer() : match.regulationSeconds();
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    public boolean canUsePearl(Player player) {
        return !isShootout() && canKick(player) && pearlCooldown(player.getUniqueId()) == 0;
    }

    void startPearlCooldown() {
        for (UUID player : participants())
            pearlReadyTicks.put(player, ticks + PEARL_COOLDOWN_TICKS);
        for (Player player : players()) startPearlCooldown(player);
    }

    void startPearlCooldown(Player player) {
        pearlReadyTicks.put(player.getUniqueId(), ticks + PEARL_COOLDOWN_TICKS);
        player.setCooldown(Material.ENDER_PEARL, PEARL_COOLDOWN_TICKS);
    }

    int pearlCooldown(UUID player) {
        return Math.max(0, pearlReadyTicks.getOrDefault(player, 0) - ticks);
    }

    public void recordPearlLaunch(Player player, EnderPearl pearl) {
        pearlReadyTicks.put(player.getUniqueId(), ticks + PEARL_COOLDOWN_TICKS);
        pearls.values().removeIf(entity -> !entity.isValid());
        pearls.put(pearl.getUniqueId(), pearl);
        player.setCooldown(Material.ENDER_PEARL, PEARL_COOLDOWN_TICKS);
        long generation = pearlGeneration;
        // Vanilla consumes the item and writes its own cooldown after the launch event finishes.
        long game = slot.captureGameGeneration();
        roundTasks()
                .later(
                        stage(),
                        1L,
                        () -> {
                            if (generation == pearlGeneration
                                    && isPlayPhase()
                                    && !isShootout()
                                    && slot.isCurrentParticipantConnection(game, player)
                                    && isGameplayParticipant(player)) givePearl(player);
                        });
    }

    public boolean validPearlDestination(Location destination) {
        return !slot.notInArea(destination)
                && SulfurSoccerGeometry.finite(destination.toVector())
                && destination.getY() <= pitchFloorY + 2;
    }

    private void givePearl(Player player) {
        player.getInventory().remove(Material.ENDER_PEARL);
        ItemStack pearl = new ItemStack(Material.ENDER_PEARL);
        var meta = pearl.getItemMeta();
        if (meta != null) {
            meta.displayName(
                    ink.ziip.championshipscore.platform.bukkit.text.LegacyText.component(
                                    MessageConfig.codeText("games.SulfurSoccer.pearl-name"))
                            .decoration(
                                    net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
            meta.lore(
                    List.of(
                            ink.ziip.championshipscore.platform.bukkit.text.LegacyText.component(
                                            MessageConfig.codeText("games.SulfurSoccer.pearl-lore"))
                                    .decoration(
                                            net.kyori.adventure.text.format.TextDecoration.ITALIC,
                                            false)));
            pearl.setItemMeta(meta);
        }
        player.getInventory().setItem(8, pearl);
        player.setCooldown(Material.ENDER_PEARL, pearlCooldown(player.getUniqueId()));
    }

    private void removePearls() {
        pearlGeneration++;
        for (EnderPearl pearl : pearls.values()) pearl.remove();
        pearls.clear();
    }

    public boolean teleportParticipant(Player player) {
        Location spawn =
                isShootout()
                        ? shootout.shooter().equals(player.getUniqueId())
                                ? penalties()
                                        .penaltyLayout()
                                        .shooterLocation(Bukkit.getWorld(slot.getWorldName()))
                                : shootout.keeper().equals(player.getUniqueId())
                                        ? penalties()
                                                .penaltyLayout()
                                                .keeperLocation(
                                                        Bukkit.getWorld(slot.getWorldName()))
                                        : spectatorSpawn()
                        : spawns.get(player.getUniqueId());
        if (spawn == null
                || !player.teleport(spawn)
                || player.getWorld() != spawn.getWorld()
                || player.getLocation().distanceSquared(spawn) >= 1) return false;
        plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
        player.setFallDistance(0);
        return true;
    }

    private final Set<UUID> pendingPlacement = new HashSet<>();

    void restorePlayer(Player player) {
        pendingPlacement.add(player.getUniqueId());
        if (!teleportParticipant(player)) {
            setPaused(true);
            return;
        }
        player.setGameMode(GameMode.ADVENTURE);
        player.setCollidable(!isShootout());
        kits.clear(player);
        player.setHealth(20);
        player.setFoodLevel(20);
        player.setFireTicks(0);
        if (isShootout()) {
            player.setCooldown(Material.ENDER_PEARL, 0);
            if (shootout.keeper().equals(player.getUniqueId())) {
                refreshKeeperItems(player);
                player.getInventory().setHeldItemSlot(keeperSlot);
            }
        } else givePearl(player);
        pendingPlacement.remove(player.getUniqueId());
    }

    void refreshKeeperItems(Player player) {
        String[] names = {
            MessageConfig.codeText("games.SulfurSoccer.block-left"),
            MessageConfig.codeText("games.SulfurSoccer.block-center"),
            MessageConfig.codeText("games.SulfurSoccer.block-right")
        };
        for (int slot = 0; slot < names.length; slot++) {
            boolean active = slot == keeperSlot;
            ItemStack item =
                    new ItemStack(
                            active
                                    ? Material.LIME_STAINED_GLASS_PANE
                                    : Material.GRAY_STAINED_GLASS_PANE);
            var meta = item.getItemMeta();
            if (meta != null) {
                meta.displayName(
                        net.kyori.adventure.text.Component.text(names[slot])
                                .decoration(
                                        net.kyori.adventure.text.format.TextDecoration.ITALIC,
                                        false));
                meta.lore(
                        List.of(
                                net.kyori.adventure.text.Component.text(
                                                MessageConfig.codeText(
                                                        "games.SulfurSoccer.block-controls"))
                                        .decoration(
                                                net.kyori.adventure.text.format.TextDecoration
                                                        .ITALIC,
                                                false)));
                if (active) meta.setEnchantmentGlintOverride(true);
                item.setItemMeta(meta);
            }
            player.getInventory().setItem(slot, item);
        }
    }

    private boolean outside(Location location) {
        return location == null
                || location.getWorld() == null
                || !slot.getWorldName().equals(location.getWorld().getName())
                || field == null
                || !field.contains(location.toVector());
    }

    @Override
    public void handlePlayerQuit(PlayerQuitEvent event) {
        if (!slot.notAreaPlayer(event.getPlayer()) && isPlayPhase()) {
            pendingPlacement.add(event.getPlayer().getUniqueId());
            setPaused(true);
        }
    }

    @Override
    public void handlePlayerJoin(Player player) {
        if (!slot.notAreaPlayer(player)
                && stage() != GameStageEnum.END
                && stage() != GameStageEnum.WAITING) restorePlayer(player);
    }

    @Override
    public void handlePlayerDeath(PlayerDeathEvent event) {
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setDroppedExp(0);
        Player player = event.getEntity();
        slot.scheduleParticipantRespawn(
                player,
                () -> {
                    if (isGameplayParticipant(player)
                            && stage() != GameStageEnum.END
                            && stage() != GameStageEnum.WAITING) restorePlayer(player);
                });
    }

    void removeBall() {
        if (ball != null) ball.remove();
        ball = null;
        previousBallCenter = null;
        pausedBallLocation = null;
        pausedBallVelocity = null;
    }

    private void cleanup() {
        pendingPlacement.clear();
        removeBall();
        removePearls();
        penaltyBarrier.clear();
        restoreGoalColors(Bukkit.getWorld(slot.getWorldName()), originalGoalBlocks);
        originalGoalBlocks.clear();
        pearlReadyTicks.clear();
        for (Player player : players()) {
            player.setCooldown(Material.ENDER_PEARL, 0);
            player.setCollidable(true);
        }
    }

    @Override
    protected void beforeSettlement() {
        if (stage() == GameStageEnum.WAITING || stage() == GameStageEnum.END) return;
        FinaleOutcome.record(plugin, eventId, slot.getGameTypeEnum(), champion, resolution);
        if (champion != null) {
            int points = config.games().sulfurSoccer().scoring().championTeamPoints();
            if (points > 0) slot.addPlayerPointsToAllTeamMembers(champion, points);
        }
        slot.cancelIntroduction();
        slot.cancelFinalCountdown();
        cleanup();
    }

    @Override
    public void onSettlementStarted() {
        paused = false;
        manuallyPaused = false;
        if (champion != null)
            CoreMessages.sendMessageToAllPlayers(
                    scoreText(SulfurSoccerMessages.SULFUR_SOCCER_CHAMPION)
                                    .replace("%team%", champion.getColoredName())
                            + (shootout != null
                                    ? " "
                                            + penaltyText(
                                                    SulfurSoccerMessages
                                                            .SULFUR_SOCCER_PENALTY_SCORE)
                                    : ""));
        else audience.message(SulfurSoccerMessages.SULFUR_SOCCER_STOPPED);

        super.onSettlementStarted();
    }

    @Override
    protected void publishResult() {
        audience.end(
                SulfurSoccerMessages.SULFUR_SOCCER_END_TITLE,
                champion == null
                        ? ""
                        : scoreText(SulfurSoccerMessages.SULFUR_SOCCER_CHAMPION_SUBTITLE)
                                        .replace("%team%", champion.getColoredName())
                                + (shootout != null
                                        ? " "
                                                + penaltyText(
                                                        SulfurSoccerMessages
                                                                .SULFUR_SOCCER_PENALTY_SCORE)
                                        : ""));
    }

    @Override
    protected void onClose() {
        restoreGoalColors(Bukkit.getWorld(slot.getWorldName()), originalGoalBlocks);
        originalGoalBlocks.clear();
    }

    @Override
    public void resetArena() {
        cleanup();
        match = null;
        shootout = null;
        rightPenalty = null;
        leftPenalty = null;
        champion = null;
        paused = false;
        manuallyPaused = false;
        ticks = 0;
        openingKickoff = false;
        spawns.clear();
        slot.loadPublishedMapOrDraft(World.Environment.NORMAL);
    }

    @Override
    public ChampionshipTeam getMatchWinner() {
        return champion;
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        SulfurSoccerSidebar.contribute(this, sidebar);
    }

    @Override
    public boolean inside(Location location) {
        return location != null && !outside(location);
    }
}
