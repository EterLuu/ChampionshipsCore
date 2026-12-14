package ink.ziip.championshipscore.api.daily;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.model.ServerMode;
import ink.ziip.championshipscore.api.game.presence.ActorPresence;
import ink.ziip.championshipscore.api.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.api.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.DailyMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.logging.LogText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Public-play orchestration. Existing game instances remain the authority for game rules. */
public final class DailyManager extends BaseManager {
    /** Disconnect grace period for DAILY participants. */
    static final long DISCONNECT_GRACE_MILLIS = 60_000L;

    private final Map<GameTypeEnum, DailyGameAdapter> adapters;
    private final Map<GameTypeEnum, DailyQueue> queues = new EnumMap<>(GameTypeEnum.class);

    private ActorPresenceRegistry presence() {
        return plugin.getGameManager().presence();
    }

    private final DailySessionRegistry sessions = new DailySessionRegistry();
    private final DailyStarts starts;
    private final DailyLobbyDisplay display;

    public DailyLobbyDisplay display() {
        return display;
    }

    private final DailyPartyManager partyManager = new DailyPartyManager(this);
    private final DailyListener listener;
    private final DailyStatsManager statsManager;
    private final PlayerIsolationService isolationService;
    private final DailyBingoVoteController bingoVote;
    private volatile ServerMode serverMode = ServerMode.CHAMPIONSHIP;
    private BukkitTask tickTask;

    public DailyManager(ChampionshipsCore plugin, DailyStatsManager statsManager) {
        super(plugin);
        adapters = DailyGameRegistry.create(plugin);
        starts = new DailyStarts(plugin, this, sessions);
        display = new DailyLobbyDisplay(plugin, this);
        listener = new DailyListener(plugin, this);
        this.statsManager = statsManager;
        isolationService = new PlayerIsolationService(plugin);
        bingoVote = new DailyBingoVoteController(plugin, this);
    }

