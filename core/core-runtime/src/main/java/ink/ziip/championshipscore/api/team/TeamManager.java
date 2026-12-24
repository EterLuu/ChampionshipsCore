package ink.ziip.championshipscore.api.team;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.MainCommand;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.database.team.TeamDaoImpl;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.player.entry.PlayerIdentityMigrationResult;
import ink.ziip.championshipscore.core.player.identity.PlayerUuidLookupException;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.redis.sync.DatabaseSyncDomain;
import ink.ziip.championshipscore.core.schedule.FormalMapAudit;
import ink.ziip.championshipscore.core.team.entry.FormalTeamSnapshot;
import ink.ziip.championshipscore.core.team.entry.TeamImportEntry;
import ink.ziip.championshipscore.core.team.entry.TeamMemberEntry;
import ink.ziip.championshipscore.core.util.concurrent.LifecycleTasks;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamOverlay;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamService;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;

public class TeamManager extends BaseManager {
    public enum TeamDeletionResult {
        DELETED,
        NOT_FOUND,
        ACTIVE,
        FAILED
    }

    public enum MemberAddResult {
        ADDED,
        INVALID_PLAYER_NAME,
        TEAM_NOT_FOUND,
        TEAM_FULL,
        TEAM_ACTIVE,
        OPERATION_IN_PROGRESS,
        PLAYER_NOT_FOUND,
        PROFILE_SERVICE_UNAVAILABLE,
        IDENTITY_CONFLICT,
        ALREADY_MEMBER,
        DATABASE_ERROR
    }

    private static final String DAILY_LOBBY_TEAM_ID = "ccd_lobby";
    private static final long[] RECONCILE_RETRY_TICKS = {20L, 100L, 300L};

    /** Advances whenever the database roster may differ from what an earlier query returned. */
    private final AtomicLong rosterEpoch = new AtomicLong();

    private final AtomicLong rosterReads = new AtomicLong();

    // Server thread only.
    private long appliedRosterRead;
    private boolean reconcileRunning;
    private boolean reconcileAgain;
    private boolean reconcileOnRelease;

    public void retryDeferredRoster() {
        if (!reconcileOnRelease) return;
        reconcileOnRelease = false;
        requestReconcile();
    }

    private final ConcurrentHashMap<UUID, ChampionshipTeam> formalTeamByPlayer =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ChampionshipTeam> cachedTeams =
            new ConcurrentHashMap<>();

    /**
     * Match-scoped teams used by DAILY runs. They never enter {@link #cachedTeams} or the database.
     */
    private final ConcurrentHashMap<UUID, ChampionshipTeam> transientTeamByPlayer =
            new ConcurrentHashMap<>();

    // DAILY and TEST own the exact team instance, even when several runs use the same colour.
    private final Set<ChampionshipTeam> transientTeams = newTransientTeamRegistry();
    private volatile boolean replacingRoster;
    private final Set<String> pendingTeamNames = ConcurrentHashMap.newKeySet();
    private final Set<String> pendingTeamColors = ConcurrentHashMap.newKeySet();
    private final Set<String> pendingMemberNames = ConcurrentHashMap.newKeySet();
    private final Set<Integer> pendingTeamIds = ConcurrentHashMap.newKeySet();
    private final LifecycleTasks teamTasks = new LifecycleTasks("cc-team-database", 1024);
    private final TeamDaoImpl teamDaoImpl;
    private final BukkitScheduler scheduler;
    private final NativeTeamService nativeTeams;
    private final NativeTeamOverlay transientNativeTeams;
    private final NativeTeamOverlay dailyLobbyNativeTeam;
    private final Scoreboard scoreboard;

    static Set<ChampionshipTeam> newTransientTeamRegistry() {
        return Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    public TeamManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
        teamDaoImpl = new TeamDaoImpl(championshipsCore);
        nativeTeams = NativeTeamService.mainScoreboard();
        transientNativeTeams = nativeTeams.newOverlay();
        dailyLobbyNativeTeam = nativeTeams.newOverlay();
        scoreboard = nativeTeams.scoreboard();
        scheduler = championshipsCore.getServer().getScheduler();
    }

    public CompletionStage<Boolean> addTeam(
            @NotNull String name, @NotNull String colorName, @NotNull String colorCode) {
        if (name.isBlank()
                || name.length() > 64
                || name.chars().anyMatch(Character::isISOControl)
                || Arrays.stream(TeamColors.names()).noneMatch(colorName::equalsIgnoreCase))
            return CompletableFuture.completedFuture(false);
        String key = name.toLowerCase(Locale.ROOT);
        String color = colorName.toLowerCase(Locale.ROOT);
        return edit(
                false,
                () -> {
                    if (pendingTeamNames.contains(key)
                            || pendingTeamColors.contains(color)
                            || cachedTeams.values().stream()
                                    .anyMatch(
                                            team ->
                                                    team.getName().equalsIgnoreCase(name)
                                                            || team.getColorName()
                                                                    .equalsIgnoreCase(colorName)))
                        return false;
                    pendingTeamNames.add(key);
                    pendingTeamColors.add(color);
                    return true;
                },
                () -> {
                    pendingTeamNames.remove(key);
                    pendingTeamColors.remove(color);
                },
                work ->
                        work.write(
                                () -> teamDaoImpl.addTeam(name, colorName, colorCode),
                                id -> {
                                    if (id < 0) return false;
                                    var created =
                                            new FormalTeamSnapshot(
                                                    id, name, colorName, colorCode, Map.of(),
                                                    Set.of());
                                    cachedTeams.put(name, createFormalTeam(created));
                                    publishTeamChange("team-created");
                                    return true;
                                }));
    }

