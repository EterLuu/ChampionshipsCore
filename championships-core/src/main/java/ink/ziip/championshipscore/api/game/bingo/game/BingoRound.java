package ink.ziip.championshipscore.api.game.bingo.game;

import ink.ziip.championshipscore.api.game.bingo.card.BingoCard;
import ink.ziip.championshipscore.api.game.bingo.card.CardSize;
import ink.ziip.championshipscore.api.game.bingo.config.BingoCardMenuConfig;
import ink.ziip.championshipscore.api.game.bingo.task.AdvancementTask;
import ink.ziip.championshipscore.api.game.bingo.task.AllOfTask;
import ink.ziip.championshipscore.api.game.bingo.task.CardDisplayInfo;
import ink.ziip.championshipscore.api.game.bingo.task.EventProgressTracker;
import ink.ziip.championshipscore.api.game.bingo.task.EventSubject;
import ink.ziip.championshipscore.api.game.bingo.task.EventTask;
import ink.ziip.championshipscore.api.game.bingo.task.EventTrigger;
import ink.ziip.championshipscore.api.game.bingo.task.GameTask;
import ink.ziip.championshipscore.api.game.bingo.task.ItemTask;
import ink.ziip.championshipscore.api.game.bingo.task.OneOfTask;
import ink.ziip.championshipscore.api.game.bingo.task.PotionTask;
import ink.ziip.championshipscore.api.game.bingo.task.StatisticCategories;
import ink.ziip.championshipscore.api.game.bingo.task.StatisticCategory;
import ink.ziip.championshipscore.api.game.bingo.task.StatisticHandle;
import ink.ziip.championshipscore.api.game.bingo.task.StatisticTask;
import ink.ziip.championshipscore.api.game.bingo.task.TaskData;
import ink.ziip.championshipscore.api.game.bingo.task.TaskDisplayMode;
import ink.ziip.championshipscore.api.game.bingo.task.TaskGenerator;
import ink.ziip.championshipscore.api.game.bingo.util.BingoTeamAdapter;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.bingo.engine.BingoBoard;
import ink.ziip.championshipscore.bingo.engine.BingoScoringEngine;
import ink.ziip.championshipscore.bingo.engine.PlayerAward;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoAdvancementBaselines;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoBlockActions;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoEventObjectiveEvaluator;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoEventObjectiveRule;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoItemCounts;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.gui.BingoTaskItems;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.BingoScoringRules;
import ink.ziip.championshipscore.protocol.BingoVariantRules;
import ink.ziip.championshipscore.protocol.TeamSnapshot;

import net.kyori.adventure.text.Component;

import org.bukkit.advancement.Advancement;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * One active bingo round: a generated task layout shared by every team, each tracked on the shared
 * {@link BingoCard} via per-team completion records on each {@link GameTask}. The shared scoring
 * engine owns accepted claims, totals and win detection; card records project those decisions for
 * rendering. Participant membership and individual awards are frozen for the round.
 *
 * <p>Variant rules control cell locking, chain adjacency, cooperative claims and differential
 * layouts. Win/timeout resolution belongs to the arena coordinator.
 */
public final class BingoRound {
    private final CardSize size;
    private final long seed;
    private final BingoBoard board;
    private LayoutProgress layoutProgress = new LayoutProgress();
    private final BingoVariantRules variant;
    private final boolean locksTasks;

    private final CardDisplayInfo displayInfo;
    private final List<GameTask> layout;
    private final BingoCard card;
    private final Map<ChampionshipTeam, BingoCard> differentialTeamCards;
    private final Map<UUID, BingoCard> differentialPlayerCards;
    private final UUID scoringId = UUID.randomUUID();
    private final Map<ChampionshipTeam, Integer> scoringTeamIds = new HashMap<>();
    private final Map<Integer, ChampionshipTeam> scoringTeams;
    private final BingoScoringEngine scoring;

    private final Function<TaskGenerator.GeneratorSettings, List<GameTask>> taskGenerator;
    private final List<ChampionshipTeam> teams;
    private final TaskGenerator.GeneratorSettings generation;

