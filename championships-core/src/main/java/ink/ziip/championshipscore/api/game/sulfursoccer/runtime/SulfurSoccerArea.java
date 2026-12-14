package ink.ziip.championshipscore.api.game.sulfursoccer.runtime;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.spi.FinaleGameAdapter;
import ink.ziip.championshipscore.api.game.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.api.game.sulfursoccer.geometry.SulfurSoccerGeometry;
import ink.ziip.championshipscore.api.game.sulfursoccer.geometry.SulfurSoccerPenaltyLayout;
import ink.ziip.championshipscore.api.game.sulfursoccer.mechanics.SulfurSoccerPenaltyBarrier;
import ink.ziip.championshipscore.api.game.sulfursoccer.mechanics.SulfurSoccerShootout;
import ink.ziip.championshipscore.api.game.sulfursoccer.mechanics.SulfurSoccerSpawns;
import ink.ziip.championshipscore.api.game.sulfursoccer.model.SulfurSoccerSide;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.ScheduleMessageConfig;
import ink.ziip.championshipscore.configuration.config.message.SulfurSoccerMessages;
import ink.ziip.championshipscore.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.presentation.text.CoreMessages;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import org.bukkit.*;
import org.bukkit.command.CommandSender;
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
public final class SulfurSoccerArea extends BasePairedGameInstance implements FinaleGameAdapter {
    static final int WARMUP_SECONDS = 180;
    static final int PEARL_COOLDOWN_TICKS = 160;
    private final NamespacedKey ballKey;
    private final Map<UUID, Location> spawns = new LinkedHashMap<>();
    private final Map<UUID, Integer> pearlReadyTicks = new HashMap<>();
    private final Map<UUID, EnderPearl> pearls = new HashMap<>();
    private SulfurSoccerMatch match;
    private SulfurSoccerShootout shootout;
    private SulfurSoccerPenaltyLayout rightPenalty;
    private SulfurSoccerPenaltyLayout leftPenalty;
    private final SulfurSoccerPenaltyBarrier penaltyBarrier = new SulfurSoccerPenaltyBarrier();
    private int keeperSlot = 1;
    private SulfurCube ball;
    private Vector previousBallCenter;
    private BoundingBox field;
    private BoundingBox rightGoal;
    private BoundingBox leftGoal;
    private boolean paused;
    private boolean manuallyPaused;
    private Location pausedBallLocation;
    private Vector pausedBallVelocity;
    private int ticks;
    private ChampionshipTeam champion;
    private boolean openingKickoff;
    private double pitchFloorY;
    private long pearlGeneration;

    /** Original smooth-quartz goal blocks, restored when this match leaves the field. */
    private final Map<Vector, Material> originalGoalBlocks = new LinkedHashMap<>();

    public SulfurSoccerArea(
            ChampionshipsCore plugin, SulfurSoccerConfig config, boolean firstTime, String name) {
        super(plugin, GameTypeEnum.SulfurSoccer, new SulfurSoccerHandler(plugin), config);
        ballKey = new NamespacedKey(plugin, "sulfursoccer_ball");
        getGameHandler().setArea(this);
        config.setAreaName(name);
        if (firstTime) {
            getGameHandler().register();
            transitionTo(GameStageEnum.WAITING);
        }
    }

    public void preloadMap() {
        loadPublishedMapOrDraft(World.Environment.NORMAL);
    }

    @Override
    public SulfurSoccerConfig getGameConfig() {
        return (SulfurSoccerConfig) gameConfig;
    }

    @Override
    public SulfurSoccerHandler getGameHandler() {
        return (SulfurSoccerHandler) gameHandler;
    }

    @Override
    public String getWorldName() {
        return getGameConfig().getConfiguredWorld();
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return getGameConfig().bind(getGameConfig().getSpectatorSpawnPoint());
    }

    @Override
    public int getTimer() {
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
        return shootout != null && getGameStageEnum() == GameStageEnum.PROGRESS;
    }

    public boolean isPlayPhase() {
        return getGameStageEnum() == GameStageEnum.PROGRESS
                || getGameStageEnum() == GameStageEnum.PREPARATION && isWarmingUp();
    }