    @Override
    public void load() {
        serverMode = ServerMode.parse(CCConfig.MODE);
        for (GameTypeEnum game : enabledGames()) queues.put(game, new DailyQueue(game));
        listener.register();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, (Runnable) this::tick, 20L, 20L);
        rebuildSnapshots();
        for (Player player : Bukkit.getOnlinePlayers()) syncLobbyItem(player);
    }

    @Override
    public void unload() {
        if (tickTask != null) tickTask.cancel();
        tickTask = null;
        starts.cancelPendingStarts();
        display.closeOpenMenus();
        listener.unRegister();
        for (DailySession session : sessions.active()) cleanup(session);
        queues.clear();
        for (UUID id : presence().queuedPlayers()) presence().leaveQueue(id, queuedGame(id));
        display.clear();
        partyManager.clear();
        isolationService.clear();
        plugin.getTeamManager().restoreDailyLobbyIdentities();
        for (Player player : Bukkit.getOnlinePlayers()) DailyLobbyItem.take(player);
    }

    public ServerMode serverMode() {
        return serverMode;
    }

    public boolean isDailyLobby() {
        return serverMode == ServerMode.DAILY;
    }

    public DailyPartyManager partyManager() {
        return partyManager;
    }

    public DailyStatsManager statsManager() {
        return statsManager;
    }

    public PlayerIsolationService isolation() {
        return isolationService;
    }

    DailyBingoVoteController bingoVote() {
        return bingoVote;
    }

    public @NotNull java.util.concurrent.CompletionStage<
                    ink.ziip.championshipscore.protocol.BingoVariantRules>
            beginBingoVote(@NotNull List<ChampionshipTeam> teams) {
        return bingoVote.begin(teams);
    }

    boolean reopenBingoVote(@NotNull Player player) {
        return bingoVote.reopen(player);
    }

    public synchronized void switchMode(@NotNull ServerMode next) {
        if (serverMode == next) return;
        serverMode = next;
        CCConfig.MODE = next.name();
        plugin.getConfigurationManager().getCCConfig().saveOptions();
        if (next == ServerMode.CHAMPIONSHIP)
            clearQueues(DailyMessages.DAILY_QUEUE_CLEAR_CHAMPIONSHIP);
        if (next != ServerMode.DAILY) display.closeOpenMenus();
        for (Player player : Bukkit.getOnlinePlayers()) syncLobbyItem(player);
        rebuildSnapshots();
        if (plugin.getSidebarManager() != null) plugin.getSidebarManager().invalidateAll();
    }

    /** Applies hot-reloadable DAILY mode/rules without re-registering its listener or tick task. */
    public synchronized void reloadConfiguration() {
        ServerMode configuredMode = ServerMode.parse(CCConfig.MODE);
        Set<GameTypeEnum> configuredGames = enabledGames();
        boolean gamesChanged = !queues.keySet().equals(configuredGames);
        if (gamesChanged) {
            clearQueues(DailyMessages.DAILY_QUEUE_CLEAR_RELOAD);
            queues.clear();
            for (GameTypeEnum game : configuredGames) queues.put(game, new DailyQueue(game));
        }
        if (serverMode != configuredMode) {
            serverMode = configuredMode;
            if (configuredMode == ServerMode.CHAMPIONSHIP)
                clearQueues(DailyMessages.DAILY_QUEUE_CLEAR_CHAMPIONSHIP);
            if (configuredMode != ServerMode.DAILY) display.closeOpenMenus();
        }
        rebuildSnapshots();
        for (Player player : Bukkit.getOnlinePlayers()) syncLobbyItem(player);
    }

    public Set<GameTypeEnum> enabledGames() {
        EnumSet<GameTypeEnum> enabled = EnumSet.noneOf(GameTypeEnum.class);
        List<String> configured =
                CCConfig.DAILY_ENABLED_GAMES == null ? List.of() : CCConfig.DAILY_ENABLED_GAMES;
        for (String name : configured) {
            if (name == null) continue;
            for (GameTypeEnum game : adapters.keySet()) {
                if (game.name().equalsIgnoreCase(name.trim())
                        && plugin.getGameManager().isGameEnabled(game)) {
                    enabled.add(game);
                }
            }
        }
        return Set.copyOf(enabled);
    }

    public @Nullable DailyRules rules(GameTypeEnum game) {
        if (!enabledGames().contains(game)) return null;
        return plugin.getConfigurationManager().getCCConfig().dailyGame(game).rules();
    }

    /** Serializes Party selection and queue migration. Any member may call this method. */
    public synchronized boolean selectGame(@NotNull Player requester, @NotNull GameTypeEnum game) {
        if (!isDailyLobby()) {
            message(requester, DailyMessages.DAILY_UNAVAILABLE);
            return false;
        }
        if (inEditorOrTest(requester.getUniqueId())) {
            message(requester, DailyMessages.DAILY_ALREADY_PLAYING);
            return false;
        }
        if (game == GameTypeEnum.Bingo && reopenBingoVote(requester)) return true;
        DailyRules targetRules = rules(game);
        DailyQueue target = queues.get(game);
        if (targetRules == null || target == null) {
            message(requester, DailyMessages.DAILY_GAME_UNAVAILABLE);
            return false;
        }

        DailyParty party = partyManager.getParty(requester.getUniqueId());
        Set<UUID> joining = party == null ? Set.of(requester.getUniqueId()) : party.members();
        UUID groupId = party == null ? requester.getUniqueId() : party.id();
        int partyLimit =
                game == GameTypeEnum.LaserShowdown
                        ? targetRules.maxPlayers()
                        : targetRules.teamSize();
        if (joining.size() > partyLimit) {
            message(
                    requester,
                    replace(
                            DailyMessages.DAILY_PARTY_TOO_LARGE,
                            "%limit%",
                            Integer.toString(partyLimit)));
            return false;
        }
        for (UUID uuid : joining) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null
                    || inEditorOrTest(uuid)
                    || plugin.getGameManager().hasParticipantAssignment(uuid)) {
                message(requester, DailyMessages.DAILY_PARTY_MEMBER_UNAVAILABLE);
                return false;
            }
        }

        GameTypeEnum previousGame = queuedGame(requester.getUniqueId());
        if (previousGame == game && joining.stream().allMatch(uuid -> queuedGame(uuid) == game)) {
            message(
                    requester,
                    replace(DailyMessages.DAILY_ALREADY_QUEUED, "%game%", game.toString()));
            return true;
        }
        if (!target.canAdd(joining, targetRules)) {
            message(requester, DailyMessages.DAILY_QUEUE_UNAVAILABLE);
            return false;
        }

        DailyQueue previous = previousGame == null ? null : queues.get(previousGame);
        if (previous != null) {
            starts.cancelPendingGroup(previousGame, requester.getUniqueId());
            previous.removePlayer(requester.getUniqueId());
        }

        boolean added = target.add(groupId, joining, targetRules);
        if (added) for (UUID id : joining) plugin.getGameManager().removeSpectator(id);
        if (!added || !presence().queue(joining, game)) {
            if (added) target.removeGroup(groupId);
            if (previous != null) {
                DailyRules previousRules = rules(previousGame);
                if (previousRules != null) previous.add(groupId, joining, previousRules);
            }
            message(requester, DailyMessages.DAILY_QUEUE_MIGRATION_FAILED);
            return false;
        }
        if (party != null) party.select(game);
        for (UUID uuid : joining) {

            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                prepareWaitingPlayer(player);
                message(
                        player,
                        replace(
                                DailyMessages.DAILY_QUEUE_SELECTED,
                                "%player%",
                                requester.getName(),
                                "%game%",
                                game.toString()));
            }
        }
        rebuildSnapshots();
        refreshOpenPartyMenus(joining);
        if (plugin.getSidebarManager() != null) plugin.getSidebarManager().invalidateAll();
        return true;
    }

    public synchronized boolean leaveQueue(UUID player, boolean notify) {
        GameTypeEnum game = queuedGame(player);
        if (game == null) {
            var actor = presence().presenceOf(player);
            if (!actor.competitor()
                    || actor.mode() != GameRunMode.DAILY
                    || !awaitingQueueCommit(actor.area(), player)) return false;
            game = actor.area().getGameTypeEnum();
        }
        starts.cancelPendingGroup(game, player);
        DailyQueue queue = queues.get(game);
        Set<UUID> removed = queue == null ? Set.of(player) : queue.removePlayer(player);
        if (removed.isEmpty()) removed = Set.of(player);
        for (UUID uuid : removed) {
            presence().leaveQueue(uuid, game);
            if (notify) {
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) message(online, DailyMessages.DAILY_QUEUE_LEFT);
            }
            Player online = Bukkit.getPlayer(uuid);
            if (online != null) syncLobbyItem(online);
        }
        if (queue != null) display.refreshWaitingBar(queue, rules(game));
        rebuildSnapshots();
        return true;
    }

    /** Leaves either matchmaking or the live free-play session; Parties are always indivisible. */
    public synchronized boolean leavePlay(@NotNull UUID requester) {
        if (leaveQueue(requester, true)) return true;
        DailySession session = sessions.get(requester);
        if (session == null) return false;
        Set<UUID> leaving = leaveGroup(session, requester);
        return detachActivePlayers(session, leaving, true);
    }

    /** Applies a leave request originating on the remote Bingo worker. */
    public synchronized @NotNull Set<UUID> leaveActiveFromRemote(
            @NotNull BaseGameInstance instance, @NotNull UUID requester) {
        DailySession session = sessions.get(instance);
        if (session == null || sessions.get(requester) != session) return Set.of();
        Set<UUID> leaving = leaveGroup(session, requester);
        return detachActivePlayers(session, leaving, false) ? leaving : Set.of();
    }

    private Set<UUID> leaveGroup(DailySession session, UUID requester) {
        DailyParty party = partyManager.getParty(requester);
        Set<UUID> candidates = party == null ? Set.of(requester) : party.members();
        Set<UUID> leaving = new LinkedHashSet<>(candidates);
        leaving.retainAll(session.players());
        return Set.copyOf(leaving);
    }

    private boolean detachActivePlayers(
            DailySession session, Set<UUID> leaving, boolean notifyRemote) {
        if (!sessions.detach(session, leaving)) return false;
        for (ChampionshipTeam team : session.teams())
            plugin.getTeamManager().removeTransientMembers(team, leaving);
        if (session.instance() instanceof BaseMultiTeamGameInstance multiTeam)
            multiTeam.removeRuntimePlayers(leaving);
        plugin.getGameManager().releaseInstancePlayers(session.instance(), leaving);
        for (UUID uuid : leaving) {
            isolationService.detach(uuid, session);
            Player online = Bukkit.getPlayer(uuid);
            if (online != null) syncLobbyItem(online);
        }
        Set<UUID> notifyTargets = new LinkedHashSet<>(leaving);
        notifyTargets.addAll(session.players());
        broadcast(
                notifyTargets,
                replace(
                        DailyMessages.DAILY_PLAY_LEFT,
                        "%players%",
                        Integer.toString(leaving.size())));
        rebuildSnapshots();

        if (session.instance().isRemoteExecution()) {
            if (notifyRemote) session.instance().remoteDriver().removeDailyPlayers(leaving);
        } else if (session.isEmpty()) {
            // No player remains to receive a result, including during a partial start.
            session.instance()
                    .abortAndReset()
                    .whenComplete(
                            (restored, failure) ->
                                    onMain(
                                            () -> {
                                                if (failure != null
                                                        || !Boolean.TRUE.equals(restored))
                                                    plugin.getLogger()
                                                            .log(
                                                                    java.util.logging.Level.SEVERE,
                                                                    "DAILY arena reset failed: "
                                                                            + session.matchId(),
                                                                    failure);
                                                cleanup(session);
                                            }));
        }
        return true;
    }

    synchronized void pauseParty(DailyParty party, String reason) {
        UUID member = party.members().stream().findFirst().orElse(null);
        if (member == null || !leaveQueue(member, false)) return;
        broadcast(party.members(), reason);
    }

    private boolean isRemoteParticipant(UUID player) {
        var actor = presence().presenceOf(player);
        return actor.competitor() && actor.area().isRemoteExecution();
    }

    public void handleQuit(UUID player) {
        DailySession session = sessions.get(player);
        if (session != null) {
            if (session.instance().isRemoteExecution()) return;
            session.disconnect(player, System.currentTimeMillis());
            String name = plugin.getPlayerManager().getPlayerName(player);
            if (name != null) {
                Set<UUID> others = new LinkedHashSet<>(session.players());
                others.remove(player);
                broadcast(
                        others, MessageConfig.codeText("ux-p0.daily-teammate-disconnected", name));
            }
        } else if (isRemoteParticipant(player)) {
            // The worker owns presence from reservation through the return transfer.
            return;
        }
        if (partyManager.getParty(player) == null) leaveQueue(player, false);
        else
            Bukkit.getScheduler()
                    .runTask(
                            plugin,
                            () -> {
                                if (Bukkit.getPlayer(player) == null)
                                    partyManager.handleOffline(player);
                            });
    }

    public void handleJoin(UUID player) {
        DailySession session = sessions.get(player);
        boolean reconnectedToSession = session != null && !session.instance().isRemoteExecution();
        if (reconnectedToSession) {
            session.reconnect(player);
            String name = plugin.getPlayerManager().getPlayerName(player);
            if (name != null) {
                Set<UUID> others = new LinkedHashSet<>(session.players());
                others.remove(player);
                broadcast(others, MessageConfig.codeText("ux-p0.daily-teammate-reconnected", name));
            }
        }
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            rebuildSnapshots();
                            Player online = Bukkit.getPlayer(player);
                            if (online != null) {
                                syncLobbyIdentity(online);
                                syncLobbyItem(online);
                                if (reconnectedToSession) {
                                    CoreMessages.sendActionBar(
                                            online,
                                            MessageConfig.codeText("ux-p0.daily-rejoin-active"));
                                }
                                if (plugin.getSidebarManager() != null)
                                    plugin.getSidebarManager().invalidate(online);
                            }
                        });
    }

    /** Covers a pending queue start too, until the group is committed to its session. */
    public boolean ownsPlayer(UUID player) {
        var actor = presence().presenceOf(player);
        return actor.queuedGame() != null
                || actor.competitor() && actor.mode() == GameRunMode.DAILY;
    }

    public boolean isQueued(UUID player) {
        return queuedGame(player) != null;
    }

    public boolean isSelected(UUID player, GameTypeEnum game) {
        return queuedGame(player) == game;
    }

    public int queueSize(GameTypeEnum game) {
        DailyQueue queue = queues.get(game);
        return queue == null ? 0 : queue.size();
    }

    public int queueCountdown(GameTypeEnum game) {
        DailyQueue queue = queues.get(game);
        return queue == null ? -1 : queue.countdown();
    }

    public boolean isGameRunning(@NotNull GameTypeEnum game) {
        return sessions.active().stream().anyMatch(session -> session.game() == game);
    }

    public int activeSessionCount(@NotNull GameTypeEnum game) {
        return (int) sessions.active().stream().filter(session -> session.game() == game).count();
    }

    public int availableSlotCount(@NotNull GameTypeEnum game) {
        DailyGameAdapter adapter = adapters.get(game);
        return adapter == null || starts.pending(game) ? 0 : Math.max(0, adapter.availableSlots());
    }

    public @Nullable DailySession activeSession(@NotNull GameTypeEnum game) {
        return sessions.active().stream()
                .filter(session -> session.game() == game)
                .min(Comparator.comparingLong(DailySession::startedAtMillis))
                .orElse(null);
    }

    public @Nullable DailySession session(UUID player) {
        return sessions.get(player);
    }

    public @Nullable DailySession session(BaseGameInstance instance) {
        return sessions.get(instance);
    }

    public void attachSpectator(BaseGameInstance instance, UUID player) {
        DailySession session = sessions.get(instance);
        if (session != null) isolationService.attach(player, session.matchId());
    }

    public void detachSpectator(UUID player) {
        isolationService.detach(player);
    }

    Set<String> knownMaps(GameTypeEnum game, DailyStatsSnapshot snapshot) {
        Set<String> maps = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        var manager = plugin.getGameManager().getAreaManager(game);
        if (manager != null) maps.addAll(manager.getAreaNameList());
        maps.addAll(snapshot.recordMaps(game));
        return Set.copyOf(maps);
    }

    /** Whether a player is currently eligible to receive the lobby entry item or join a party. */
    boolean canJoinParty(@NotNull UUID player) {
        return Bukkit.getPlayer(player) != null && !isQueued(player) && availableInLobby(player);
    }

    private boolean availableInLobby(UUID player) {
        var actor = presence().presenceOf(player);
        return isDailyLobby()
                && (actor.role() == ActorPresence.Role.LOBBY_IDLE || actor.queuedGame() != null)
                && !plugin.getGameManager().reservedOutsideMatch(player);
    }

    /** Stable Party-menu state; {@code null} means the player can currently be invited. */
    @Nullable
    PartyUnavailableReason partyUnavailableReason(@NotNull UUID player) {
        if (Bukkit.getPlayer(player) == null) return PartyUnavailableReason.OFFLINE;
        if (inEditorOrTest(player)) return PartyUnavailableReason.IN_GAME;
        if (partyManager.getParty(player) != null) return PartyUnavailableReason.IN_PARTY;
        if (isQueued(player)) return PartyUnavailableReason.QUEUED;
        var actor = presence().presenceOf(player);
        if (actor.competitor()) return PartyUnavailableReason.IN_GAME;
        if (actor.external()) return PartyUnavailableReason.SPECTATING;
        if (plugin.getGameManager().hasParticipantAssignment(player))
            return PartyUnavailableReason.SETTLING;
        return isDailyLobby() ? null : PartyUnavailableReason.MODE_CLOSED;
    }

    /** Reasons are used directly as Party-menu item states; text remains in gui.yml. */
    enum PartyUnavailableReason {
        OFFLINE("offline"),
        IN_PARTY("in-party"),
        QUEUED("queued"),
        IN_GAME("in-game"),
        SPECTATING("spectating"),
        SETTLING("settling"),
        MODE_CLOSED("mode-closed");

        private final String state;

        PartyUnavailableReason(@NotNull String state) {
            this.state = state;
        }

        @NotNull
        String state() {
            return state;
        }
    }

    private boolean canReceiveLobbyItem(@NotNull Player player) {
        return availableInLobby(player.getUniqueId());
    }

    /** Reconciles lobby-owned presentation after another lifecycle takes or releases a player. */
    public void syncLobbyItem(@NotNull Player player) {
        syncLobbyIdentity(player);
        if (canReceiveLobbyItem(player)) {
            if (!DailyLobbyItem.give(player))
                message(player, DailyMessages.DAILY_LOBBY_ITEM_NO_SPACE);
        } else {
            DailyLobbyItem.take(player);
        }
    }

    boolean isPartyInSession(@NotNull DailyParty party) {
        return party.members().stream().anyMatch(id -> sessions.get(id) != null);
    }

    private void tick() {
        for (DailyQueue queue : List.copyOf(queues.values())) tick(queue);
        for (DailySession session : sessions.active()) {
            if (session.instance().getGameStageEnum() == GameStageEnum.WAITING) cleanup(session);
            else processDisconnectedPlayers(session);
        }
        rebuildSnapshots();
        for (Player player : Bukkit.getOnlinePlayers()) syncLobbyIdentity(player);
        display.refreshOpenMenus();
    }

    /** Applies the 60-second reconnect grace period to active DAILY participants. */
    private void processDisconnectedPlayers(DailySession session) {
        var instance = session.instance();
        if (session.isEmpty()
                || session.settling()
                || instance.getGameStageEnum() == GameStageEnum.END) return;
        long now = System.currentTimeMillis();
        if (instance.isRemoteExecution()) {
            if (session.abandoned(instance.remoteDriver().allParticipantsOffline(), now))
                instance.remoteDriver().abortDailyDisconnected();
            return;
        }
        Set<UUID> players = session.players();
        Set<UUID> offline = new LinkedHashSet<>();
        for (UUID id : players) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) offline.add(id);
        }
        if (session.abandoned(offline.size() == players.size(), now)) {
            detachActivePlayers(session, players, false);
        } else if (offline.size() < players.size()) {
            Set<UUID> expired = session.expired(offline, now);
            if (!expired.isEmpty()) detachActivePlayers(session, expired, true);
        }
    }

    private void tick(DailyQueue queue) {
        if (starts.pending(queue.game())) return;
        for (UUID uuid : queue.players()) {
            if (Bukkit.getPlayer(uuid) == null
                    || inEditorOrTest(uuid)
                    || plugin.getGameManager().hasParticipantAssignment(uuid)) {
                DailyParty party = partyManager.getParty(uuid);
                if (party != null) pauseParty(party, DailyMessages.DAILY_QUEUE_PAUSED_MEMBER);
                else leaveQueue(uuid, false);
            }
        }
        if (!isDailyLobby()) {
            queue.countdown(-1);
            display.clearWaitingBar(queue.game());
            return;
        }
        DailyRules rules = rules(queue.game());
        if (availableSlotCount(queue.game()) <= 0) {
            queue.countdown(-1);
            display.refreshWaitingBar(queue, rules);
            return;
        }
        if (rules == null
                || queue.size() < rules.minPlayers()
                || !DailyGameRegistry.hasEnoughQueueGroups(queue.game(), queue.groupCount())) {
            queue.countdown(-1);
            display.refreshWaitingBar(queue, rules);
            return;
        }
        if (queue.countdown() < 0) {
            queue.countdown(rules.countdownSeconds());
            broadcast(
                    queue.players(),
                    replace(
                            DailyMessages.DAILY_QUEUE_READY,
                            "%game%",
                            queue.game().toString(),
                            "%time%",
                            Integer.toString(rules.countdownSeconds())));
            display.refreshWaitingBar(queue, rules);
            return;
        }
        int next = queue.countdown() - 1;
        queue.countdown(next);
        if (next == 10)
            broadcast(
                    queue.players(),
                    replace(
                            DailyMessages.DAILY_QUEUE_COUNTDOWN,
                            "%game%",
                            queue.game().toString(),
                            "%time%",
                            Integer.toString(next)));
        else if (next >= 1 && next <= 5) {
            String bar =
                    replace(
                            DailyMessages.DAILY_QUEUE_COUNTDOWN,
                            "%game%",
                            queue.game().toString(),
                            "%time%",
                            Integer.toString(next));
            for (UUID viewer : queue.players()) {
                Player online = Bukkit.getPlayer(viewer);
                if (online != null) {
                    CoreMessages.sendActionBar(online, bar);
                    if (next <= 3) {
                        try {
                            online.playSound(
                                    online.getLocation(),
                                    org.bukkit.Sound.BLOCK_NOTE_BLOCK_HAT,
                                    0.45F,
                                    1.2F);
                        } catch (LinkageError | RuntimeException ignored) {
                            // Headless unit test harnesses without Bukkit's sound registry.
                        }
                    }
                }
            }
        }
        display.refreshWaitingBar(queue, rules);
        if (next <= 0) starts.start(queue, rules, adapters.get(queue.game()));
    }

    void onMain(Runnable action) {
        if (Bukkit.isPrimaryThread()) action.run();
        else if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, action);
    }

    boolean currentQueue(DailyQueue queue) {
        return isDailyLobby() && queues.get(queue.game()) == queue;
    }

    void assigned(
            DailySession session,
            DailyQueue queue,
            DailyRules rules,
            DailyGameAdapter.StartResult started,
            Set<UUID> players) {
        isolationService.register(session);
        for (UUID player : players) {
            presence().leaveQueue(player, queue.game());
            Player online = Bukkit.getPlayer(player);
            if (online != null) syncLobbyItem(online);
        }
        broadcast(
                players,
                replace(
                        DailyMessages.DAILY_MATCH_ASSIGNED,
                        "%map%",
                        started.map(),
                        "%instance%",
                        Integer.toString(started.instance().getCopyIndex() + 1)));
        display.refreshWaitingBar(queue, rules);
        rebuildSnapshots();
    }

    /** Receives the normal game end event; formal/GAME instances are ignored. */
    public void finish(@NotNull BaseGameInstance instance) {
        if (instance.getRunMode() != GameRunMode.DAILY) return;
        DailySession session = sessions.get(instance);
        if (session == null) return;
        statsManager.recordMatch(session, instance.getPlayerPointsSnapshot());
    }

    /** Releases a DAILY reservation that failed before it could emit the normal end event. */
    public synchronized void abort(@NotNull BaseGameInstance instance) {
        DailySession session = sessions.get(instance);
        if (session == null) return;
        broadcast(session.players(), DailyMessages.DAILY_MATCH_ABORTED);
        cleanup(session);
    }

    private void cleanup(DailySession session) {
        if (!sessions.release(session)) return;
        Set<UUID> players = session.players();
        plugin.getLogger()
                .info(
                        LogText.formatModuleLog(
                                "Daily",
                                MessageConfig.codeText("daily-manager.cleanup-1"),
                                "game=" + session.game() + " players=" + players.size()));
        isolationService.unregister(session);
        plugin.getTeamManager().removeTransientTeams(session.teams());
        rebuildSnapshots();
        for (UUID uuid : players) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) syncLobbyItem(player);
        }
    }

    /** Release the roster and transient teams before the empty arena begins its own reset. */
    public void releaseSession(@NotNull BaseGameInstance instance) {
        DailySession session = sessions.get(instance);
        if (session != null) cleanup(session);
    }

    private void clearQueues(String reason) {
        starts.cancelPendingStarts();
        Set<UUID> players = presence().queuedPlayers();
        queues.values().forEach(queue -> players.addAll(queue.players()));
        for (UUID player : List.copyOf(players)) leaveQueue(player, false);
        broadcast(players, reason);
        queues.values().forEach(queue -> queue.countdown(-1));
    }

    private void prepareWaitingPlayer(Player player) {

        // Preserve the position of players already in the lobby.
        Location lobby = CCConfig.LOBBY_LOCATION;
        if (lobby != null
                && lobby.getWorld() != null
                && !player.getWorld().equals(lobby.getWorld())) {
            player.teleport(TeleportPositions.getScatteredLobbyLocation(lobby, player));
        }
        player.setGameMode(GameMode.ADVENTURE);
        syncLobbyItem(player);
    }

    private void syncLobbyIdentity(@NotNull Player player) {
        boolean neutralLobbyIdentity =
                isDailyLobby()
                        && !inEditorOrTest(player.getUniqueId())
                        && sessions.get(player.getUniqueId()) == null
                        && !plugin.getGameManager().hasParticipantAssignment(player.getUniqueId());
        if (neutralLobbyIdentity) plugin.getTeamManager().applyDailyLobbyIdentity(player);
        else plugin.getTeamManager().clearDailyLobbyIdentity(player);
    }

    private boolean inEditorOrTest(UUID uuid) {
        if (presence().presenceOf(uuid).editor() != null) return true;
        var tests = plugin.getTestSessionManager();
        return tests != null && tests.ownsRosterMember(uuid);
    }

    public GameTypeEnum queuedGame(UUID id) {
        return presence().presenceOf(id).queuedGame();
    }

    private void rebuildSnapshots() {
        Set<UUID> known = presence().queuedPlayers();
        known.addAll(sessions.players());
        for (Player player : Bukkit.getOnlinePlayers()) known.add(player.getUniqueId());
        display.rebuild(known);
    }

    private void refreshOpenPartyMenus(Set<UUID> players) {
        display.refreshOpenMenus();
    }

    void broadcastDaily(Set<UUID> players, String text) {
        broadcast(players, text);
    }

    private void broadcast(Set<UUID> players, String text) {
        for (UUID uuid : players) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) message(player, text);
        }
    }

    void message(UUID player, String text) {
        Player online = Bukkit.getPlayer(player);
        if (online != null) message(online, text);
    }

    void message(Player player, String text) {
        player.sendMessage(LegacyText.translateColorCodes(CoreMessages.dailyMessage(text)));
    }

    public String modeDisplay() {
        return serverMode == ServerMode.DAILY
                ? DailyMessages.DAILY_MODE_FREE_PLAY
                : DailyMessages.DAILY_MODE_CHAMPIONSHIP;
    }

    static String replace(String value, String... pairs) {
        String result = value == null ? "" : value;
        for (int index = 0; index + 1 < pairs.length; index += 2)
            result = result.replace(pairs[index], pairs[index + 1]);
        return result;
    }

    /** Only the uncommitted FIFO groups may resume queueing after a failed reservation. */
    public Set<UUID> pendingQueuePlayers(BaseGameInstance instance) {
        var queue = queues.get(instance.getGameTypeEnum());
        return queue == null || sessions.get(instance) != null ? Set.of() : queue.players();
    }

    private boolean awaitingQueueCommit(BaseGameInstance instance, UUID player) {
        var queue = queues.get(instance.getGameTypeEnum());
        return queue != null && sessions.get(instance) == null && queue.contains(player);
    }
}
