package ink.ziip.championshipscore.core.vote;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.MainCommand;
import ink.ziip.championshipscore.core.config.manager.GameIntroductions.VotingSettings;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.presence.ActorPresence;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.core.schedule.FormalEventMapResolver;
import ink.ziip.championshipscore.core.test.TestTelemetryPublisher;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public class VoteManager extends BaseManager {
    private static final int[] STEPS = {0, 4, 8, 13, 19, 26, 35, 46};
    private static final int LOCK_TICK = 50;
    private static final long BALLOT_REFRESH_TICKS = 4L;
    private VotingSettings settings = VotingSettings.DEFAULT;
    private BukkitTask revealTask, resolutionTask;

    /** At most one pending broadcast of ballot changes, however many ballots arrive. */
    private BukkitTask ballotRefreshTask;

    /** At most one pending rebuild of the voter and game lists. */
    private BukkitTask inputRefreshTask;

    /** Votable games of the running ballot; null outside a vote, when every check is live. */
    private Set<GameTypeEnum> ballotGames;

    private long generation;
    private long lastLeadNanos;
    private boolean announcedLead;
    private boolean revealing;
    private boolean botVotingAllowed;
    private List<Candidate> standings = List.of();

    private int eligibleVoters;
    private final Map<UUID, GameTypeEnum> playerVotes = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> voteBars = new ConcurrentHashMap<>();
    private final BukkitScheduler scheduler;
    private final RankManager rankManager;
    private final VoteMenu voteMenu;
    private BukkitTask voteTask;
    private int timer;
    private boolean vote;

    public VoteManager(RuntimePlugin championshipsCore, RankManager ranks) {
        super(championshipsCore);
        scheduler = championshipsCore.getServer().getScheduler();
        rankManager = java.util.Objects.requireNonNull(ranks);
        voteMenu = new VoteMenu(this);
        vote = false;
    }

    public record Candidate(GameTypeEnum game, int votes) {}

    public boolean isVoting() {
        return vote;
    }

    public boolean isRevealing() {
        return revealing;
    }

    public boolean isVotingOrRevealing() {
        return vote || revealing;
    }

    public boolean isBlindPhase() {
        return vote && settings.blindFinalSeconds() > 0 && timer <= settings.blindFinalSeconds();
    }

    public boolean hideCounts() {
        return isBlindPhase() || revealing;
    }

    public String displayedVotes(int count) {
        return hideCounts() ? MessageConfig.legacyText("event.vote.mask") : Integer.toString(count);
    }

    public List<Candidate> topCandidates() {
        return standings.stream().limit(4).toList();
    }

    private void invalidate() {
        var sidebar = plugin.getSidebarManager();
        if (sidebar != null) sidebar.invalidateAll();
    }

    private void tally() {
        eligibleVoters = countEligibleVoters();
        Map<GameTypeEnum, Integer> counts = new EnumMap<>(GameTypeEnum.class);
        playerVotes.forEach(
                (id, game) -> {
                    if (isValidVote(id, game)) counts.merge(game, 1, Integer::sum);
                });
        standings =
                counts.entrySet().stream()
                        .map(e -> new Candidate(e.getKey(), e.getValue()))
                        .sorted(
                                Comparator.comparingInt(Candidate::votes)
                                        .reversed()
                                        .thenComparing(c -> c.game().name()))
                        .toList();
    }

    private GameTypeEnum soleLeader() {
        if (standings.isEmpty()
                || (standings.size() > 1 && standings.get(0).votes() == standings.get(1).votes()))
            return null;
        return standings.getFirst().game();
    }

    /** Every ballot field is plain state owned by the server thread. */
    private static void requireMainThread() {
        if (!Bukkit.isPrimaryThread())
            throw new IllegalStateException("The ballot must be changed on the server thread");
    }

    /**
     * Coalesces roster, map pool and configuration changes into one rebuild of the running ballot.
     */
    public void ballotInputsChanged() {
        requireMainThread();
        if (!vote || inputRefreshTask != null) return;
        long current = generation;
        inputRefreshTask =
                scheduler.runTask(
                        plugin,
                        () -> {
                            if (!vote || current != generation) return;
                            inputRefreshTask = null;
                            botVotingAllowed = computeAllBotRoster();
                            ballotGames = votableGames();
                            playerVotes
                                    .entrySet()
                                    .removeIf(e -> !isValidVote(e.getKey(), e.getValue()));
                            tally();
                            invalidate();
                            refreshBallot();
                        });
    }

    public void startVote() {
        requireMainThread();
        if (vote) return;

        if (revealing || resolutionTask != null) cancelVote();
        generation++;
        long current = generation;
        var config = plugin.getConfigurationManager();
        settings = config == null ? VotingSettings.DEFAULT : config.introductions().voting();
        botVotingAllowed = computeAllBotRoster();
        ballotGames = votableGames();
        vote = true;
        TestTelemetryPublisher.lobby(plugin, "VOTING");

        timer = settings.durationSeconds();
        tally();
        invalidate();

        CoreMessages.sendMessageToAllPlayers(
                DailyMessages.VOTE_START_VOTE.replace("%seconds%", String.valueOf(timer)));
        var clickableVote =
                LegacyText.component(MessageConfig.codeText("event.vote.click-hint"))
                        .clickEvent(
                                net.kyori.adventure.text.event.ClickEvent.runCommand("/cc vote"));
        for (Player online : Bukkit.getOnlinePlayers()) online.sendMessage(clickableVote);
        CoreMessages.sendTitleToAllPlayers(
                DailyMessages.VOTE_START_VOTE_TITLE, DailyMessages.VOTE_START_VOTE_SUBTITLE);
        playToAll(() -> Sound.BLOCK_NOTE_BLOCK_PLING, 0.36F, 1.2F);

        refreshBallot();
        tickSound();

        voteTask =
                scheduler.runTaskTimer(
                        plugin,
                        () -> {
                            if (!vote || current != generation) return;
                            boolean wasBlind = isBlindPhase();
                            if (--timer <= 0) {
                                endVote();
                                return;
                            }
                            if (!wasBlind && isBlindPhase()) invalidate();
                            tally();
                            refreshBallot();
                            tickSound();
                        },
                        20L,
                        20L);
    }

    private static void playToAll(
            java.util.function.Supplier<Sound> sound, float volume, float pitch) {
        if (!Bukkit.getOnlinePlayers().isEmpty())
            CoreMessages.playSoundToAllPlayers(sound.get(), volume, pitch);
    }

    private void tickSound() {
        if (timer > 5 || Bukkit.getOnlinePlayers().isEmpty()) return;
        var cue = SoundCueProfile.timer(timer);
        CoreMessages.playSoundToAllPlayers(cue.sound(), cue.volume(), cue.pitch());
    }

    private void updateVoteBars() {
        String time = CoreMessages.bossBarTime(timer);
        double progress = Math.max(0D, Math.min(1D, timer / (double) settings.durationSeconds()));
        int totalVotes = getTotalVoteCount();
        int eligibleVoters = getEligibleVoterCount();
        Set<UUID> onlinePlayers = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID uuid = player.getUniqueId();
            onlinePlayers.add(uuid);

            BossBar voteBar =
                    voteBars.computeIfAbsent(
                            uuid,
                            ignored ->
                                    Bukkit.createBossBar(
                                            "", BarColor.PURPLE, BarStyle.SEGMENTED_12));
            voteBar.addPlayer(player);
            String selectedGame =
                    Optional.ofNullable(getPlayerVote(uuid))
                            .map(GameTypeEnum::toString)
                            .orElse(MessageConfig.codeText("event.vote.not-voted-bar"));
            voteBar.setTitle(
                    LegacyText.translateColorCodes(
                            DailyMessages.VOTE_BOSS_BAR
                                    .replace("%time%", time)
                                    .replace("%votes%", String.valueOf(totalVotes))
                                    .replace("%players%", String.valueOf(eligibleVoters))
                                    .replace("%vote%", selectedGame)));
            voteBar.setColor(
                    timer <= 5 ? BarColor.RED : isBlindPhase() ? BarColor.BLUE : BarColor.PURPLE);
            voteBar.setProgress(progress);
        }

        voteBars.entrySet()
                .removeIf(
                        entry -> {
                            if (onlinePlayers.contains(entry.getKey())) return false;
                            entry.getValue().removeAll();
                            return true;
                        });
    }

    /** Re-rendering every open menu is expensive, so ballots only request it. */
    private void refreshBallot() {
        cancelBallotRefresh();
        updateVoteBars();
        voteMenu.refreshOpenMenus();
    }

    private void requestBallotRefresh() {
        if (ballotRefreshTask != null || Bukkit.getOnlinePlayers().isEmpty()) return;
        long current = generation;
        ballotRefreshTask =
                scheduler.runTaskLater(
                        plugin,
                        () -> {
                            ballotRefreshTask = null;
                            if (vote && current == generation) refreshBallot();
                        },
                        BALLOT_REFRESH_TICKS);
    }

    private void cancelBallotRefresh() {
        if (ballotRefreshTask != null) ballotRefreshTask.cancel();
        ballotRefreshTask = null;
    }

    private void removeVoteBars() {
        voteBars.values().forEach(BossBar::removeAll);
        voteBars.clear();
    }

    private void closeBallot() {
        vote = false;
        timer = 0;
        if (voteTask != null) voteTask.cancel();
        voteTask = null;
        cancelBallotRefresh();
        if (inputRefreshTask != null) inputRefreshTask.cancel();
        inputRefreshTask = null;
        removeVoteBars();
        voteMenu.closeAll();
    }

    public void cancelVote() {
        requireMainThread();
        generation++;
        if (vote) closeBallot();
        if (revealing) Bukkit.getOnlinePlayers().forEach(Player::clearTitle);
        if (revealTask != null) revealTask.cancel();
        if (resolutionTask != null) resolutionTask.cancel();
        revealTask = resolutionTask = null;
        finish();
    }

    private void finish() {
        revealing = false;
        announcedLead = false;
        ballotGames = null;
        botVotingAllowed = false;
        eligibleVoters = 0;
        standings = List.of();
        playerVotes.clear();
        TestTelemetryPublisher.lobby(plugin, "WAITING");
        invalidate();
    }

    public void endVote() {
        requireMainThread();
        if (!vote) {
            cancelVote();
            return;
        }
        closeBallot();
        botVotingAllowed = computeAllBotRoster();
        ballotGames = votableGames();
        playerVotes.entrySet().removeIf(e -> !isValidVote(e.getKey(), e.getValue()));
        tally();
        invalidate();
        var summary = new StringBuilder(DailyMessages.VOTE_END_VOTE).append("\n");
        int rank = 1;
        for (Candidate candidate : standings.stream().limit(3).toList()) {
            summary.append(
                            DailyMessages.VOTE_VOTE_BOARD_ROW
                                    .replace("%game_rank%", String.valueOf(rank++))
                                    .replace("%game%", candidate.game().toString())
                                    .replace("%game_votes%", String.valueOf(candidate.votes())))
                    .append("\n");
        }
        if (standings.isEmpty()) {
            finish();
            CoreMessages.sendTitleToAllPlayers(
                    DailyMessages.VOTE_END_VOTE_TITLE, DailyMessages.VOTE_NO_VALID_VOTES, 40);
            CoreMessages.sendMessageToAllPlayers(
                    summary.append(DailyMessages.VOTE_NO_VALID_VOTES).toString());
            playToAll(() -> Sound.ENTITY_EXPERIENCE_ORB_PICKUP, .32f, 1.2f);
            return;
        }

        int highest = standings.getFirst().votes();
        List<Candidate> tied = standings.stream().filter(c -> c.votes() == highest).toList();
        var winner = tied.get(ThreadLocalRandom.current().nextInt(tied.size()));
        boolean tie = tied.size() > 1;
        if (tie)
            summary.append(
                    DailyMessages.VOTE_TIED_WINNER.replace("%game%", winner.game().toString()));
        var pool = new ArrayList<>(tie ? tied : topCandidates());
        if (pool.size() == 1) {
            for (var game : ballotPoolGames()) {
                if (game != winner.game() && canVoteFor(game)) pool.add(new Candidate(game, 0));
                if (pool.size() == 4) break;
            }
        }
        reveal(pool, winner, tie, summary.toString());
    }

    private void reveal(List<Candidate> pool, Candidate winner, boolean tie, String summary) {
        revealing = true;
        long current = generation;
        class Reveal implements Runnable {
            int step;

            @Override
            public void run() {
                if (current != generation || !revealing) return;
                if (step == STEPS.length) {
                    revealTask = null;
                    finish();
                    String name = winner.game().toString();
                    CoreMessages.sendTitleToAllPlayers(
                            MessageConfig.codeText("event.vote.winner", name),
                            (tie
                                            ? MessageConfig.codeText("event.vote.tied-subtitle")
                                            : DailyMessages.VOTE_END_VOTE_SUBTITLE)
                                    .replace("%game%", name)
                                    .replace("%votes%", String.valueOf(winner.votes())),
                            60);
                    CoreMessages.sendMessageToAllPlayers(summary);
                    playToAll(() -> Sound.BLOCK_NOTE_BLOCK_CHIME, .34f, 1.15f);
                    resolutionTask =
                            scheduler.runTaskLater(
                                    plugin,
                                    () -> {
                                        if (current != generation) return;
                                        resolutionTask = null;
                                        playToAll(() -> Sound.BLOCK_NOTE_BLOCK_CHIME, .34f, 1.35f);
                                    },
                                    3L);
                    return;
                }
                int index = Math.floorMod(pool.indexOf(winner) + step - STEPS.length, pool.size());
                int next = step + 1 == STEPS.length ? LOCK_TICK : STEPS[step + 1];
                int delay = next - STEPS[step];
                CoreMessages.sendTitleToAllPlayers(
                        MessageConfig.codeText("event.vote.rolling"),
                        MessageConfig.codeText("event.vote.candidate", pool.get(index).game()),
                        delay + 1);
                playToAll(() -> Sound.BLOCK_NOTE_BLOCK_HAT, .16f, 1.1f + step * .02f);
                step++;
                revealTask = scheduler.runTaskLater(plugin, this, (long) delay);
            }
        }
        new Reveal().run();
    }

    public GameTypeEnum getPlayerVote(Player player) {
        return getPlayerVote(player.getUniqueId());
    }

    GameTypeEnum getPlayerVote(UUID uuid) {
        GameTypeEnum gameType = playerVotes.get(uuid);
        return revealing || isValidVote(uuid, gameType) ? gameType : null;
    }

    public int getVoteNums(GameTypeEnum gameTypeEnum) {
        return standings.stream()
                .filter(c -> c.game() == gameTypeEnum)
                .mapToInt(Candidate::votes)
                .findFirst()
                .orElse(0);
    }

    private void announceLead(GameTypeEnum previous) {
        GameTypeEnum leader = soleLeader();
        if (isBlindPhase() || leader == null || leader == previous) return;
        long now = System.nanoTime();
        if (announcedLead && now - lastLeadNanos < 5_000_000_000L) return;
        lastLeadNanos = now;
        announcedLead = true;
        var pill =
                LegacyText.component(
                        MessageConfig.codeText("event.vote.lead")
                                .replace("%game%", leader.toString()));
        var presence = plugin.getGameManager().presence();
        for (Player online : Bukkit.getOnlinePlayers())
            if (presence.presenceOf(online.getUniqueId()).role() == ActorPresence.Role.LOBBY_IDLE)
                CoreMessages.pushToast(online, "vote-lead", pill);
    }

    public boolean vote(Player player, GameTypeEnum gameTypeEnum) {
        requireMainThread();
        if (player.hasPermission(MainCommand.ADMIN_PERMISSION)) {
            if (vote && playerVotes.remove(player.getUniqueId()) != null) {
                tally();
                invalidate();
            }
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_ADMIN);
            return false;
        }
        if (!vote) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_NOT_TIME);
            return false;
        }

        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
        if (championshipTeam == null || isAbstainingBot(player.getUniqueId(), championshipTeam)) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_NOT_PLAYER);
            return false;
        }

        if (!isBallotGame(gameTypeEnum)) {
            player.sendMessage(
                    isScoringGameEnabled(gameTypeEnum)
                            ? MessageConfig.legacyText("event.vote.not-in-pool")
                            : DailyMessages.VOTE_VOTE_FAILED_NOT_GAME);
            return false;
        }

        if (rankManager.getGameOrder(gameTypeEnum) != -1) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_ALREADY_PLAYED);
            return false;
        }

        if (!canVoteFor(gameTypeEnum)) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_UNPUBLISHED);
            return false;
        }

        if (playerVotes.get(player.getUniqueId()) == gameTypeEnum) return true;

        var previous = soleLeader();
        playerVotes.put(player.getUniqueId(), gameTypeEnum);
        tally();
        invalidate();
        announceLead(previous);
        CoreMessages.sendActionBar(
                player, DailyMessages.VOTE_PLAYER_VOTE.replace("%game%", gameTypeEnum.toString()));
        requestBallotRefresh();
        return true;
    }

    public void openVoteMenu(Player player) {
        if (!vote) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_NOT_TIME);
            return;
        }
        boolean adminPreview = player.hasPermission(MainCommand.ADMIN_PERMISSION);
        if (!adminPreview && plugin.getTeamManager().getTeamByPlayer(player) == null) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_NOT_PLAYER);
            return;
        }
        voteMenu.open(player, adminPreview);
    }

    public int getRemainingSeconds() {
        return timer;
    }

    public int getTotalVoteCount() {
        return standings.stream().mapToInt(Candidate::votes).sum();
    }

    public int getEligibleVoterCount() {
        return isVotingOrRevealing() ? eligibleVoters : countEligibleVoters();
    }

    private int countEligibleVoters() {
        Set<UUID> players = new HashSet<>();
        boolean allowBots = isVotingOrRevealing() ? botVotingAllowed : computeAllBotRoster();
        for (ChampionshipTeam team : plugin.getTeamManager().getTeamList()) {
            if (!allowBots && team.isBotTeam()) continue;
            players.addAll(team.getMembers());
        }
        players.removeIf(id -> isAdmin(id) || (!allowBots && plugin.isFormalBot(id)));
        return players.size();
    }

    public boolean canVoteFor(GameTypeEnum gameTypeEnum) {
        var games = ballotGames;
        return games == null
                ? isBallotGame(gameTypeEnum) && isAvailable(gameTypeEnum)
                : gameTypeEnum != null && games.contains(gameTypeEnum);
    }

    private Set<GameTypeEnum> votableGames() {
        var games = EnumSet.noneOf(GameTypeEnum.class);
        for (var game : ballotPoolGames()) if (isAvailable(game)) games.add(game);
        return games;
    }

    private boolean isAvailable(GameTypeEnum game) {
        return rankManager.getGameOrder(game) == -1 && hasPublishedArea(game);
    }

    public boolean isScoringGameEnabled(GameTypeEnum game) {
        return VotePoolOverride.isScoringGame(game) && plugin.getGameManager().isGameEnabled(game);
    }

    public List<GameTypeEnum> ballotPoolGames() {
        var pool = VotePoolStore.configured(plugin);
        return (pool.restricted() ? pool.games() : List.of(GameTypeEnum.values()))
                .stream().filter(this::isScoringGameEnabled).toList();
    }

    boolean isBallotGame(GameTypeEnum gameType) {
        if (!isScoringGameEnabled(gameType)) return false;
        var pool = VotePoolStore.configured(plugin);
        return !pool.restricted() || pool.games().contains(gameType);
    }

    String unavailableReason(GameTypeEnum gameType) {
        return rankManager.getGameOrder(gameType) != -1
                ? DailyMessages.VOTE_UNAVAILABLE_PLAYED
                : DailyMessages.VOTE_UNAVAILABLE_UNPUBLISHED;
    }

    private boolean hasPublishedArea(GameTypeEnum gameTypeEnum) {
        if (plugin.getGameManager().getAreaManager(gameTypeEnum) == null) return false;
        var teams = plugin.getTeamManager().getTeamList();
        return teams.stream().noneMatch(team -> team.getMembers().isEmpty())
                && FormalEventMapResolver.hasCapacity(plugin, gameTypeEnum, teams);
    }

    private boolean isValidVote(UUID uuid, GameTypeEnum gameTypeEnum) {
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(uuid);
        return gameTypeEnum != null
                && !isAdmin(uuid)
                && team != null
                && !isAbstainingBot(uuid, team)
                && canVoteFor(gameTypeEnum);
    }

    private boolean computeAllBotRoster() {
        var activeTeams =
                plugin.getTeamManager().getTeamList().stream()
                        .filter(team -> !team.getMembers().isEmpty())
                        .toList();
        return !activeTeams.isEmpty() && activeTeams.stream().allMatch(ChampionshipTeam::isBotTeam);
    }

    private boolean isAbstainingBot(UUID uuid, ChampionshipTeam team) {
        boolean allowBots = isVotingOrRevealing() ? botVotingAllowed : computeAllBotRoster();
        if (allowBots) return false;
        return (team != null && team.isBotTeam()) || plugin.isFormalBot(uuid);
    }

    private boolean isAdmin(UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        return player != null && player.hasPermission(MainCommand.ADMIN_PERMISSION);
    }

    @Override
    public void load() {
        Bukkit.getPluginManager().registerEvents(voteMenu, plugin);
    }

    @Override
    public void unload() {
        cancelVote();
        HandlerList.unregisterAll(voteMenu);
    }
}