    /** The live card-map item per team, kept so it can be re-issued when a player loses theirs. */
    private final Map<ChampionshipTeam, ItemStack> teamMapItems = new HashMap<>();

    private final Map<UUID, ItemStack> playerMapItems = new HashMap<>();

    public static final class LayoutProgress {
        private final Map<UUID, Map<StatisticHandle, Integer>> statBaselines = new HashMap<>();
        private final BingoRidingTravel ridingTravel = new BingoRidingTravel();
        private final BingoBlockActions blocks = new BingoBlockActions();

        public BingoBlockActions blocks() {
            return blocks;
        }
    }

    /** Per-round state for cumulative/distinct EventTask objectives. */
    private final BingoAdvancementBaselines advancements = new BingoAdvancementBaselines();

    private final EventProgressTracker eventTracker = new EventProgressTracker();

    /**
     * Set once when the round ends so the renderer can paint the win-state overlay; null while
     * running.
     */

    /** One accepted completion with frozen individual awards from the shared scoring engine. */
    public record CompletionResult(
            GameTask task,
            ChampionshipTeam team,
            int cellDelta,
            int lineDelta,
            List<PlayerAward> awards,
            long observedGameTick,
            BingoBoard.End end) {
        public CompletionResult {
            awards = List.copyOf(awards);
        }
    }

    BingoRound(
            TaskGenerator.GeneratorSettings generation,
            List<ChampionshipTeam> teams,
            int[] itemPoints,
            int lineBonus,
            int lineBonusMajorCount,
            int lineBonusMinor,
            BingoVariantRules variant,
            Function<TaskGenerator.GeneratorSettings, List<GameTask>> taskGenerator) {
        this.taskGenerator = java.util.Objects.requireNonNull(taskGenerator);
        this.generation = generation;
        this.size = generation.size();
        this.seed = generation.seed();
        this.variant = variant == null ? BingoVariantRules.FIXED_POINTS : variant;
        this.locksTasks = this.variant.mode().locksCells();
        this.displayInfo =
                new CardDisplayInfo(
                        size,
                        TaskDisplayMode.UNIQUE_TASK_ITEMS,
                        TaskDisplayMode.UNIQUE_TASK_ITEMS,
                        false,
                        locksTasks);
        this.layout =
                this.variant.remix() == BingoRemix.SPEEDRUN
                        ? speedrunLayout(seed)
                        : taskGenerator.apply(generation);
        if (layout.size() != size.fullCardSize)
            throw new IllegalArgumentException("Generated layout does not match the card size");
        this.teams = List.copyOf(teams);
        var snapshots = new ArrayList<TeamSnapshot>();
        var participants = new HashMap<UUID, Integer>();
        scoringTeams = BingoTeamAdapter.byScoringId(this.teams);
        for (int index = 0; index < this.teams.size(); index++) {
            ChampionshipTeam team = this.teams.get(index);
            int id = BingoTeamAdapter.scoringId(team, index);
            if (scoringTeamIds.putIfAbsent(team, id) != null)
                throw new IllegalArgumentException("Duplicate round team: " + team.getName());
            snapshots.add(
                    new TeamSnapshot(
                            id,
                            team.getName(),
                            team.getColorName(),
                            BingoTeamAdapter.color(team).asHexString(),
                            List.copyOf(team.getMembers())));
            for (UUID member : team.getMembers())
                if (participants.putIfAbsent(member, id) != null)
                    throw new IllegalArgumentException(
                            "Player belongs to multiple round teams: " + member);
        }
        scoring =
                new BingoScoringEngine(
                        scoringId,
                        1,
                        new BingoScoringRules(
                                size.size,
                                java.util.Arrays.stream(itemPoints).boxed().toList(),
                                lineBonus,
                                lineBonusMajorCount,
                                lineBonusMinor,
                                this.variant),
                        snapshots,
                        participants);
        this.card = copyLayout();
        if (this.variant.remix() == BingoRemix.DIFFERENTIAL) {
            this.differentialTeamCards = new HashMap<>();
            for (int index = 0; index < this.teams.size(); index++) {
                ChampionshipTeam team = this.teams.get(index);
                this.differentialTeamCards.put(
                        team, index == 0 ? card : differentialCard(derivedSeed(index)));
            }
            this.differentialPlayerCards = new HashMap<>();
            for (var team : this.teams)
                for (UUID member : team.getMembers()) {
                    long key =
                            member.getMostSignificantBits()
                                    ^ Long.rotateLeft(member.getLeastSignificantBits(), 23);
                    differentialPlayerCards.put(member, differentialCard(derivedSeed(key)));
                }
        } else {
            this.differentialTeamCards = Map.of();
            this.differentialPlayerCards = Map.of();
        }
        board = scoring.liveBoard(seed, id -> id);
        for (int cell : board.hidden()) card.getTasks().get(cell).setHidden(true);
    }