    /**
     * Replaces the formal roster. {@code resetScores} also ends the current score epoch; otherwise
     * team ids, valid points and game order are kept and only the roster changes.
     */
    public CompletionStage<Boolean> replaceFormalTeams(
            @NotNull List<TeamImportEntry> teams, boolean resetScores) {
        var roster = List.copyOf(teams);
        return edit(
                false,
                () -> {
                    if (!pendingTeamNames.isEmpty()
                            || !pendingTeamIds.isEmpty()
                            || cachedTeams.values().stream()
                                    .anyMatch(plugin.getGameManager()::isTeamInUse)) return false;
                    replacingRoster = true;
                    return true;
                },
                () -> replacingRoster = false,
                work ->
                        work.token
                                .supply(() -> teamDaoImpl.replaceAllTeams(roster, resetScores))
                                .thenCompose(
                                        replaced ->
                                                replaced
                                                        ? publishImport(work, roster)
                                                        : CompletableFuture.completedFuture(
                                                                false)));
    }

    private CompletionStage<Boolean> publishImport(TeamEdit work, List<TeamImportEntry> roster) {
        return refreshFormalTeams(work.token)
                .thenCompose(ignored -> work.onMain(() -> importCoverage(roster).complete()))
                .thenCompose(
                        complete ->
                                complete
                                        ? CompletableFuture.completedFuture(null)
                                        : refreshFormalTeams(work.token))
                .thenCompose(ignored -> plugin.getRankManager().refreshFromDatabase())
                .thenCompose(
                        ignored ->
                                work.onMain(
                                        () -> {
                                            logImportCoverage(importCoverage(roster));
                                            publishTeamChange("event-teams-imported");
                                            FormalMapAudit.run(plugin);
                                            return true;
                                        }));
    }

    /**
     * How much of an imported roster the running server recognises.
     *
     * @param online imported players connected to this server
     * @param missing imported names without a formal team
     */
    public record ImportCoverage(int expected, int online, List<String> missing) {
        public ImportCoverage {
            missing = List.copyOf(missing);
        }

        public int present() {
            return expected - missing.size();
        }

        public boolean complete() {
            return missing.isEmpty();
        }
    }

    public ImportCoverage importCoverage(@NotNull List<TeamImportEntry> roster) {
        int expected = 0, online = 0;
        var missing = new ArrayList<String>();
        for (var entry : roster) {
            for (var member : entry.members()) {
                expected++;
                if (Bukkit.getPlayer(member.uuid()) != null) online++;
                var team = getFormalTeamByPlayer(member.uuid());
                if (team == null || !team.getName().equals(entry.name()))
                    missing.add(member.username());
            }
        }
        return new ImportCoverage(expected, online, missing);
    }

    private void logImportCoverage(ImportCoverage coverage) {
        String summary =
                "Imported roster is live for "
                        + coverage.present()
                        + "/"
                        + coverage.expected()
                        + " players, online="
                        + coverage.online();
        if (coverage.complete()) plugin.getLogger().info(summary);
        else plugin.getLogger().severe(summary + ", missing=" + coverage.missing());
    }

    @Override
    public void load() {
        teamTasks.start();
        refreshFormalTeamsFromDatabase()
                .exceptionally(
                        failure -> {
                            plugin.getLogger()
                                    .log(
                                            Level.SEVERE,
                                            "Unable to load formal teams from database",
                                            failure);
                            return null;
                        });
    }