    public String getStateText() {
        if (getGameStageEnum() == GameStageEnum.END)
            return state(
                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_END,
                    MessageConfig.codeText("sulfur-soccer-area.get-state-text-1"));
        if (paused)
            return state(
                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_PAUSED,
                    MessageConfig.codeText("sulfur-soccer-area.get-state-text-2"));
        if (isWarmingUp())
            return scoreText(
                    state(
                                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_WARMUP,
                                    MessageConfig.codeText("sulfur-soccer-area.get-state-text-3"))
                            .replace("%time%", warmupTime()));
        if (isShootout()) {
            String phase =
                    shootout.preparing()
                            ? MessageConfig.codeText("sulfur-soccer-area.get-state-text-6")
                            : shootout.struck()
                                    ? MessageConfig.codeText("sulfur-soccer-area.get-state-text-5")
                                    : MessageConfig.codeText("sulfur-soccer-area.get-state-text-4");
            return penaltyText(
                            state(
                                    SulfurSoccerMessages.SULFUR_SOCCER_STATE_SHOOTOUT,
                                    MessageConfig.codeText("sulfur-soccer-area.get-state-text-7")))
                    .replace("%phase%", phase);
        }
        return scoreText(
                state(
                        SulfurSoccerMessages.SULFUR_SOCCER_STATE_REGULATION,
                        MessageConfig.codeText("sulfur-soccer-area.get-state-text-8")));
    }

    private static String state(String configured, String fallback) {
        return configured == null ? fallback : configured;
    }

    /** Force a valid finalist to win when a referee must settle the finale. */
    public boolean forceChampion(ChampionshipTeam team) {
        if (team == null
                || getGameStageEnum() == GameStageEnum.WAITING
                || getGameStageEnum() == GameStageEnum.END
                || (!team.equals(rightChampionshipTeam) && !team.equals(leftChampionshipTeam)))
            return false;
        champion = team;
        endGame();
        return true;
    }

    /** Administrative controls shared by finale commands. */
    public boolean pauseMatch() {
        if (match == null || getGameStageEnum() != GameStageEnum.PROGRESS || manuallyPaused)
            return false;
        manuallyPaused = true;
        setPaused(true);
        return true;
    }

    public boolean resumeMatch() {
        if (match == null || getGameStageEnum() != GameStageEnum.PROGRESS || !manuallyPaused)
            return false;
        manuallyPaused = false;
        refreshPauseState();
        return true;
    }

    public boolean restartCurrentRound() {
        if (match == null || getGameStageEnum() != GameStageEnum.PROGRESS || isShootout())
            return false;
        prepareKickoff(true);
        return true;
    }

    @Override
    public boolean tryStartGame(ChampionshipTeam right, ChampionshipTeam left) {
        if (getGameStageEnum() != GameStageEnum.WAITING
                || !hasSupportedRoster(right)
                || !hasSupportedRoster(left)) return false;
        try {
            getGameConfig().validate();
            concreteMaterial(right.getColorName());
            concreteMaterial(left.getColorName());
            field =
                    SulfurSoccerGeometry.box(
                            getGameConfig().getAreaPos1(), getGameConfig().getAreaPos2());
            rightGoal =
                    SulfurSoccerGeometry.box(
                            getGameConfig().getRightGoalPos1(), getGameConfig().getRightGoalPos2());
            leftGoal =
                    SulfurSoccerGeometry.box(
                            getGameConfig().getLeftGoalPos1(), getGameConfig().getLeftGoalPos2());
        } catch (IllegalArgumentException failure) {
            logGame(
                    Level.WARNING,
                    MessageConfig.codeText("sulfur-soccer-area.try-start-game-1"),
                    failure.getMessage());
            return false;
        }
        return super.tryStartGame(right, left);
    }

    private static boolean hasSupportedRoster(ChampionshipTeam team) {
        // GameManager validates live attendance before admitting a finale.
        return team != null && !team.getMembers().isEmpty() && team.getMembers().size() <= 4;
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        List<Location> points = new ArrayList<>();
        points.add(getSpectatorSpawnLocation());
        points.add(getGameConfig().bind(getGameConfig().getBallSpawnPoint()));
        for (String raw : getGameConfig().getRightSpawnPoints())
            points.add(getGameConfig().bind(getGameConfig().parseSpawn(raw)));
        for (String raw : getGameConfig().getLeftSpawnPoints())
            points.add(getGameConfig().bind(getGameConfig().parseSpawn(raw)));
        Set<Long> colorChunks = new HashSet<>();
        World world = Bukkit.getWorld(getWorldName());
        // Preload the entire pitch, including keeper markers outside the player spawn chunks.
        for (int x = ((int) Math.floor(field.getMinX())) >> 4;
                x <= ((int) Math.ceil(field.getMaxX()) - 1) >> 4;
                x++)
            for (int z = ((int) Math.floor(field.getMinZ())) >> 4;
                    z <= ((int) Math.ceil(field.getMaxZ()) - 1) >> 4;
                    z++)
                points.add(
                        new Location(
                                world,
                                x * 16 + 8,
                                getGameConfig().getBallSpawnPoint().getY(),
                                z * 16 + 8));
        for (List<String> blocks :
                List.of(
                        getGameConfig().getRightTeamColorBlocks(),
                        getGameConfig().getLeftTeamColorBlocks())) {
            for (String raw : blocks) {
                Vector block = SulfurSoccerConfig.parseColorBlock(raw);
                int x = block.getBlockX() >> 4, z = block.getBlockZ() >> 4;
                if (colorChunks.add(((long) x << 32) | (z & 0xffffffffL)))
                    points.add(new Location(world, x * 16 + 8, block.getY(), z * 16 + 8));
            }
        }
        return points;
    }

