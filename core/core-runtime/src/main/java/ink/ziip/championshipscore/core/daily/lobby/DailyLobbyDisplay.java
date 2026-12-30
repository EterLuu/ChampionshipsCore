package ink.ziip.championshipscore.core.daily.lobby;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.daily.DailyGameRegistry;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.daily.DailyRules;
import ink.ziip.championshipscore.core.daily.DailySession;
import ink.ziip.championshipscore.core.daily.gui.DailyBingoVoteMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyGameMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyLeaderboardMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyLobbyMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyMineHuntMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyPartyMenu;
import ink.ziip.championshipscore.core.daily.gui.DailyStatsMenu;
import ink.ziip.championshipscore.core.daily.party.DailyParty;
import ink.ziip.championshipscore.core.daily.queue.DailyQueue;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Main-thread lobby displays and one immutable snapshot for sidebar and placeholder readers. */
public final class DailyLobbyDisplay {
    private final DailyManager daily;
    private final RuntimePlugin plugin;
    private volatile Map<UUID, DailyPlayerSnapshot> snapshots = Map.of();
    private final Map<GameTypeEnum, BossBar> waitingBars = new EnumMap<>(GameTypeEnum.class);
    private final DailyLobbyMenu lobbyMenu;
    private final DailyGameMenu matchMenu;
    private final DailyStatsMenu statsMenu;
    private final DailyPartyMenu partyMenu;
    private final DailyLeaderboardMenu leaderboardMenu;

    public DailyLobbyDisplay(RuntimePlugin plugin, DailyManager daily) {
        this.daily = daily;
        this.plugin = plugin;
        lobbyMenu = new DailyLobbyMenu(daily);
        matchMenu = new DailyGameMenu(plugin, daily);
        statsMenu = new DailyStatsMenu(daily);
        partyMenu = new DailyPartyMenu(daily);
        leaderboardMenu = new DailyLeaderboardMenu(daily);
    }

    public void clear() {
        snapshots = Map.of();
        waitingBars.values().forEach(BossBar::removeAll);
        waitingBars.clear();
    }

    public void rebuild(Set<UUID> known) {
        var next = new java.util.HashMap<UUID, DailyPlayerSnapshot>();
        for (UUID id : known) next.put(id, buildSnapshot(id));
        snapshots = Map.copyOf(next);
    }

    DailyLobbyMenu lobbyMenu() {
        return lobbyMenu;
    }

    DailyGameMenu matchMenu() {
        return matchMenu;
    }

    DailyStatsMenu statsMenu() {
        return statsMenu;
    }

    DailyPartyMenu partyMenu() {
        return partyMenu;
    }

    DailyLeaderboardMenu leaderboardMenu() {
        return leaderboardMenu;
    }

    /** Re-renders active DAILY inventories after a map identity or leaderboard change. */
    public void refreshOpenMenus() {
        if (Bukkit.getOnlinePlayers().stream()
                .noneMatch(
                        player ->
                                isDailyMenuHolder(
                                        player.getOpenInventory().getTopInventory().getHolder())))
            return;
        lobbyMenu.refreshOpenMenus();
        matchMenu.refreshOpenMenus();
        statsMenu.refreshOpenMenus();
        partyMenu.refreshOpenMenus();
        leaderboardMenu.refreshOpenMenus();
    }

