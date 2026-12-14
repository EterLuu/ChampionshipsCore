package ink.ziip.championshipscore.core.vote;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.MainCommand;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.rank.RankManager;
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
    private static final int VOTE_DURATION_SECONDS = 90;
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

    public void startVote() {
        if (vote) return;

        playerVotes.clear();

        vote = true;
        ink.ziip.championshipscore.core.test.TestTelemetryPublisher.lobby(plugin, "VOTING");

        timer = VOTE_DURATION_SECONDS;

        CoreMessages.sendMessageToAllPlayers(DailyMessages.VOTE_START_VOTE);
        var clickableVote =
                LegacyText.component(MessageConfig.codeText("ux-p0.vote-click-hint"))
                        .clickEvent(
                                net.kyori.adventure.text.event.ClickEvent.runCommand("/cc vote"));
        for (Player online : Bukkit.getOnlinePlayers()) online.sendMessage(clickableVote);
        CoreMessages.sendTitleToAllPlayers(
                DailyMessages.VOTE_START_VOTE_TITLE, DailyMessages.VOTE_START_VOTE_SUBTITLE);
        CoreMessages.playSoundToAllPlayers(Sound.BLOCK_NOTE_BLOCK_PLING, 0.8F, 1.2F);

        updateVoteBars();

        voteTask =
                scheduler.runTaskTimer(
                        plugin,
                        () -> {
                            updateVoteBars();
                            if (timer <= 0) {
                                endVote();
                                return;
                            }

                            timer--;
                        },
                        0,
                        20L);
    }

    private void updateVoteBars() {
        String time = CoreMessages.bossBarTime(timer);
        double progress = Math.max(0D, Math.min(1D, timer / (double) VOTE_DURATION_SECONDS));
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
                            .orElse(MessageConfig.codeText("ux-p0.vote-not-voted-bar"));
            voteBar.setTitle(
                    LegacyText.translateColorCodes(
                            DailyMessages.VOTE_BOSS_BAR
                                    .replace("%time%", time)
                                    .replace("%votes%", String.valueOf(totalVotes))
                                    .replace("%players%", String.valueOf(eligibleVoters))
                                    .replace("%vote%", selectedGame)));
            voteBar.setProgress(progress);
        }

        voteBars.entrySet()
                .removeIf(
                        entry -> {
                            if (onlinePlayers.contains(entry.getKey())) return false;
                            entry.getValue().removeAll();
                            return true;
                        });
        voteMenu.refreshOpenMenus();
    }

    private void removeVoteBars() {
        voteBars.values().forEach(BossBar::removeAll);
        voteBars.clear();
    }

    public void endVote() {
        if (!vote) return;
        vote = false;
        ink.ziip.championshipscore.core.test.TestTelemetryPublisher.lobby(plugin, "WAITING");
        if (voteTask != null) {
            voteTask.cancel();
            voteTask = null;
        }
        removeVoteBars();
        voteMenu.closeAll();

        playerVotes
                .entrySet()
                .removeIf(
                        entry ->
                                isAdmin(entry.getKey())
                                        || plugin.getTeamManager().getTeamByPlayer(entry.getKey())
                                                == null
                                        || !canVoteFor(entry.getValue()));

        Map<GameTypeEnum, Integer> votes = new EnumMap<>(GameTypeEnum.class);
        for (GameTypeEnum gameTypeEnum : playerVotes.values()) {
            votes.put(gameTypeEnum, votes.getOrDefault(gameTypeEnum, 0) + 1);
        }

        ArrayList<Map.Entry<GameTypeEnum, Integer>> list;
        list = new ArrayList<>(votes.entrySet());
        list.sort(
                Comparator.<Map.Entry<GameTypeEnum, Integer>>comparingInt(Map.Entry::getValue)
                        .reversed()
                        .thenComparing(entry -> entry.getKey().name()));

        StringBuilder stringBuilder = new StringBuilder();

        stringBuilder.append(DailyMessages.VOTE_END_VOTE).append("\n");

        int i = 1;
        for (Map.Entry<GameTypeEnum, Integer> entry : list) {
            if (i > 3) break;
            String row =
                    DailyMessages.VOTE_VOTE_BOARD_ROW
                            .replace("%game_rank%", String.valueOf(i))
                            .replace("%game%", entry.getKey().toString())
                            .replace("%game_votes%", String.valueOf(entry.getValue()));

            stringBuilder.append(row).append("\n");
            i++;
        }

        if (list.isEmpty()) {
            stringBuilder.append(DailyMessages.VOTE_NO_VALID_VOTES);
            CoreMessages.sendTitleToAllPlayers(
                    DailyMessages.VOTE_END_VOTE_TITLE, DailyMessages.VOTE_NO_VALID_VOTES, 40);
        } else {
            int highestVotes = list.getFirst().getValue();
            List<Map.Entry<GameTypeEnum, Integer>> tied =
                    list.stream().filter(entry -> entry.getValue() == highestVotes).toList();
            Map.Entry<GameTypeEnum, Integer> winner =
                    tied.get(ThreadLocalRandom.current().nextInt(tied.size()));
            if (tied.size() > 1) {
                stringBuilder
                        .append(
                                DailyMessages.VOTE_TIED_WINNER.replace(
                                        "%game%", winner.getKey().toString()))
                        .append("\n");
            }
            CoreMessages.sendTitleToAllPlayers(
                    DailyMessages.VOTE_END_VOTE_TITLE,
                    DailyMessages.VOTE_END_VOTE_SUBTITLE
                            .replace("%game%", winner.getKey().toString())
                            .replace("%votes%", String.valueOf(winner.getValue())),
                    60);
        }

        CoreMessages.sendMessageToAllPlayers(
                LegacyText.translateColorCodes(stringBuilder.toString()));
        CoreMessages.playSoundToAllPlayers(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8F, 1F);

        playerVotes.clear();
    }

    public GameTypeEnum getPlayerVote(Player player) {
        return getPlayerVote(player.getUniqueId());
    }

    GameTypeEnum getPlayerVote(UUID uuid) {
        GameTypeEnum gameType = playerVotes.get(uuid);
        return isValidVote(uuid, gameType) ? gameType : null;
    }

    public int getVoteNums(GameTypeEnum gameTypeEnum) {
        int i = 0;
        for (Map.Entry<UUID, GameTypeEnum> entry : playerVotes.entrySet()) {
            if (gameTypeEnum == entry.getValue() && isValidVote(entry.getKey(), entry.getValue()))
                i++;
        }
        return i;
    }

    public boolean vote(Player player, GameTypeEnum gameTypeEnum) {
        if (player.hasPermission(MainCommand.ADMIN_PERMISSION)) {
            playerVotes.remove(player.getUniqueId());
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_ADMIN);
            return false;
        }
        if (!vote) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_NOT_TIME);
            return false;
        }

        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
        if (championshipTeam == null) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_NOT_PLAYER);
            return false;
        }

        if (gameTypeEnum == null
                || FinaleGameRegistry.isRegistered(gameTypeEnum)
                || !plugin.getGameManager().isGameEnabled(gameTypeEnum)) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_NOT_GAME);
            return false;
        }

        if (rankManager.getGameOrder(gameTypeEnum) != -1) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_ALREADY_PLAYED);
            return false;
        }

        if (!hasPublishedArea(gameTypeEnum)) {
            player.sendMessage(DailyMessages.VOTE_VOTE_FAILED_UNPUBLISHED);
            return false;
        }

        playerVotes.put(player.getUniqueId(), gameTypeEnum);
        CoreMessages.sendActionBar(
                player, DailyMessages.VOTE_PLAYER_VOTE.replace("%game%", gameTypeEnum.toString()));
        updateVoteBars();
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

    int getRemainingSeconds() {
        return timer;
    }

    int getTotalVoteCount() {
        int votes = 0;
        for (Map.Entry<UUID, GameTypeEnum> entry : playerVotes.entrySet()) {
            if (isValidVote(entry.getKey(), entry.getValue())) votes++;
        }
        return votes;
    }

    int getEligibleVoterCount() {
        Set<UUID> players = new HashSet<>();
        for (ChampionshipTeam team : plugin.getTeamManager().getTeamList()) {
            players.addAll(team.getMembers());
        }
        return players.size();
    }

    public boolean canVoteFor(GameTypeEnum gameTypeEnum) {
        return isBallotGame(gameTypeEnum)
                && rankManager.getGameOrder(gameTypeEnum) == -1
                && hasPublishedArea(gameTypeEnum);
    }

    boolean isBallotGame(GameTypeEnum gameType) {
        return gameType != null
                && !FinaleGameRegistry.isRegistered(gameType)
                && plugin.getGameManager().isGameEnabled(gameType);
    }

    String unavailableReason(GameTypeEnum gameType) {
        return rankManager.getGameOrder(gameType) != -1
                ? DailyMessages.VOTE_UNAVAILABLE_PLAYED
                : DailyMessages.VOTE_UNAVAILABLE_UNPUBLISHED;
    }

    private boolean hasPublishedArea(GameTypeEnum gameTypeEnum) {
        var manager = plugin.getGameManager().getAreaManager(gameTypeEnum);
        if (manager == null) return false;
        return manager.getAreaNameList().stream()
                .anyMatch(area -> plugin.getPrepareSessionManager().canStart(gameTypeEnum, area));
    }

    private boolean isValidVote(UUID uuid, GameTypeEnum gameTypeEnum) {
        return gameTypeEnum != null
                && !isAdmin(uuid)
                && plugin.getTeamManager().getTeamByPlayer(uuid) != null
                && canVoteFor(gameTypeEnum);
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
        vote = false;
        if (voteTask != null) {
            voteTask.cancel();
            voteTask = null;
        }
        removeVoteBars();
        voteMenu.closeAll();
        HandlerList.unregisterAll(voteMenu);
        playerVotes.clear();
    }
}