    private BingoCard copyLayout() {
        List<GameTask> copy = new ArrayList<>(layout.size());
        for (GameTask task : layout) {
            copy.add(task.copy());
        }
        return new BingoCard(size, copy);
    }

    private long derivedSeed(long key) {
        return new java.util.SplittableRandom(seed ^ key).nextLong(1, Long.MAX_VALUE);
    }

    /** The same batch can be regenerated independently for a local round or frozen for a worker. */
    public List<GameTask> variationBatch(int index) {
        if (index < 0 || variant.remix() != BingoRemix.VARIATION)
            throw new IllegalArgumentException("Unexpected variation batch " + index);
        return taskGenerator.apply(generation.withSeed(derivedSeed(index + 1L)));
    }

    private BingoCard differentialCard(long generatedSeed) {
        var objectives = taskGenerator.apply(generation.withSeed(generatedSeed));
        if (objectives.size() != size.fullCardSize)
            throw new IllegalArgumentException("Incomplete differential card");
        var cells = new ArrayList<GameTask>(objectives.size());
        for (int i = 0; i < objectives.size(); i++)
            cells.add(card.getTasks().get(i).withObjective(objectives.get(i).data));
        return new BingoCard(size, cells);
    }

    private BingoCard cardOf(ChampionshipTeam team) {
        return differentialTeamCards.getOrDefault(team, card);
    }

    private BingoCard contentCardOf(UUID playerId, ChampionshipTeam team) {
        return differentialPlayerCards.getOrDefault(playerId, cardOf(team));
    }

    public boolean isDifferential() {
        return variant.remix() == BingoRemix.DIFFERENTIAL;
    }

    private static List<GameTask> speedrunLayout(long seed) {
        TaskData[] cells = new TaskData[9];
        cells[4] = advancement("end/dragon_egg");
        List<TaskData> edges =
                new ArrayList<>(
                        List.of(
                                advancement("story/enter_the_end"),
                                advancement("story/follow_ender_eye"),
                                advancement("end/kill_dragon"),
                                advancement("end/enter_end_gateway")));
        List<TaskData> corners =
                new ArrayList<>(
                        List.of(
                                advancement("story/enter_the_nether"),
                                advancement("nether/obtain_blaze_rod"),
                                advancement("nether/find_fortress"),
                                advancement("end/dragon_breath")));
        var random = new java.util.Random(seed);
        java.util.Collections.shuffle(edges, random);
        java.util.Collections.shuffle(corners, random);
        int[] edgeIndexes = {1, 3, 5, 7};
        int[] cornerIndexes = {0, 2, 6, 8};
        for (int index = 0; index < 4; index++) {
            cells[edgeIndexes[index]] = edges.get(index);
            cells[cornerIndexes[index]] = corners.get(index);
        }
        return java.util.Arrays.stream(cells).map(GameTask::new).toList();
    }

    private static TaskData advancement(String path) {
        var advancement =
                org.bukkit.Bukkit.getAdvancement(org.bukkit.NamespacedKey.minecraft(path));
        var dimension =
                path.startsWith("nether/")
                        ? ink.ziip.championshipscore.api.game.bingo.task.pool.Dimension.NETHER
                        : path.startsWith("end/")
                                ? ink.ziip.championshipscore.api.game.bingo.task.pool.Dimension
                                        .THE_END
                                : ink.ziip.championshipscore.api.game.bingo.task.pool.Dimension
                                        .OVERWORLD;
        return new AdvancementTask(advancement, dimension);
    }