    public void closeOpenMenus() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Object holder = player.getOpenInventory().getTopInventory().getHolder();
            if (isDailyMenuHolder(holder)) {
                player.closeInventory();
            }
        }
    }

    static boolean isDailyMenuHolder(Object holder) {
        return holder instanceof DailyLobbyMenu.LobbyHolder
                || holder instanceof DailyBingoVoteMenu
                || holder instanceof DailyMineHuntMenu
                || holder instanceof DailyGameMenu.MenuHolder
                || holder instanceof DailyStatsMenu.StatsHolder
                || holder instanceof DailyStatsMenu.DetailHolder
                || holder instanceof DailyPartyMenu.PartyHolder
                || holder instanceof DailyLeaderboardMenu.LeaderboardHolder;
    }

    public void openMenu(@NotNull Player player) {
        if (!daily.isDailyLobby()) {
            daily.message(player, DailyMessages.DAILY_UNAVAILABLE);
            return;
        }
        if (daily.reopenSelection(player)) return;
        if (daily.session(player.getUniqueId()) != null
                || plugin.getGameManager().hasGameAssignment(player.getUniqueId())) {
            daily.message(player, DailyMessages.DAILY_ALREADY_PLAYING);
            return;
        }
        lobbyMenu.open(player);
    }

    public void openMatchMenu(@NotNull Player player) {
        if (!daily.isDailyLobby()) {
            daily.message(player, DailyMessages.DAILY_UNAVAILABLE);
            return;
        }
        if (!daily.reopenSelection(player)) matchMenu.open(player);
    }

    public void openStatsMenu(@NotNull Player player) {
        if (!daily.isDailyLobby()) {
            daily.message(player, DailyMessages.DAILY_UNAVAILABLE);
            return;
        }
        statsMenu.open(player);
    }

    public void openPartyMenu(@NotNull Player player) {
        if (!daily.isDailyLobby()) {
            daily.message(player, DailyMessages.DAILY_UNAVAILABLE);
            return;
        }
        partyMenu.open(player);
    }

    public void openSpectateMenu(@NotNull Player player) {
        if (!daily.isDailyLobby()) {
            daily.message(player, DailyMessages.DAILY_UNAVAILABLE);
            return;
        }
        if (daily.isQueued(player.getUniqueId())) {
            daily.message(player, DailyMessages.DAILY_SPECTATE_BLOCKED_QUEUED);
            return;
        }
        if (plugin.getGameManager().canManuallySpectate(player)) {
            plugin.getGameManager().openSpectateMenu(player);
        }
    }

    public void openLeaderboard(@NotNull Player player) {
        leaderboardMenu.open(player);
    }

    public DailyPlayerSnapshot snapshot(UUID player) {
        return snapshots.getOrDefault(player, DailyPlayerSnapshot.empty(daily.modeDisplay()));
    }

    private DailyPlayerSnapshot buildSnapshot(UUID uuid) {
        DailyParty party = daily.partyManager().getParty(uuid);
        UUID leaderId = party == null ? uuid : party.leader();
        OfflinePlayer leader = Bukkit.getOfflinePlayer(leaderId);
        String leaderName = leader.getName();
        if (leaderName == null && plugin.getPlayerManager() != null) {
            leaderName = plugin.getPlayerManager().getPlayerName(leaderId);
        }
        if (leaderName == null || leaderName.isBlank()) leaderName = "-";
        DailySession session = daily.session(uuid);
        GameTypeEnum queued = daily.queuedGame(uuid);
        int size = party == null ? 1 : party.size();
        String selected =
                party != null && party.selectedGame() != null
                        ? party.selectedGame().toString()
                        : queued == null ? "-" : queued.toString();
        boolean partyWaiting = party != null && party.selectedGame() != null;
        boolean allOnline =
                party == null
                        || party.members().stream()
                                .allMatch(member -> Bukkit.getPlayer(member) != null);
        int selectionSeconds = daily.selectionSeconds(uuid);
        boolean waitingForArena =
                queued != null
                        && daily.availableSlotCount(queued) <= 0
                        && daily.rules(queued) != null
                        && daily.queueSize(queued) >= daily.rules(queued).minPlayers();
        String state =
                session != null
                        ? DailyMessages.DAILY_STATE_PLAYING
                        : selectionSeconds > 0
                                ? LegacyText.plainText(
                                        MessageConfig.codeText("games.MineHunt.preference-state"))
                                : queued != null
                                        ? (waitingForArena
                                                ? MessageConfig.codeText(
                                                        "daily.queue.waiting-slot-state")
                                                : DailyMessages.DAILY_STATE_QUEUED)
                                        : partyWaiting
                                                ? allOnline
                                                        ? DailyMessages.DAILY_STATE_SELECTED
                                                        : DailyMessages.DAILY_STATE_WAITING_MEMBER
                                                : DailyMessages.DAILY_STATE_IDLE;
        return new DailyPlayerSnapshot(
                daily.modeDisplay(),
                leaderName,
                size,
                selected,
                state,
                queued == null ? 0 : daily.queueSize(queued),
                selectionSeconds > 0
                        ? selectionSeconds
                        : queued == null ? -1 : daily.queueCountdown(queued),
                session == null ? "-" : session.game().toString(),
                session == null ? "-" : session.map(),
                session == null ? "-" : session.matchId().toString());
    }

    public void refreshWaitingBar(DailyQueue queue, @Nullable DailyRules rules) {
        if (queue.size() == 0 || rules == null || !daily.isDailyLobby()) {
            clearWaitingBar(queue.game());
            return;
        }
        Set<UUID> viewers = new HashSet<>(queue.players());
        viewers.removeIf(viewer -> daily.selectionSeconds(viewer) > 0);
        if (viewers.isEmpty()) {
            clearWaitingBar(queue.game());
            return;
        }
        int countdown = queue.countdown();
        String title;
        double progress;
        if (countdown >= 0) {
            title =
                    DailyManager.replace(
                            DailyMessages.DAILY_BOSSBAR_COUNTDOWN,
                            "%game%",
                            queue.game().toString(),
                            "%time%",
                            CoreMessages.bossBarTime(countdown));
            progress = countdown / (double) Math.max(1, rules.countdownSeconds());
        } else if (queue.size() >= rules.minPlayers()
                && DailyGameRegistry.hasEnoughQueueGroups(queue.game(), queue.groupCount())
                && daily.availableSlotCount(queue.game()) <= 0) {
            title = MessageConfig.codeText("daily.queue.waiting-slot-bar", queue.game().toString());
            progress = 1.0D;
        } else {
            title =
                    DailyManager.replace(
                            DailyMessages.DAILY_BOSSBAR_WAITING,
                            "%game%",
                            queue.game().toString(),
                            "%players%",
                            Integer.toString(queue.size()),
                            "%required%",
                            Integer.toString(rules.minPlayers()),
                            "%needs-group%",
                            !DailyGameRegistry.hasEnoughQueueGroups(
                                            queue.game(), queue.groupCount())
                                    ? DailyMessages.DAILY_BOSSBAR_NEEDS_GROUP
                                    : "");
            progress = queue.size() / (double) Math.max(1, rules.minPlayers());
            if (!DailyGameRegistry.hasEnoughQueueGroups(queue.game(), queue.groupCount()))
                progress = Math.min(progress, 0.95D);
        }
        BossBar bar =
                waitingBars.computeIfAbsent(
                        queue.game(),
                        ignored -> Bukkit.createBossBar("", BarColor.YELLOW, BarStyle.SOLID));
        bar.setTitle(LegacyText.translateColorCodes(title));
        bar.setProgress(Math.max(0D, Math.min(1D, progress)));
        for (Player current : List.copyOf(bar.getPlayers()))
            if (!viewers.contains(current.getUniqueId())) bar.removePlayer(current);
        for (UUID viewer : viewers) {
            Player online = Bukkit.getPlayer(viewer);
            if (online != null) bar.addPlayer(online);
        }
    }

    public void clearWaitingBar(GameTypeEnum game) {
        BossBar removed = waitingBars.remove(game);
        if (removed != null) removed.removeAll();
    }
}