    @Override
    protected void prepareArena() {
        World world = Bukkit.getWorld(getWorldName());
        SulfurSoccerSpawns.Layout layout;
        try {
            layout = SulfurSoccerSpawns.resolve(world, getGameConfig());
        } catch (IllegalArgumentException failure) {
            logGame(
                    Level.WARNING,
                    MessageConfig.codeText("sulfur-soccer-area.start-game-preparation-1"),
                    failure.getMessage());
            audience()
                    .message(
                            SulfurSoccerMessages.SULFUR_SOCCER_START_FAILED
                                    + " "
                                    + failure.getMessage());
            abortAndReset();
            return;
        }
        World stadium = Bukkit.getWorld(getWorldName());
        applyTeamColors(
                stadium,
                getGameConfig(),
                rightChampionshipTeam.getColorName(),
                leftChampionshipTeam.getColorName());
        rememberGoalColors(
                stadium, rightGoal, concreteMaterial(rightChampionshipTeam.getColorName()));
        rememberGoalColors(
                stadium, leftGoal, concreteMaterial(leftChampionshipTeam.getColorName()));
        champion = null;
        openingKickoff = true;
        pitchFloorY = layout.floorY();
        match = new SulfurSoccerMatch(getGameConfig().getGoalsToWin());
        shootout = null;
        try {
            rightPenalty =
                    SulfurSoccerPenaltyLayout.resolve(field, rightGoal, leftGoal, pitchFloorY);
            leftPenalty =
                    SulfurSoccerPenaltyLayout.resolve(field, leftGoal, rightGoal, pitchFloorY);
            validatePenaltySpace(world, rightPenalty);
            validatePenaltySpace(world, leftPenalty);
        } catch (IllegalArgumentException failure) {
            logGame(
                    Level.WARNING,
                    MessageConfig.codeText("sulfur-soccer-area.start-game-preparation-2"),
                    failure.getMessage());
            audience()
                    .message(
                            SulfurSoccerMessages.SULFUR_SOCCER_START_FAILED
                                    + " "
                                    + failure.getMessage());
            abortAndReset();
            return;
        }
        assignSpawns(rightChampionshipTeam, layout.right());
        assignSpawns(leftChampionshipTeam, layout.left());
    }

    @Override
    protected void startFormalPreparation() {
        if (isEventRun()) beginWarmup();
        else {
            announceGamePreparation(MessageConfig.codeText("sulfur-soccer-area.start-preparation"));
            prepareKickoff();
        }
    }

    private static Material concreteMaterial(String colorName) {
        Material material =
                colorName == null
                        ? null
                        : Material.getMaterial(colorName.toUpperCase(Locale.ROOT) + "_CONCRETE");
        if (material == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("sulfur-soccer-area.concrete-material-1"));
        return material;
    }