    public int[] parallaxDisplayOrder(ChampionshipTeam team) {
        return board.displayOrder(scoringTeamId(team));
    }

    public ChampionshipTeam finish() {
        board.finish();
        return winner();
    }

    public long displayRevision() {
        return board.displayRevision();
    }

    public boolean finished() {
        return board.finished();
    }

    public boolean wonByLines() {
        return board.wonByLines();
    }

    public CardSize size() {
        return size;
    }

    public BingoVariantRules variant() {
        return variant;
    }

    public CardDisplayInfo displayInfo() {
        return displayInfo;
    }

    /** The distinct task data on the card. */
    public List<GameTask> layout() {
        return layout;
    }

    public Optional<BingoCard> cardFor(ChampionshipTeam team) {
        return Optional.of(cardOf(team));
    }

    public Optional<BingoCard> cardForPlayer(UUID playerId, ChampionshipTeam team) {
        return Optional.of(contentCardOf(playerId, team));
    }

    public BingoCard card() {
        return card;
    }

    public void setMapItem(ChampionshipTeam team, ItemStack item) {
        teamMapItems.put(team, item);
    }

    public Optional<ItemStack> mapItem(ChampionshipTeam team) {
        return Optional.ofNullable(teamMapItems.get(team));
    }

    public void setPlayerMapItem(UUID playerId, ItemStack item) {
        playerMapItems.put(playerId, item);
    }

    public Optional<ItemStack> mapItem(UUID playerId, ChampionshipTeam team) {
        return isDifferential() ? Optional.ofNullable(playerMapItems.get(playerId)) : mapItem(team);
    }

    public int countCompletedLines(ChampionshipTeam team) {
        return scoring.completedLines(scoringTeamId(team));
    }

    /** Grid indices of cells the team has completed on the shared card. */
    public int[] completedIndices(ChampionshipTeam team) {
        return scoring.completedIndices(scoringTeamId(team));
    }

    public int completedCount(ChampionshipTeam team) {
        return scoring.completedCount(scoringTeamId(team));
    }

    public int countFirstCompletions(ChampionshipTeam team) {
        return scoring.firstClaimCount(scoringTeamId(team));
    }

    /** The playable teams competing this round. */
    public List<ChampionshipTeam> teams() {
        return teams;
    }

    public EventProgressTracker eventTracker() {
        return eventTracker;
    }

    /** Records riding movement for a participant in centimetres. */
    public void recordRidingMovement(
            Player player,
            org.bukkit.Statistic statistic,
            double centimeters,
            BingoRidingTravel.Source source) {
        if (player == null || !Double.isFinite(centimeters) || centimeters <= 0.0D) return;
        layoutProgress.ridingTravel.record(player.getUniqueId(), statistic, centimeters, source);
    }

    /** True once every cell on the board has been claimed by at least one team. */
    public boolean boardFullyClaimed() {
        return scoring.boardFullyClaimed();
    }

    public long lastCompletionTick(ChampionshipTeam team) {
        return scoring.lastCompletionTick(scoringTeamId(team));
    }

    public int score(ChampionshipTeam team) {
        return scoring.score(scoringTeamId(team));
    }

    public List<ChampionshipTeam> rankedTeams() {
        return scoring.result().rankedTeamIds().stream().map(scoringTeams::get).toList();
    }

    public ChampionshipTeam winner() {
        var id = scoring.result().winnerTeamId();
        return id == null ? null : scoringTeams.get(id);
    }

    private int scoringTeamId(ChampionshipTeam team) {
        return scoringTeamIds.getOrDefault(team, -1);
    }

    // ── round-start setup ────────────────────────────────────────────────────────────────────