    /** Reloads the authoritative formal-team snapshot without touching match-scoped DAILY teams. */
    public CompletionStage<Void> refreshFormalTeamsFromDatabase() {
        LifecycleTasks.Token token;
        try {
            token = teamTasks.token();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        return refreshFormalTeams(token);
    }

    /** Epoch to capture before reading a membership that will be applied to this cache later. */
    public long rosterEpoch() {
        return rosterEpoch.get();
    }

    private record RosterRead(long sequence, List<FormalTeamSnapshot> teams) {}

    private CompletionStage<Void> refreshFormalTeams(LifecycleTasks.Token token) {
        return token.supply(
                        () ->
                                new RosterRead(
                                        rosterReads.incrementAndGet(), teamDaoImpl.readRoster()))
                .thenCompose(
                        read ->
                                token.dispatch(
                                        task -> scheduler.runTask(plugin, task),
                                        () -> applyRosterRead(read.sequence(), read.teams())));
    }

    /** A read that started before the last applied one may describe an older roster. */
    void applyRosterRead(long sequence, List<FormalTeamSnapshot> snapshots) {
        if (sequence <= appliedRosterRead) return;
        appliedRosterRead = sequence;
        applyFormalTeamSnapshots(snapshots);
    }

    /**
     * Rereads the roster after a login result went stale. Requests made while a read is running
     * share one more read.
     */
    private void requestReconcile() {
        if (reconcileRunning) {
            reconcileAgain = true;
            return;
        }
        LifecycleTasks.Token token;
        try {
            token = teamTasks.token();
        } catch (java.util.concurrent.CancellationException stopped) {
            return;
        }
        reconcileRunning = true;
        reconcile(token, 0);
    }

    private void reconcile(LifecycleTasks.Token token, int attempt) {
        reconcileAgain = false;
        refreshFormalTeams(token)
                .handle((ignored, failure) -> Optional.ofNullable(failure))
                .thenCompose(
                        failure ->
                                token.dispatch(
                                        task -> scheduler.runTask(plugin, task),
                                        () -> reconciled(token, attempt, failure.orElse(null))));
    }

    private void reconciled(LifecycleTasks.Token token, int attempt, @Nullable Throwable failure) {
        if (failure == null) {
            if (reconcileAgain) reconcile(token, 0);
            else reconcileRunning = false;
            return;
        }
        if (attempt < RECONCILE_RETRY_TICKS.length) {
            plugin.getLogger()
                    .log(Level.WARNING, "Formal roster reconcile failed, retrying", failure);
            scheduler.runTaskLater(
                    plugin,
                    () -> {
                        if (token.isCurrent()) reconcile(token, attempt + 1);
                    },
                    RECONCILE_RETRY_TICKS[attempt]);
            return;
        }
        reconcileRunning = false;
        plugin.getLogger()
                .log(Level.SEVERE, "Formal roster reconcile failed after every retry", failure);
        String message = MessageConfig.codeText("team.reconcile-failed");
        for (Player player : Bukkit.getOnlinePlayers())
            if (player.hasPermission(MainCommand.ADMIN_PERMISSION))
                CoreMessages.sendAdminError(player, message);
    }

    private static boolean matches(ChampionshipTeam team, FormalTeamSnapshot snapshot) {
        return team.getEntrantKind() == snapshot.entrantKind()
                && team.getMembers().equals(snapshot.members().keySet())
                && team.getTeamMemberEntries().stream()
                        .allMatch(
                                member ->
                                        member.getUsername()
                                                        .equals(
                                                                snapshot.members()
                                                                        .get(member.getUuid()))
                                                && member.isSubstitute()
                                                        == snapshot.substitutes()
                                                                .contains(member.getUuid()));
    }

    private void applyFormalTeamSnapshots(List<FormalTeamSnapshot> snapshots) {
        Set<UUID> changedMembers = new HashSet<>();
        Set<UUID> admitted = new HashSet<>();
        boolean changedRoster = false;
        synchronized (cachedTeams) {
            var previous = Set.copyOf(formalTeamByPlayer.keySet());
            var update =
                    FormalRosterUpdate.plan(
                            cachedTeams.values(),
                            snapshots,
                            team -> pendingTeamIds.contains(team.getId()) || deferIfInUse(team),
                            pendingTeamNames,
                            pendingTeamColors);
            for (var old : update.remove()) {
                changedRoster = true;
                removeFormalTeam(old);
                changedMembers.addAll(old.getMembers());
                unregister(old.getTeam());
            }
            for (var snapshot : update.apply()) {
                ChampionshipTeam team = getTeamById(snapshot.id());
                changedRoster |= team == null || !matches(team, snapshot);
                if (team == null) {
                    cachedTeams.put(snapshot.name(), createFormalTeam(snapshot));
                    changedMembers.addAll(snapshot.members().keySet());
                } else {
                    team.setEntrantKind(snapshot.entrantKind());
                    reconcileFormalMembers(
                            team, snapshot.members(), snapshot.substitutes(), changedMembers);
                }
            }
            if (changedRoster) rosterEpoch.incrementAndGet();
            for (UUID id : formalTeamByPlayer.keySet())
                if (!previous.contains(id)) admitted.add(id);
        }
        if (changedRoster) ballotInputsChanged();
        for (UUID playerId : changedMembers)
            if (admitted.contains(playerId)) reconcileMemberAfterTeamChange(playerId);
            else plugin.getVisibilityManager().reconcilePlayer(playerId);
    }

    private boolean deferIfInUse(ChampionshipTeam team) {
        if (!plugin.getGameManager().isTeamInUse(team)) return false;
        reconcileOnRelease = true;
        return true;
    }

    private void removeFormalTeam(ChampionshipTeam team) {
        cachedTeams.remove(team.getName(), team);
        team.getMembers().forEach(id -> formalTeamByPlayer.remove(id, team));
    }

    private ChampionshipTeam createFormalTeam(FormalTeamSnapshot snapshot) {
        List<String> nativeEntries =
                snapshot.members().entrySet().stream()
                        .filter(entry -> !transientTeamByPlayer.containsKey(entry.getKey()))
                        .map(Map.Entry::getValue)
                        .toList();
        Team scoreboardTeam =
                nativeTeams.replaceTeam(
                        snapshot.colorName(),
                        snapshot.name(),
                        snapshot.colorName(),
                        snapshot.colorCode(),
                        nativeEntries,
                        Team.OptionStatus.NEVER);
        snapshot.members()
                .forEach(
                        (uuid, username) ->
                                plugin.getPlayerManager().cacheKnownIdentity(username, uuid));
        var created =
                new ChampionshipTeam(
                        plugin.getPlayerManager(),
                        snapshot.id(),
                        snapshot.name(),
                        snapshot.colorName(),
                        snapshot.colorCode(),
                        snapshot.entrantKind(),
                        snapshot.members(),
                        snapshot.substitutes(),
                        scoreboardTeam);
        snapshot.members().keySet().forEach(id -> formalTeamByPlayer.put(id, created));
        return created;
    }

    private void reconcileFormalMembers(
            ChampionshipTeam team,
            Map<UUID, String> authoritative,
            Set<UUID> substitutes,
            Set<UUID> changedMembers) {
        Set<UUID> cachedMembers = team.getMembers();
        for (UUID member : cachedMembers) {
            if (!authoritative.containsKey(member)) {
                team.deleteMember(member);
                formalTeamByPlayer.remove(member, team);
                changedMembers.add(member);
            }
        }
        for (UUID member : authoritative.keySet()) {
            plugin.getPlayerManager().cacheKnownIdentity(authoritative.get(member), member);
            formalTeamByPlayer.put(member, team);
            if (team.addMember(member, authoritative.get(member), substitutes.contains(member)))
                changedMembers.add(member);
        }

        List<String> nativeEntries =
                authoritative.entrySet().stream()
                        .filter(entry -> !transientTeamByPlayer.containsKey(entry.getKey()))
                        .map(Map.Entry::getValue)
                        .toList();
        nativeTeams.syncEntries(team.getTeam(), nativeEntries);
    }

    private void unregister(Team team) {
        nativeTeams.unregister(team);
    }

    @Override
    public void unload() {
        teamTasks.close();
        List<ChampionshipTeam> teams;
        synchronized (transientTeams) {
            teams = new ArrayList<>(transientTeams);
        }
        removeTransientTeams(teams);
        restoreDailyLobbyIdentities();
        for (ChampionshipTeam team : cachedTeams.values()) unregister(team.getTeam());
        cachedTeams.clear();
        formalTeamByPlayer.clear();
        pendingTeamNames.clear();
        pendingTeamColors.clear();
        pendingMemberNames.clear();
        pendingTeamIds.clear();
        replacingRoster = false;
        reconcileRunning = false;
        reconcileAgain = false;
        reconcileOnRelease = false;
        rosterEpoch.incrementAndGet();
    }

    public List<ChampionshipTeam> getTeamList() {
        return cachedTeams.values().stream().toList();
    }

    public List<String> getTeamNameList() {
        return new ArrayList<>(cachedTeams.keySet());
    }

    @Nullable
    public ChampionshipTeam getTeam(@NotNull String name) {
        ChampionshipTeam exact = cachedTeams.get(name);
        if (exact != null) return exact;
        return findTeam(cachedTeams.values(), name);
    }

    /**
     * Resolves administrator-facing team selectors by display name (case-insensitive) or numeric
     * database id. Most commands tab-complete the display name, while accepting the id keeps the
     * historical {@code <team-id>} command syntax truthful.
     */
    static @Nullable ChampionshipTeam findTeam(
            @NotNull Collection<ChampionshipTeam> teams, @NotNull String selector) {
        for (ChampionshipTeam team : teams) {
            if (team.getName().equalsIgnoreCase(selector)
                    || Integer.toString(team.getId()).equals(selector)) {
                return team;
            }
        }
        return null;
    }

    public CompletionStage<TeamDeletionResult> deleteTeam(@NotNull String name) {
        var team = getTeam(name);
        if (team == null) return CompletableFuture.completedFuture(TeamDeletionResult.NOT_FOUND);
        if (plugin.getGameManager().isTeamInUse(team))
            return CompletableFuture.completedFuture(TeamDeletionResult.ACTIVE);
        return edit(
                TeamDeletionResult.ACTIVE,
                () -> getTeam(name) == team && pendingTeamIds.add(team.getId()),
                () -> pendingTeamIds.remove(team.getId()),
                work ->
                        work.write(
                                () -> teamDaoImpl.deleteTeamCascade(team.getId()),
                                deleted -> {
                                    if (!deleted) return TeamDeletionResult.FAILED;
                                    removeFormalTeam(team);
                                    unregister(team.getTeam());
                                    for (var member : team.getMembers())
                                        plugin.getVisibilityManager().reconcilePlayer(member);
                                    publishTeamChange("team-deleted");
                                    return TeamDeletionResult.DELETED;
                                }));
    }

    @Nullable
    public ChampionshipTeam getTeamByPlayer(@NotNull UUID uuid) {
        ChampionshipTeam transientTeam = transientTeamByPlayer.get(uuid);
        return transientTeam == null ? getFormalTeamByPlayer(uuid) : transientTeam;
    }

    /**
     * Creates a scoreboard-backed runtime team for one DAILY session. The team is visible through
     * normal player-to-team lookup so existing game code needs no parallel roster implementation,
     * while formal team iteration and all DAO operations remain isolated.
     */
    public synchronized @NotNull ChampionshipTeam createTransientTeam(
            @NotNull String scoreboardId,
            @NotNull String displayName,
            @NotNull String colorName,
            @NotNull String colorCode,
            @NotNull Set<UUID> members) {
        if (!Bukkit.isPrimaryThread())
            throw new IllegalStateException("Transient teams must be created on the server thread");
        if (members.isEmpty())
            throw new IllegalArgumentException("Transient team must have members");
        if (scoreboardId.length() > 16 || !scoreboardId.matches("[A-Za-z0-9_]+"))
            throw new IllegalArgumentException("Invalid transient scoreboard id: " + scoreboardId);
        for (UUID member : members) {
            if (transientTeamByPlayer.containsKey(member))
                throw new IllegalStateException(
                        "Player already belongs to a transient team: " + member);
        }

        Team scoreboardTeam =
                nativeTeams.replaceTeam(
                        scoreboardId,
                        displayName,
                        colorName,
                        colorCode,
                        Set.of(),
                        Team.OptionStatus.NEVER);
        transientNativeTeams.own(scoreboardTeam);

        Map<UUID, String> memberNames = new LinkedHashMap<>();
        try {
            for (UUID member : members) {
                Player online = Bukkit.getPlayer(member);
                String playerName =
                        online == null
                                ? plugin.getPlayerManager().getCachedPlayerName(member)
                                : online.getName();
                if (playerName == null || "unknown".equals(playerName)) {
                    OfflinePlayer offline = Bukkit.getOfflinePlayer(member);
                    playerName = offline.getName();
                }
                // Keep the roster and transient lookup index identical even when Bukkit has never
                // seen
                // this UUID. The fallback is a valid scoreboard entry and is replaced by the real
                // name
                // as soon as the player identity is cached.
                if (playerName == null) playerName = member.toString().substring(0, 16);
                memberNames.put(member, playerName);
                if (dailyLobbyNativeTeam.contains(member)) {
                    transientNativeTeams.assign(
                            member,
                            playerName,
                            scoreboardTeam,
                            dailyLobbyNativeTeam.originalTeam(member));
                } else {
                    transientNativeTeams.assign(member, playerName, scoreboardTeam);
                }
            }
        } catch (RuntimeException failure) {
            transientNativeTeams.removeTeam(scoreboardTeam);
            throw failure;
        }
        for (UUID member : members) dailyLobbyNativeTeam.release(member);

        int id = scoreboardId.hashCode();
        if (id >= 0) id = -id - 1;
        ChampionshipTeam team =
                new ChampionshipTeam(
                        plugin.getPlayerManager(),
                        id,
                        displayName,
                        colorName,
                        colorCode,
                        memberNames,
                        Set.of(),
                        scoreboardTeam);
        transientTeams.add(team);
        for (UUID member : members) transientTeamByPlayer.put(member, team);
        return team;
    }

    /**
     * DAILY's lobby is presentation-neutral. This scoreboard-only team makes overhead and vanilla
     * system names explicitly white without turning lobby players into gameplay participants.
     */
    public synchronized void applyDailyLobbyIdentity(@NotNull Player player) {
        if (!Bukkit.isPrimaryThread())
            throw new IllegalStateException(
                    "Daily lobby identity must be updated on the server thread");
        Team lobbyTeam =
                nativeTeams.getOrCreateTeam(
                        DAILY_LOBBY_TEAM_ID, "DAILY", "white", "#ffffff", Team.OptionStatus.NEVER);
        dailyLobbyNativeTeam.own(lobbyTeam);
        dailyLobbyNativeTeam.assign(player.getUniqueId(), player.getName(), lobbyTeam);
    }

    public synchronized void clearDailyLobbyIdentity(@NotNull Player player) {
        dailyLobbyNativeTeam.release(player.getUniqueId());
    }

    public synchronized void restoreDailyLobbyIdentities() {
        dailyLobbyNativeTeam.close();
    }

    /**
     * Removes a DAILY team and restores each player's exact pre-session scoreboard team when
     * possible.
     */
    public synchronized void removeTransientTeam(@NotNull ChampionshipTeam team) {
        boolean registered = transientTeams.remove(team);
        Set<UUID> indexedMembers = new LinkedHashSet<>();
        transientTeamByPlayer.forEach(
                (member, indexedTeam) -> {
                    if (indexedTeam == team) indexedMembers.add(member);
                });
        if (!registered && indexedMembers.isEmpty()) return;

        Set<UUID> members = new LinkedHashSet<>(team.getMembers());
        members.addAll(indexedMembers);
        for (UUID member : indexedMembers) {
            ChampionshipTeam indexedTeam = transientTeamByPlayer.get(member);
            if (indexedTeam == team) transientTeamByPlayer.remove(member, indexedTeam);
        }
        for (UUID member : members) transientNativeTeams.release(member);
        transientNativeTeams.removeTeam(team.getTeam());
    }

    /**
     * Cleans every transient team from one match even if an individual scoreboard restoration
     * fails.
     */
    public synchronized void removeTransientTeams(@NotNull Collection<ChampionshipTeam> teams) {
        for (ChampionshipTeam team : List.copyOf(teams)) {
            try {
                removeTransientTeam(team);
            } catch (RuntimeException exception) {
                plugin.getLogger()
                        .warning(
                                LogText.formatModuleLog(
                                        "Daily",
                                        MessageConfig.logText(
                                                "logs.server.team.temporary-cleanup-tag"),
                                        team.getName() + " | " + exception.getMessage()));
            }
        }
    }

    /**
     * Shrinks a running transient team after voluntary departure and restores formal scoreboard
     * entries.
     */
    public synchronized void removeTransientMembers(
            @NotNull ChampionshipTeam team, @NotNull Set<UUID> members) {
        if (!transientTeams.contains(team)) return;
        for (UUID member : members) {
            boolean rosterMember = team.deleteMember(member);
            ChampionshipTeam indexedTeam = transientTeamByPlayer.get(member);
            boolean indexedMember = indexedTeam == team;
            if (indexedMember) transientTeamByPlayer.remove(member, indexedTeam);
            if (!rosterMember && !indexedMember) continue;
            transientNativeTeams.release(member);
        }
    }

    public synchronized boolean isTransientTeam(@Nullable ChampionshipTeam team) {
        return team != null && transientTeams.contains(team);
    }

    /** Formal lookup that deliberately ignores DAILY's runtime overlay. */
    @Nullable
    public ChampionshipTeam getFormalTeamByPlayer(@NotNull UUID uuid) {
        return formalTeamByPlayer.get(uuid);
    }

    @Nullable
    public ChampionshipTeam getTeamByPlayer(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        return getTeamByPlayer(uuid);
    }

    @Nullable
    public ChampionshipTeam getTeamByPlayer(@NotNull OfflinePlayer offlinePlayer) {
        return getTeamByPlayer(offlinePlayer.getUniqueId());
    }

    public void applyIdentityMigration(@NotNull PlayerIdentityMigrationResult migration) {
        if (!migration.successful()) return;

        synchronized (cachedTeams) {
            if (migration.rosterEpoch() != rosterEpoch.get()) {
                // The roster moved on after this login read it. Never edit the cache from that
                // result.
                requestReconcile();
                if (getFormalTeamByPlayer(migration.currentUuid()) != null)
                    endSpectating(migration.currentUuid());
                return;
            }
            var membership = migration.membership();
            ChampionshipTeam resolved =
                    membership == null ? null : getTeamById(membership.teamId());
            if (membership != null && resolved == null) {
                plugin.getLogger()
                        .warning(
                                LogText.formatModuleLog(
                                        "Team",
                                        "IdentitySync",
                                        MessageConfig.logText(
                                                "logs.server.team.migration-team-missing",
                                                migration.username(),
                                                membership.teamId())));
                return;
            }
            Set<UUID> aliases = new HashSet<>(migration.previousUuids());
            aliases.add(migration.currentUuid());
            var affected =
                    cachedTeams.values().stream()
                            .filter(
                                    team ->
                                            team == resolved
                                                    || aliases.stream()
                                                            .anyMatch(team::isTeamMember))
                            .toList();
            // A pre-login result can arrive after an event or a member mutation has started.
            // Reconciliation will apply any changes once these teams are released.
            if (affected.stream().anyMatch(team -> isMutationPending(team) || deferIfInUse(team)))
                return;
            for (var team : affected) {
                for (var member : team.getTeamMemberEntries()) {
                    if (!aliases.contains(member.getUuid())) continue;
                    if (team == resolved
                            && member.getUuid().equals(migration.currentUuid())
                            && member.getUsername().equals(migration.username())) continue;
                    team.deleteMember(member.getUuid());
                    formalTeamByPlayer.remove(member.getUuid(), team);
                    team.getTeam().removeEntry(member.getUsername());
                }
            }
            if (resolved == null) {
                if (!affected.isEmpty()) ballotInputsChanged();
                return;
            }
            resolved.addMember(
                    migration.currentUuid(), migration.username(), membership.substitute());
            formalTeamByPlayer.put(migration.currentUuid(), resolved);
            if (!transientTeamByPlayer.containsKey(migration.currentUuid()))
                resolved.getTeam().addEntry(migration.username());
        }

        ballotInputsChanged();
        endSpectating(migration.currentUuid());
    }

    @Nullable
    private ChampionshipTeam getTeamById(int teamId) {
        for (ChampionshipTeam team : cachedTeams.values()) {
            if (team.getId() == teamId) return team;
        }
        return null;
    }

    public CompletionStage<MemberAddResult> addTeamMember(
            @NotNull String username, @NotNull String teamName) {
        return addTeamMember(username, getTeam(teamName), null);
    }

    private CompletionStage<MemberAddResult> addTeamMember(
            @NotNull String username,
            @Nullable ChampionshipTeam targetTeam,
            @Nullable UUID expectedUuid) {
        if (!username.matches("[A-Za-z0-9_]{3,16}"))
            return CompletableFuture.completedFuture(MemberAddResult.INVALID_PLAYER_NAME);
        var invalid = addFailure(targetTeam);
        if (invalid != null) return CompletableFuture.completedFuture(invalid);
        return editMember(
                username,
                Set.of(targetTeam.getId()),
                MemberAddResult.OPERATION_IN_PROGRESS,
                edit ->
                        plugin.getPlayerManager()
                                .resolvePlayerUUID(username, expectedUuid)
                                .handle(MemberLookup::new)
                                .thenCompose(
                                        lookup ->
                                                edit.onMain(
                                                        () ->
                                                                addResolved(
                                                                        edit,
                                                                        targetTeam,
                                                                        username,
                                                                        lookup)))
                                .thenCompose(Function.identity()));
    }

    private record MemberLookup(UUID id, Throwable error) {}

    private @Nullable MemberAddResult addFailure(@Nullable ChampionshipTeam team) {
        if (team == null || getTeam(team.getName()) != team) return MemberAddResult.TEAM_NOT_FOUND;
        if (plugin.getGameManager().isTeamInUse(team)) return MemberAddResult.TEAM_ACTIVE;
        if (team.getMembers().size() >= CCConfig.TEAM_MAX_MEMBERS) return MemberAddResult.TEAM_FULL;
        return null;
    }

    private CompletionStage<MemberAddResult> addResolved(
            TeamEdit edit, ChampionshipTeam team, String username, MemberLookup lookup) {
        if (lookup.error() != null || lookup.id() == null)
            return CompletableFuture.completedFuture(memberAddFailure(lookup.error()));
        var invalid = addFailure(team);
        if (invalid != null) return CompletableFuture.completedFuture(invalid);
        if (getFormalTeamByPlayer(lookup.id()) != null)
            return CompletableFuture.completedFuture(MemberAddResult.ALREADY_MEMBER);
        if (violatesPureTeamKind(team, lookup.id(), username))
            return CompletableFuture.completedFuture(MemberAddResult.IDENTITY_CONFLICT);
        return edit.write(
                () -> insertMember(team.getId(), lookup.id(), username),
                result -> {
                    if (result == MemberAddResult.ADDED) {
                        addRegisteredMember(team, lookup.id(), username, false);
                        publishTeamChange("team-member-added");
                    }
                    return result;
                });
    }

    private MemberAddResult insertMember(int teamId, UUID id, String username) {
        var existing = teamDaoImpl.getTeamMembers(username);
        if (existing == null) return MemberAddResult.DATABASE_ERROR;
        if (!existing.isEmpty()) return MemberAddResult.ALREADY_MEMBER;
        return teamDaoImpl.addTeamMember(teamId, id, username)
                ? MemberAddResult.ADDED
                : MemberAddResult.DATABASE_ERROR;
    }

    private void addRegisteredMember(
            ChampionshipTeam team, UUID id, String username, boolean substitute) {
        team.addMember(id, username, substitute);
        formalTeamByPlayer.put(id, team);
        if (!transientTeamByPlayer.containsKey(id)) team.getTeam().addEntry(username);
        reconcileMemberAfterTeamChange(id);
    }

    public CompletionStage<MemberAddResult> addTeamMember(
            @NotNull String username, @NotNull ChampionshipTeam championshipTeam) {
        return addTeamMember(username, championshipTeam, null);
    }

    public CompletionStage<MemberAddResult> addTeamMember(
            @NotNull UUID selectedUuid,
            @NotNull String username,
            @NotNull ChampionshipTeam championshipTeam) {
        return addTeamMember(username, championshipTeam, selectedUuid);
    }

    private static MemberAddResult memberAddFailure(@Nullable Throwable failure) {
        Throwable cause = failure;
        while (cause != null
                && !(cause instanceof PlayerUuidLookupException)
                && cause.getCause() != cause) cause = cause.getCause();
        if (!(cause instanceof PlayerUuidLookupException lookupFailure))
            return MemberAddResult.PROFILE_SERVICE_UNAVAILABLE;
        return switch (lookupFailure.reason()) {
            case INVALID_USERNAME -> MemberAddResult.INVALID_PLAYER_NAME;
            case PLAYER_NOT_FOUND -> MemberAddResult.PLAYER_NOT_FOUND;
            case SERVICE_UNAVAILABLE, INVALID_RESPONSE, CONFIGURATION ->
                    MemberAddResult.PROFILE_SERVICE_UNAVAILABLE;
            case IDENTITY_CONFLICT -> MemberAddResult.IDENTITY_CONFLICT;
        };
    }

    public CompletionStage<MemberMoveResult> moveTeamMember(
            @NotNull UUID uuid, @NotNull String username, @NotNull ChampionshipTeam targetTeam) {
        if (!username.matches("[A-Za-z0-9_]{1,16}"))
            return CompletableFuture.completedFuture(MemberMoveResult.INVALID_PLAYER);
        Player selected = Bukkit.getPlayer(uuid);
        if (selected == null || !selected.getName().equalsIgnoreCase(username))
            return CompletableFuture.completedFuture(MemberMoveResult.INVALID_PLAYER);
        if (getTeam(targetTeam.getName()) != targetTeam)
            return CompletableFuture.completedFuture(MemberMoveResult.FAILED);
        ChampionshipTeam currentTeam = getFormalTeamByPlayer(uuid);
        if (currentTeam == targetTeam)
            return CompletableFuture.completedFuture(MemberMoveResult.SAME_TEAM);
        if (currentTeam != null && currentTeam.isBotTeam() != targetTeam.isBotTeam())
            return CompletableFuture.completedFuture(MemberMoveResult.FAILED);
        if (violatesPureTeamKind(targetTeam, uuid, username))
            return CompletableFuture.completedFuture(MemberMoveResult.FAILED);
        if (targetTeam.getMembers().size() >= CCConfig.TEAM_MAX_MEMBERS)
            return CompletableFuture.completedFuture(MemberMoveResult.TARGET_FULL);
        if (plugin.getGameManager().isTeamInUse(targetTeam)
                || currentTeam != null && plugin.getGameManager().isTeamInUse(currentTeam))
            return CompletableFuture.completedFuture(MemberMoveResult.TEAM_ACTIVE);

        if (currentTeam == null) {
            return addTeamMember(uuid, username, targetTeam)
                    .thenApply(
                            result ->
                                    switch (result) {
                                        case ADDED -> MemberMoveResult.SUCCESS;
                                        case TEAM_FULL -> MemberMoveResult.TARGET_FULL;
                                        case TEAM_ACTIVE -> MemberMoveResult.TEAM_ACTIVE;
                                        default -> MemberMoveResult.FAILED;
                                    });
        }
        var before = currentTeam.getMemberEntry(uuid);
        if (before == null) return CompletableFuture.completedFuture(MemberMoveResult.FAILED);
        return editMember(
                username,
                Set.of(currentTeam.getId(), targetTeam.getId()),
                MemberMoveResult.FAILED,
                edit ->
                        edit.write(
                                () ->
                                        teamDaoImpl.moveTeamMember(
                                                currentTeam.getId(),
                                                targetTeam.getId(),
                                                uuid,
                                                username),
                                moved -> {
                                    if (!moved) return MemberMoveResult.FAILED;
                                    currentTeam.getTeam().removeEntry(before.getUsername());
                                    currentTeam.deleteMember(uuid);
                                    addRegisteredMember(
                                            targetTeam, uuid, username, before.isSubstitute());
                                    publishTeamChange("team-member-moved");
                                    return MemberMoveResult.SUCCESS;
                                }));
    }

    private boolean violatesPureTeamKind(ChampionshipTeam team, UUID playerId, String username) {
        boolean isBot = plugin.isFormalBot(playerId) || plugin.isKnownBotUsername(username);
        return team.isBotTeam() != isBot;
    }

    public enum MemberMoveResult {
        SUCCESS,
        SAME_TEAM,
        TARGET_FULL,
        TEAM_ACTIVE,
        INVALID_PLAYER,
        FAILED
    }

    public CompletionStage<Boolean> deleteTeamMember(
            @NotNull String username, @NotNull String teamName) {
        ChampionshipTeam team = getTeam(teamName);
        if (team == null) return CompletableFuture.completedFuture(false);
        var matches =
                team.getTeamMemberEntries().stream()
                        .filter(member -> member.getUsername().equalsIgnoreCase(username))
                        .toList();
        if (matches.size() != 1) return CompletableFuture.completedFuture(false);
        return deleteTeamMember(matches.getFirst().getUuid(), team);
    }

    public CompletionStage<Boolean> deleteTeamMember(
            @NotNull UUID uuid, @NotNull ChampionshipTeam championshipTeam) {
        if (getTeam(championshipTeam.getName()) != championshipTeam
                || plugin.getGameManager().isTeamInUse(championshipTeam))
            return CompletableFuture.completedFuture(false);
        var member = championshipTeam.getMemberEntry(uuid);
        if (member == null) return CompletableFuture.completedFuture(false);
        return editMember(
                member.getUsername(),
                Set.of(championshipTeam.getId()),
                false,
                edit ->
                        edit.write(
                                () -> teamDaoImpl.deleteTeamMember(championshipTeam.getId(), uuid),
                                deleted -> {
                                    if (deleted) {
                                        championshipTeam.deleteMember(uuid);
                                        formalTeamByPlayer.remove(uuid, championshipTeam);
                                        championshipTeam
                                                .getTeam()
                                                .removeEntry(member.getUsername());
                                        plugin.getVisibilityManager().reconcilePlayer(uuid);
                                        publishTeamChange("team-member-deleted");
                                    }
                                    return deleted;
                                }));
    }

    private final class TeamEdit {
        final LifecycleTasks.Token token;

        TeamEdit(LifecycleTasks.Token token) {
            this.token = token;
        }

        <T> CompletionStage<T> onMain(Supplier<T> action) {
            return token.dispatchValue(task -> scheduler.runTask(plugin, task), action);
        }

        <T, R> CompletionStage<R> write(Supplier<T> persist, Function<T, R> apply) {
            return token.supply(persist).thenCompose(value -> onMain(() -> apply.apply(value)));
        }
    }

    private <T> CompletionStage<T> editMember(
            String username,
            Set<Integer> teams,
            T busy,
            Function<TeamEdit, CompletionStage<T>> change) {
        String key = username.toLowerCase(Locale.ROOT);
        return edit(
                busy,
                () -> {
                    if (pendingMemberNames.contains(key)
                            || !Collections.disjoint(teams, pendingTeamIds)) return false;
                    pendingMemberNames.add(key);
                    pendingTeamIds.addAll(teams);
                    return true;
                },
                () -> {
                    pendingMemberNames.remove(key);
                    pendingTeamIds.removeAll(teams);
                },
                change);
    }

    /** One reservation covers lookup, commit and publication. Release before notifying callers. */
    private <T> CompletionStage<T> edit(
            T busy,
            BooleanSupplier acquire,
            Runnable release,
            Function<TeamEdit, CompletionStage<T>> change) {
        LifecycleTasks.Token token;
        try {
            token = teamTasks.token();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        synchronized (cachedTeams) {
            if (replacingRoster || !acquire.getAsBoolean())
                return CompletableFuture.completedFuture(busy);
            rosterEpoch.incrementAndGet();
        }
        CompletableFuture<T> result = token.future();
        CompletionStage<T> edit;
        try {
            edit = change.apply(new TeamEdit(token));
        } catch (RuntimeException failure) {
            edit = CompletableFuture.failedFuture(failure);
        }
        edit.whenComplete(
                (value, error) -> {
                    try {
                        token.publish(
                                () -> {
                                    synchronized (cachedTeams) {
                                        release.run();
                                        rosterEpoch.incrementAndGet();
                                    }
                                });
                    } catch (java.util.concurrent.CancellationException stopped) {
                        return; // Unload releases the old reservations and cancels the result.
                    }
                    if (error == null) result.complete(value);
                    else result.completeExceptionally(error);
                });
        return result;
    }

    private void endSpectating(UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) plugin.getGameManager().leaveSpectating(player);
        else plugin.getGameManager().removeSpectator(uuid);
    }

    private void reconcileMemberAfterTeamChange(UUID uuid) {
        endSpectating(uuid);
        plugin.getVisibilityManager().reconcilePlayer(uuid);
    }

    /** Prevents a match from freezing a roster while its database mutation is still in flight. */
    public boolean isMutationPending(@NotNull ChampionshipTeam team) {
        return replacingRoster || pendingTeamIds.contains(team.getId());
    }

    public String getTeamInfo(ChampionshipTeam championshipTeam) {
        StringBuilder stringBuilder = new StringBuilder();
        stringBuilder
                .append(
                        MessageConfig.codeText(
                                "team.info.header",
                                championshipTeam.getColorCode(),
                                championshipTeam.getName()))
                .append("\n");

        for (TeamMemberEntry teamMemberEntry : championshipTeam.getTeamMemberEntries()) {
            stringBuilder
                    .append(
                            MessageConfig.codeText(
                                    "team.info.member", teamMemberEntry.getUsername()))
                    .append("\n");
        }

        return LegacyText.translateColorCodes(stringBuilder.toString());
    }

    public void restoreLobbyCollision(Player player) {
        var member = getTeamByPlayer(player.getUniqueId());
        Team team = scoreboard.getEntryTeam(player.getName());
        if (team != null
                && (DAILY_LOBBY_TEAM_ID.equals(team.getName())
                        || member != null && team.equals(member.getTeam()))
                && team.getOption(Team.Option.COLLISION_RULE) != Team.OptionStatus.NEVER)
            team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
    }

    private void ballotInputsChanged() {
        var votes = plugin.getVoteManager();
        if (votes != null) votes.ballotInputsChanged();
    }

    private void publishTeamChange(String reason) {
        ballotInputsChanged();
        plugin.getRedisManager().publishDatabaseChange(reason, DatabaseSyncDomain.TEAM);
    }
}