    /** Explicit accents remain owned by their side even when both teams share or swap colours. */
    static int applyTeamColors(
            World world, SulfurSoccerConfig config, String rightColor, String leftColor) {
        Material right = concreteMaterial(rightColor), left = concreteMaterial(leftColor);
        int changed = 0;
        for (SulfurSoccerSide side : SulfurSoccerSide.values()) {
            List<String> blocks =
                    side == SulfurSoccerSide.RIGHT
                            ? config.getRightTeamColorBlocks()
                            : config.getLeftTeamColorBlocks();
            Material material = side == SulfurSoccerSide.RIGHT ? right : left;
            for (String raw : blocks) {
                Vector point = SulfurSoccerConfig.parseColorBlock(raw);
                org.bukkit.block.Block block =
                        world.getBlockAt(point.getBlockX(), point.getBlockY(), point.getBlockZ());
                if (block.getType().name().endsWith("_CONCRETE") && block.getType() != material) {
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
                    MessageConfig.codeText("sulfur-soccer-area.apply-goal-colors-1"));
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
        for (UUID player : team.getMembers()) spawns.put(player, points.get(index++).clone());
    }

    private List<Player> players() {
        return getParticipantUniqueIds().stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .toList();
    }

    private void prepareKickoff() {
        prepareKickoff(false);
    }

    private void prepareKickoff(boolean showGoal) {
        match.stopPlay();
        if (getGameStageEnum() == GameStageEnum.PROGRESS) transitionTo(GameStageEnum.STOPPING);
        removeBall();
        removePearls();
        resetParticipants();
        for (Player player : players()) restorePlayer(player);
        updateScore();
        Runnable countdown =
                () ->
                        startFinalCountdown(
                                getGameConfig().getKickoffCountdown(),
                                GameMessages.GAME_SULFUR_SOCCER,
                                openingKickoff
                                        ? SulfurSoccerMessages.SULFUR_SOCCER_OPENING_TITLE
                                        : SulfurSoccerMessages.SULFUR_SOCCER_RESTART_TITLE,
                                openingKickoff ? GameMessages.GAME_START_SUBTITLE : "",
                                this::beginPlay);
        transitionTo(GameStageEnum.COUNTDOWN);
        // Regulation continues through goal celebrations and restart countdowns.
        if (!openingKickoff || isEventRun())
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
        match.startWarmup(WARMUP_SECONDS);
        paused = manuallyPaused || !everyoneOnline();
        resetParticipants();
        for (Player player : players()) restorePlayer(player);
        startPearlCooldown();
        spawnBall();
        roundTasks().repeat(GameStageEnum.PREPARATION, 1L, 1L, this::tick);
        audience().message(SulfurSoccerMessages.SULFUR_SOCCER_WARMUP_START);
        updateScore();
    }

    private void spawnBall() {
        spawnBall(getGameConfig().bind(getGameConfig().getBallSpawnPoint()));
    }

    private void spawnBall(Location spawn) {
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
                                                    getGameConfig().getAreaName());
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
                && !notAreaPlayer(player)
                && !isManagedSpectator(player)
                && player.getGameMode() == GameMode.ADVENTURE
                && !notInArea(player.getLocation());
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

    private void tick() {
        ticks++;
        if (match == null
                || getGameStageEnum() == GameStageEnum.END
                || getGameStageEnum() == GameStageEnum.WAITING) return;
        refreshPauseState();
        if (!paused && !isShootout() && match.tickRegulation()) {
            cancelFinalCountdown();
            removeBall();
            removePearls();
            if (match.winner() != null) {
                audience().message(scoreText(SulfurSoccerMessages.SULFUR_SOCCER_TIME_UP));
                finishWithWinner(match.winner());
            } else beginShootout();
            return;
        }
        if (isShootout()) {
            tickShootout();
            return;
        }
        if (!isPlayPhase() || !match.playing()) {
            if (ticks % 20 == 0) updateScore();
            return;
        }
        if (!paused && isWarmingUp() && match.tickWarmup()) {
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
        } else if (notInArea(ball.getLocation())) {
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
        removeBall();
        ChampionshipTeam scoringTeam =
                defending == SulfurSoccerSide.RIGHT ? leftChampionshipTeam : rightChampionshipTeam;
        audience()
                .message(
                        scoreText(SulfurSoccerMessages.SULFUR_SOCCER_GOAL)
                                .replace("%team%", scoringTeam.getColoredName()));
        audience()
                .title(
                        SulfurSoccerMessages.SULFUR_SOCCER_GOAL_TITLE,
                        scoreText(SulfurSoccerMessages.SULFUR_SOCCER_GOAL_SUBTITLE)
                                .replace("%team%", scoringTeam.getColoredName()));
        audience().participantSound(Sound.ENTITY_PLAYER_LEVELUP, 1F, 1F);
        if (match.winner() != null) {
            finishWithWinner(match.winner());
        } else {
            prepareKickoff(true);
        }
    }

    private void resetLostBall() {
        if (isWarmingUp()) spawnBall();
        else {
            audience().message(SulfurSoccerMessages.SULFUR_SOCCER_BALL_RESET);
            prepareKickoff();
        }
    }

    private boolean everyoneOnline() {
        // Keep the reconnect pause behavior after a successful start.
        return rightChampionshipTeam != null
                && leftChampionshipTeam != null
                && rightChampionshipTeam.getOnlinePlayers().size()
                        == rightChampionshipTeam.getMembers().size()
                && leftChampionshipTeam.getOnlinePlayers().size()
                        == leftChampionshipTeam.getMembers().size();
    }

    private void finishWithWinner(SulfurSoccerSide winner) {
        champion = winner == SulfurSoccerSide.RIGHT ? rightChampionshipTeam : leftChampionshipTeam;
        endGame();
    }

    private static void validatePenaltySpace(World world, SulfurSoccerPenaltyLayout layout) {
        for (Vector point : List.of(layout.ball(), layout.shooter(), layout.keeper())) {
            for (int y = point.getBlockY(); y <= point.getBlockY() + 1; y++)
                if (!world.getBlockAt(point.getBlockX(), y, point.getBlockZ()).isPassable())
                    throw new IllegalArgumentException(
                            MessageConfig.codeText("sulfur-soccer-area.validate-penalty-space-1"));
        }
        for (int slot = 0; slot < 3; slot++)
            for (Vector point : layout.paneBlocks(slot))
                if (!world.getBlockAt(point.getBlockX(), point.getBlockY(), point.getBlockZ())
                        .getType()
                        .isAir())
                    throw new IllegalArgumentException(
                            MessageConfig.codeText("sulfur-soccer-area.validate-penalty-space-2"));
    }

    private SulfurSoccerPenaltyLayout penaltyLayout() {
        return shootout.shootingSide() == SulfurSoccerSide.RIGHT ? leftPenalty : rightPenalty;
    }

    private void beginShootout() {
        // The spawn map preserves the official player order, including the fourth keeper spawn.
        List<UUID> right =
                spawns.keySet().stream()
                        .filter(rightChampionshipTeam.getMembers()::contains)
                        .toList();
        List<UUID> left =
                spawns.keySet().stream()
                        .filter(leftChampionshipTeam.getMembers()::contains)
                        .toList();
        shootout = new SulfurSoccerShootout(right, left);
        if (getGameStageEnum() != GameStageEnum.PROGRESS) {
            transitionTo(GameStageEnum.PROGRESS);
            eachGameTick(1L, this::tick);
        }
        audience().message(scoreText(SulfurSoccerMessages.SULFUR_SOCCER_SHOOTOUT_START));
        preparePenalty();
    }

    private void preparePenalty() {
        removeBall();
        penaltyBarrier.clear();
        keeperSlot = 1;
        for (Player player : players()) restorePlayer(player);
        SulfurSoccerPenaltyLayout layout = penaltyLayout();
        penaltyBarrier.select(Bukkit.getWorld(getWorldName()), layout, keeperSlot);
        spawnBall(layout.ball().toLocation(Bukkit.getWorld(getWorldName())));
        // An unstruck cube stays still throughout preparation and aiming.
        ball.setGravity(false);
        audience().message(penaltyText(SulfurSoccerMessages.SULFUR_SOCCER_PENALTY_TURN));
        Player shooter = Bukkit.getPlayer(shootout.shooter());
        if (shooter != null && shooter.isOnline()) {
            shooter.sendTitle(
                    ink.ziip.championshipscore.platform.bukkit.text.LegacyText.translateColorCodes(
                            MessageConfig.codeText("ux-p2.soccer-shooter-title")),
                    ink.ziip.championshipscore.platform.bukkit.text.LegacyText.translateColorCodes(
                            MessageConfig.codeText("ux-p2.soccer-shooter-sub")),
                    0,
                    40,
                    10);
        }
        Player keeper = Bukkit.getPlayer(shootout.keeper());
        if (keeper != null && keeper.isOnline()) {
            keeper.sendTitle(
                    ink.ziip.championshipscore.platform.bukkit.text.LegacyText.translateColorCodes(
                            MessageConfig.codeText("ux-p2.soccer-keeper-title")),
                    ink.ziip.championshipscore.platform.bukkit.text.LegacyText.translateColorCodes(
                            MessageConfig.codeText("ux-p2.soccer-keeper-sub")),
                    0,
                    40,
                    10);
        }
        updateScore();
    }

    private void tickShootout() {
        if (paused) {
            holdPausedBall();
            return;
        }
        if (ball == null || !ball.isValid() || ball.isDead()) {
            finishPenalty(false);
            return;
        }
        if (!shootout.struck()) {
            ball.teleport(penaltyLayout().ball().toLocation(ball.getWorld()));
            ball.setVelocity(new Vector());
            previousBallCenter = ball.getBoundingBox().getCenter();
        } else {
            ball.setGravity(true);
            BoundingBox bounds = ball.getBoundingBox();
            Vector center = bounds.getCenter();
            BoundingBox target =
                    shootout.shootingSide() == SulfurSoccerSide.RIGHT ? leftGoal : rightGoal;
            double goalEntry = SulfurSoccerGeometry.entry(target, previousBallCenter, center);
            double blockEntry = penaltyBarrier.entry(previousBallCenter, center, bounds);
            previousBallCenter = center;
            if (Double.isFinite(blockEntry) && blockEntry <= goalEntry) {
                finishPenalty(false);
                return;
            }
            if (Double.isFinite(goalEntry)) {
                finishPenalty(true);
                return;
            }
            if (notInArea(ball.getLocation())) {
                finishPenalty(false);
                return;
            }
        }
        boolean wasPreparing = shootout.preparing();
        if (shootout.tick()) finishPenalty(false);
        else {
            if (wasPreparing && !shootout.preparing()) {
                audience().participantSound(Sound.BLOCK_NOTE_BLOCK_PLING, 0.85F, 1.5F);
                Player shooter = Bukkit.getPlayer(shootout.shooter());
                if (shooter != null && shooter.isOnline()) {
                    CoreMessages.sendActionBar(
                            shooter, MessageConfig.codeText("ux-p2.soccer-aim-open"));
                }
                updateScore();
            } else if (ticks % 20 == 0) updateScore();
        }
    }

    private void finishPenalty(boolean scored) {
        String result =
                penaltyText(
                        scored
                                ? SulfurSoccerMessages.SULFUR_SOCCER_PENALTY_GOAL
                                : SulfurSoccerMessages.SULFUR_SOCCER_PENALTY_MISS);
        shootout.finishAttempt(scored);
        audience().message(result);
        audience().message(penaltyText(SulfurSoccerMessages.SULFUR_SOCCER_PENALTY_SCORE));
        audience()
                .title(
                        MessageConfig.codeText(
                                scored
                                        ? "objective.penalty-goal-title"
                                        : "objective.penalty-miss-title"),
                        "");
        audience()
                .participantSound(
                        scored ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS,
                        0.9F,
                        scored ? 1.25F : 0.75F);
        if (ball != null && ball.isValid() && ball.getWorld() != null) {
            ball.getWorld()
                    .spawnParticle(
                            scored ? Particle.FIREWORK : Particle.SMOKE,
                            ball.getLocation().add(0, 0.5, 0),
                            scored ? 30 : 18,
                            0.5,
                            0.5,
                            0.5,
                            scored ? 0.12 : 0.04);
        }
        if (shootout.winner() != null) finishWithWinner(shootout.winner());
        else preparePenalty();
    }

    public boolean selectPenaltyDirection(Player player, int slot) {
        if (!isShootout()
                || shootout.winner() != null
                || paused
                || slot < 0
                || slot > 2
                || !shootout.keeper().equals(player.getUniqueId())) return false;
        if (keeperSlot != slot) {
            keeperSlot = slot;
            penaltyBarrier.select(Bukkit.getWorld(getWorldName()), penaltyLayout(), slot);
            refreshKeeperItems(player);
            player.playSound(
                    player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7F, 0.9F + slot * 0.15F);
        }
        return true;
    }

    public boolean isShootoutPreparingShooter(Player player) {
        return isShootout()
                && !paused
                && shootout.preparing()
                && shootout.shooter().equals(player.getUniqueId());
    }

    public Location penaltyMoveDestination(Player player, Location from, Location to) {
        if (!isShootout()) return to;
        Location anchor;
        SulfurSoccerPenaltyLayout layout = penaltyLayout();
        if (shootout.shooter().equals(player.getUniqueId())) {
            if (to.getWorld() != null
                    && getWorldName().equals(to.getWorld().getName())
                    && layout.allowsShooter(to)) return to;
            anchor = from.clone();
        } else {
            anchor =
                    shootout.keeper().equals(player.getUniqueId())
                            ? layout.keeperLocation(Bukkit.getWorld(getWorldName()))
                            : getSpectatorSpawnLocation();
        }
        anchor.setYaw(to.getYaw());
        anchor.setPitch(to.getPitch());
        return anchor;
    }

    private void holdPausedBall() {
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
        setPaused(manuallyPaused || !everyoneOnline());
    }

    private void setPaused(boolean value) {
        if (paused == value) return;
        paused = value;
        if (paused) {
            freezeBall();
            removePearls();
        } else if (ball != null && pausedBallVelocity != null) {
            ball.setGravity(!isShootout() || shootout.struck());
            ball.setVelocity(pausedBallVelocity);
            previousBallCenter = ball.getBoundingBox().getCenter();
        }
        audience()
                .message(
                        paused
                                ? SulfurSoccerMessages.SULFUR_SOCCER_PAUSED
                                : SulfurSoccerMessages.SULFUR_SOCCER_RESUMED);
        updateScore();
    }

    private String scoreText(String message) {
        return message.replace(
                        "%right%",
                        rightChampionshipTeam == null
                                ? "-"
                                : rightChampionshipTeam.getColoredName())
                .replace(
                        "%left%",
                        leftChampionshipTeam == null ? "-" : leftChampionshipTeam.getColoredName())
                .replace("%right_goals%", String.valueOf(getRightGoals()))
                .replace("%left_goals%", String.valueOf(getLeftGoals()))
                .replace("%time%", regulationTime())
                .replace("%target%", String.valueOf(getGameConfig().getGoalsToWin()));
    }

    private String penaltyText(String message) {
        Player shooter = Bukkit.getPlayer(shootout.shooter()),
                keeper = Bukkit.getPlayer(shootout.keeper());
        return scoreText(message)
                .replace("%round%", String.valueOf(shootout.round()))
                .replace("%shooter%", shooter == null ? "-" : shooter.getName())
                .replace("%keeper%", keeper == null ? "-" : keeper.getName())
                .replace(
                        "%right_penalties%", String.valueOf(shootout.goals(SulfurSoccerSide.RIGHT)))
                .replace("%left_penalties%", String.valueOf(shootout.goals(SulfurSoccerSide.LEFT)))
                .replace("%seconds%", String.valueOf(shootout.secondsRemaining()));
    }

    private void updateScore() {
        if (isShootout() && !paused) {
            String bar =
                    penaltyText(SulfurSoccerMessages.SULFUR_SOCCER_PENALTY_SCORE)
                            + MessageConfig.codeText("sulfur-soccer-area.penalty-separator")
                            + getStateText();
            audience().actionBar(bar);
            if (Bukkit.getServer() != null) {
                timerBar.show(
                        bar,
                        Math.max(0, shootout.secondsRemaining()),
                        shootout.phaseDurationSeconds());
            }
            return;
        }
        String text =
                paused
                        ? (!everyoneOnline()
                                ? MessageConfig.codeText("ux-p2.soccer-paused-offline")
                                : manuallyPaused
                                        ? MessageConfig.codeText("ux-p2.soccer-paused-referee")
                                        : SulfurSoccerMessages.SULFUR_SOCCER_PAUSED)
                        : isWarmingUp()
                                ? SulfurSoccerMessages.SULFUR_SOCCER_WARMUP_TIME.replace(
                                        "%time%", warmupTime())
                                : SulfurSoccerMessages.SULFUR_SOCCER_SCORE;
        String rendered = scoreText(text);
        audience().actionBar(rendered);
        if (Bukkit.getServer() == null) return;
        if (isWarmingUp()) {
            timerBar.show(
                    MessageConfig.codeText(
                            "sulfur-soccer-area.warmup-bossbar",
                            gameTypeEnum.toString(),
                            getStateText()),
                    Math.max(0, match.warmupSeconds()),
                    WARMUP_SECONDS);
        } else if (getGameStageEnum() == GameStageEnum.PROGRESS) {
            timerBar.show(
                    rendered,
                    Math.max(0, match.regulationSeconds()),
                    SulfurSoccerMatch.REGULATION_SECONDS);
        }
    }

    private String warmupTime() {
        int seconds = match.warmupSeconds();
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private String regulationTime() {
        int seconds =
                match == null ? SulfurSoccerMatch.REGULATION_SECONDS : match.regulationSeconds();
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    public boolean canUsePearl(Player player) {
        return !isShootout() && canKick(player) && pearlCooldown(player.getUniqueId()) == 0;
    }

    void startPearlCooldown() {
        for (UUID player : getParticipantUniqueIds())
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
        long game = captureGameGeneration();
        roundTasks()
                .later(
                        getGameStageEnum(),
                        1L,
                        () -> {
                            if (generation == pearlGeneration
                                    && isPlayPhase()
                                    && !isShootout()
                                    && isCurrentParticipantConnection(game, player)
                                    && isGameplayParticipant(player)) givePearl(player);
                        });
    }

    public boolean validPearlDestination(Location destination) {
        return !notInArea(destination)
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
                                    MessageConfig.codeText("ux-p2.soccer-pearl-name"))
                            .decoration(
                                    net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
            meta.lore(
                    List.of(
                            ink.ziip.championshipscore.platform.bukkit.text.LegacyText.component(
                                            MessageConfig.codeText("ux-p2.soccer-pearl-lore"))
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

    public void teleportParticipant(Player player) {
        Location spawn =
                isShootout()
                        ? shootout.shooter().equals(player.getUniqueId())
                                ? penaltyLayout().shooterLocation(Bukkit.getWorld(getWorldName()))
                                : shootout.keeper().equals(player.getUniqueId())
                                        ? penaltyLayout()
                                                .keeperLocation(Bukkit.getWorld(getWorldName()))
                                        : getSpectatorSpawnLocation()
                        : spawns.get(player.getUniqueId());
        if (spawn != null) player.teleport(spawn);
        plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
        player.setFallDistance(0);
    }

    private void restorePlayer(Player player) {
        player.setGameMode(GameMode.ADVENTURE);
        player.setCollidable(!isShootout());
        player.getInventory().clear();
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
        teleportParticipant(player);
    }

    private void refreshKeeperItems(Player player) {
        String[] names = {
            MessageConfig.codeText("sulfur-soccer-area.restore-player-1"),
            MessageConfig.codeText("sulfur-soccer-area.restore-player-2"),
            MessageConfig.codeText("sulfur-soccer-area.restore-player-3")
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
                                                        "sulfur-soccer-area.restore-player-4"))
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

    @Override
    public boolean notInArea(Location location) {
        return location == null
                || location.getWorld() == null
                || !getWorldName().equals(location.getWorld().getName())
                || field == null
                || !field.contains(location.toVector());
    }

    @Override
    public void handlePlayerQuit(PlayerQuitEvent event) {
        if (!notAreaPlayer(event.getPlayer()) && isPlayPhase()) setPaused(true);
    }

    @Override
    public void handlePlayerJoin(Player player) {
        if (!notAreaPlayer(player)
                && getGameStageEnum() != GameStageEnum.END
                && getGameStageEnum() != GameStageEnum.WAITING) restorePlayer(player);
    }

    @Override
    public void handlePlayerDeath(PlayerDeathEvent event) {
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setDroppedExp(0);
        Player player = event.getEntity();
        scheduleParticipantRespawn(
                player,
                () -> {
                    if (isGameplayParticipant(player)
                            && getGameStageEnum() != GameStageEnum.END
                            && getGameStageEnum() != GameStageEnum.WAITING) restorePlayer(player);
                });
    }

    private void removeBall() {
        if (ball != null) ball.remove();
        ball = null;
        previousBallCenter = null;
        pausedBallLocation = null;
        pausedBallVelocity = null;
    }

    private void cleanup() {
        removeBall();
        removePearls();
        penaltyBarrier.clear();
        restoreGoalColors(Bukkit.getWorld(getWorldName()), originalGoalBlocks);
        originalGoalBlocks.clear();
        pearlReadyTicks.clear();
        for (Player player : players()) {
            player.setCooldown(Material.ENDER_PEARL, 0);
            player.setCollidable(true);
        }
    }

    @Override
    public void endGame() {
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;
        cancelIntroduction();
        cancelFinalCountdown();
        cleanup();
        beginPostGameSettlement();
        paused = false;
        manuallyPaused = false;
        if (isSettlementAllowed()) {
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
            else audience().message(SulfurSoccerMessages.SULFUR_SOCCER_STOPPED);
        }

        setParticipantMode(GameMode.ADVENTURE);
        resetParticipants();

        finishGameSettlement(
                () -> {
                    announceGameEnd(
                            SulfurSoccerMessages.SULFUR_SOCCER_END_TITLE,
                            champion == null
                                    ? ""
                                    : scoreText(
                                                            SulfurSoccerMessages
                                                                    .SULFUR_SOCCER_CHAMPION_SUBTITLE)
                                                    .replace("%team%", champion.getColoredName())
                                            + (shootout != null
                                                    ? " "
                                                            + penaltyText(
                                                                    SulfurSoccerMessages
                                                                            .SULFUR_SOCCER_PENALTY_SCORE)
                                                    : ""));
                });
    }

    @Override
    public void resetArea() {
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
        preloadMap();
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        sidebar.matchup(getRightChampionshipTeam(), getLeftChampionshipTeam());
        sidebar.put("sulfursoccer.right-goals", Integer.toString(getRightGoals()));
        sidebar.put("sulfursoccer.left-goals", Integer.toString(getLeftGoals()));
        sidebar.put("sulfursoccer.target", Integer.toString(getGameConfig().getGoalsToWin()));
        sidebar.put("sulfursoccer.state", getStateText());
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
        CoreMessages.sendAdminSuccess(
                requester,
                MessageTemplate.render(
                        SulfurSoccerMessages.SULFUR_SOCCER_SCHEDULED,
                        Map.of(
                                "%right%",
                                right.getColoredName(),
                                "%left%",
                                left.getColoredName(),
                                "%map%",
                                area)));
        CoreMessages.sendMessageToAllPlayers(
                MessageTemplate.render(
                        SulfurSoccerMessages.SULFUR_SOCCER_FINALISTS,
                        Map.of(
                                "%right%",
                                right.getColoredName(), "%left%", left.getColoredName())));
    }

    @Override
    public List<String> finaleIntroduction() {
        return ScheduleMessageConfig.SULFUR_SOCCER;
    }

    @Override
    public List<String> finaleRules() {
        return ScheduleMessageConfig.SULFUR_SOCCER_POINTS;
    }

    @Override
    public String finaleStartFailure(boolean forced) {
        return SulfurSoccerMessages.SULFUR_SOCCER_START_FAILED;
    }
}