    /** A reconnect preserves current progress. A replacement layout resets only new target keys. */
    public void ensureLayoutBaselines(Player player) {
        UUID id = player.getUniqueId();
        if (layoutProgress.statBaselines.containsKey(id)) return;
        var tasks = differentialPlayerCards.getOrDefault(id, card).getTasks();
        var baselines = new HashMap<StatisticHandle, Integer>();
        var targets = new ArrayList<Advancement>();
        for (GameTask task : tasks) {
            if (task.data instanceof StatisticTask statistic) {
                baselines.computeIfAbsent(statistic.statistic(), h -> readStatistic(player, h));
            } else if (task.data instanceof AdvancementTask advancement
                    && advancement.advancement() != null) {
                targets.add(advancement.advancement());
            }
        }
        advancements.prepare(player, targets);
        layoutProgress.statBaselines.put(id, baselines);
    }

    public static int readStatistic(Player player, StatisticHandle h) {
        try {
            if (h.hasMaterial()) {
                int base = player.getStatistic(h.statisticType(), h.itemType());
                if (h.statisticType() == org.bukkit.Statistic.MINE_BLOCK) {
                    org.bukkit.Material variant = oreVariant(h.itemType());
                    if (variant != null) {
                        try {
                            base += player.getStatistic(h.statisticType(), variant);
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                }
                return base;
            }
            if (h.hasEntity()) return player.getStatistic(h.statisticType(), h.entityType());
            return player.getStatistic(h.statisticType());
        } catch (IllegalArgumentException ex) {
            return 0;
        }
    }

    /** Deepslate↔shallow ore counterpart, or null. */
    private static org.bukkit.Material oreVariant(org.bukkit.Material mat) {
        return switch (mat) {
            case COAL_ORE -> org.bukkit.Material.DEEPSLATE_COAL_ORE;
            case IRON_ORE -> org.bukkit.Material.DEEPSLATE_IRON_ORE;
            case COPPER_ORE -> org.bukkit.Material.DEEPSLATE_COPPER_ORE;
            case GOLD_ORE -> org.bukkit.Material.DEEPSLATE_GOLD_ORE;
            case REDSTONE_ORE -> org.bukkit.Material.DEEPSLATE_REDSTONE_ORE;
            case LAPIS_ORE -> org.bukkit.Material.DEEPSLATE_LAPIS_ORE;
            case DIAMOND_ORE -> org.bukkit.Material.DEEPSLATE_DIAMOND_ORE;
            case EMERALD_ORE -> org.bukkit.Material.DEEPSLATE_EMERALD_ORE;
            case DEEPSLATE_COAL_ORE -> org.bukkit.Material.COAL_ORE;
            case DEEPSLATE_IRON_ORE -> org.bukkit.Material.IRON_ORE;
            case DEEPSLATE_COPPER_ORE -> org.bukkit.Material.COPPER_ORE;
            case DEEPSLATE_GOLD_ORE -> org.bukkit.Material.GOLD_ORE;
            case DEEPSLATE_REDSTONE_ORE -> org.bukkit.Material.REDSTONE_ORE;
            case DEEPSLATE_LAPIS_ORE -> org.bukkit.Material.LAPIS_ORE;
            case DEEPSLATE_DIAMOND_ORE -> org.bukkit.Material.DIAMOND_ORE;
            case DEEPSLATE_EMERALD_ORE -> org.bukkit.Material.EMERALD_ORE;
            default -> null;
        };
    }

    private int baseline(UUID playerId, StatisticHandle h) {
        Map<StatisticHandle, Integer> map = layoutProgress.statBaselines.get(playerId);
        return map == null ? 0 : map.getOrDefault(h, 0);
    }

    // ── completion attempts ────────────────────────────────────────────────────────────────

    /** Use the same cell order and whole-inventory observation as the remote worker. */
    public List<CompletionResult> tryCompleteItems(
            Player player, ChampionshipTeam team, long gameTick) {
        var tasks = contentCardOf(player.getUniqueId(), team).getTasks();
        var matches = new ArrayList<Integer>();
        BingoItemCounts items = null;
        for (int index = 0; index < tasks.size(); index++) {
            GameTask task = tasks.get(index);
            if (!(task.data instanceof ItemTask
                            || task.data instanceof OneOfTask
                            || task.data instanceof AllOfTask
                            || task.data instanceof PotionTask)
                    || !canAttempt(team, index, task)) continue;
            if (items == null) items = new BingoItemCounts(player);
            boolean held =
                    switch (task.data) {
                        case ItemTask item -> items.has(item.itemType(), item.count());
                        case OneOfTask any -> items.hasAny(any.items(), any.count());
                        case AllOfTask all -> items.hasAll(all.items(), all.count());
                        case PotionTask potion ->
                                items.hasPotion(
                                        potion.form().material, potion.effect(), potion.count());
                        default -> false;
                    };
            if (held) matches.add(index);
        }
        List<CompletionResult> completed = new ArrayList<>();
        for (int index : matches)
            completeTask(tasks.get(index), index, player, team, gameTick).ifPresent(completed::add);
        return completed;
    }

    public Optional<CompletionResult> tryCompleteAdvancement(
            Player player, ChampionshipTeam team, Advancement advancement, long gameTick) {
        List<GameTask> tasks = contentCardOf(player.getUniqueId(), team).getTasks();
        for (int index = 0; index < tasks.size(); index++) {
            GameTask task = tasks.get(index);
            if (task.taskType() != TaskData.TaskType.ADVANCEMENT || !canAttempt(team, index, task))
                continue;
            AdvancementTask data = (AdvancementTask) task.data;
            if (data.advancement() != null && data.advancement().key().equals(advancement.key())) {
                var completion = completeTask(task, index, player, team, gameTick);
                if (completion.isPresent()) return completion;
            }
        }
        return Optional.empty();
    }

    /** Completes a count-one event task from a discrete Bukkit event. */
    public Optional<CompletionResult> tryCompleteEventSignal(
            Player player, ChampionshipTeam team, String trigger, String param, long gameTick) {
        List<GameTask> tasks = contentCardOf(player.getUniqueId(), team).getTasks();
        for (int index = 0; index < tasks.size(); index++) {
            GameTask task = tasks.get(index);
            if (!(task.data instanceof EventTask event) || !canAttempt(team, index, task)) continue;
            if (event.count() != 1) continue;
            if (!event.trigger().equalsIgnoreCase(trigger)
                    || !event.param().equalsIgnoreCase(param)) continue;
            var completion = completeTask(task, index, player, team, gameTick);
            if (completion.isPresent()) return completion;
        }
        return Optional.empty();
    }

    /** Checks all statistic tasks for this player against current values vs baseline. */
    public List<CompletionResult> tryCompleteStatistics(
            Player player, ChampionshipTeam team, long gameTick) {
        List<CompletionResult> completed = new ArrayList<>();
        List<GameTask> tasks = contentCardOf(player.getUniqueId(), team).getTasks();
        for (int index = 0; index < tasks.size(); index++) {
            GameTask task = tasks.get(index);
            if (task.taskType() != TaskData.TaskType.STATISTIC || !canAttempt(team, index, task))
                continue;
            StatisticTask data = (StatisticTask) task.data;
            StatisticHandle h = data.statistic();
            int delta = statisticDelta(player, h);
            int target = statisticTarget(data);
            if (delta >= target)
                completeTask(task, index, player, team, gameTick).ifPresent(completed::add);
        }
        return completed;
    }

    private int statisticDelta(Player player, StatisticHandle handle) {
        int vanillaDelta = readStatistic(player, handle) - baseline(player.getUniqueId(), handle);
        return layoutProgress.ridingTravel.delta(
                player.getUniqueId(), handle.statisticType(), vanillaDelta);
    }

    /** Checks every state/tracked EventTask for the player's team. */
    public List<CompletionResult> tryCompletePollableEvents(
            Player player, ChampionshipTeam team, long gameTick) {
        List<CompletionResult> completed = new ArrayList<>();
        List<GameTask> tasks = contentCardOf(player.getUniqueId(), team).getTasks();
        for (int index = 0; index < tasks.size(); index++) {
            GameTask task = tasks.get(index);
            if (!(task.data instanceof EventTask event) || !canAttempt(team, index, task)) continue;
            if (!EventTrigger.isPollable(event.trigger()) || !pollableMet(player, event)) continue;
            completeTask(task, index, player, team, gameTick).ifPresent(completed::add);
        }
        return completed;
    }

    private boolean canAttempt(ChampionshipTeam team, int index, GameTask task) {
        return !task.isLocked() && board.canAttempt(scoringTeamId(team), index);
    }

    private Optional<CompletionResult> completeTask(
            GameTask task, int index, Player player, ChampionshipTeam team, long gameTick) {
        GameTask.Completion completion = completion(player, team, gameTick / 20L);
        if (!canAttempt(team, index, task)) return Optional.empty();
        var accepted =
                board.complete(
                        board.revision(),
                        scoringTeamId(team),
                        player.getUniqueId(),
                        index,
                        gameTick);
        if (accepted.isEmpty()) return Optional.empty();
        var decision = accepted.orElseThrow();
        if (!task.complete(completion))
            throw new IllegalStateException(
                    "Accepted Bingo completion could not be projected to the card");

        if (variant.remix() == BingoRemix.COOP) {
            for (ChampionshipTeam collaborator : teams) {
                if (collaborator == team) continue;
                task.complete(
                        new GameTask.Completion(
                                player.getUniqueId(),
                                completion.playerName(),
                                BingoTeamAdapter.color(collaborator),
                                BingoTeamAdapter.id(collaborator),
                                completion.completedAt()));
            }
        }
        return Optional.of(
                new CompletionResult(
                        task,
                        team,
                        decision.cellPoints(),
                        decision.linePointsPerMember(),
                        decision.awards(),
                        decision.observation().observedGameTick(),
                        board.end()));
    }

    public boolean hasWon(ChampionshipTeam team) {
        return scoring.hasWon(scoringTeamId(team));
    }

    public LayoutProgress layoutProgress() {
        return layoutProgress;
    }

    public BingoBoard.Change advanceRemix() {
        var change = board.advance();
        if (change.cells().isEmpty()) return change;
        var cells = card.getTasks();
        switch (variant.remix()) {
            case BLIND -> cells.get(change.cells().getFirst()).setHidden(false);
            case FINALE -> cells.get(change.cells().getFirst()).setLocked(true);
            case VARIATION -> {
                eventTracker.pauseElapsed();
                layoutProgress = new LayoutProgress();
                var batch = variationBatch(change.revision() - 1);
                for (int i = 0; i < change.cells().size(); i++)
                    cells.get(change.cells().get(i)).data = batch.get(i).data;
            }
            default -> throw new IllegalStateException("Unexpected remix: " + variant.remix());
        }
        return change;
    }

    private boolean pollableMet(Player player, EventTask event) {
        Set<String> biomeKeys =
                event.subjects().stream()
                        .filter(subject -> subject.kind() == EventSubject.Kind.BIOME)
                        .map(EventSubject::key)
                        .collect(java.util.stream.Collectors.toUnmodifiableSet());
        BingoEventObjectiveRule rule =
                new BingoEventObjectiveRule(
                        event.trigger(), event.param(), event.count(), event.members(), biomeKeys);
        return BingoEventObjectiveEvaluator.matches(player, rule, eventTracker);
    }

    private static int statisticTarget(StatisticTask data) {
        if (StatisticCategories.of(data.statistic().statisticType()) == StatisticCategory.TRAVEL) {
            return data.count() * 1000; // travel stats are in cm; count is shown as count*10 blocks
        }
        return data.count();
    }

    private GameTask.Completion completion(Player player, ChampionshipTeam team, long seconds) {
        Component name =
                BingoTaskItems.playerName(
                        BingoCardMenuConfig.taskSnapshot(),
                        player.getName(),
                        LegacyText.component(team.getColoredName()));
        return new GameTask.Completion(
                player.getUniqueId(),
                name,
                BingoTeamAdapter.color(team),
                BingoTeamAdapter.id(team),
                seconds);
    }
}
