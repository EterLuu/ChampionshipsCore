package ink.ziip.championshipscore.api.team;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.api.player.entry.PlayerIdentityMigrationResult;
import ink.ziip.championshipscore.api.player.identity.PlayerUuidLookupException;
import ink.ziip.championshipscore.api.team.entry.TeamEntry;
import ink.ziip.championshipscore.api.team.entry.TeamImportEntry;
import ink.ziip.championshipscore.api.team.entry.TeamMemberEntry;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.database.sync.DatabaseSyncDomain;
import ink.ziip.championshipscore.database.team.TeamDaoImpl;
import ink.ziip.championshipscore.logging.LogText;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamOverlay;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamService;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.util.concurrent.LifecycleTasks;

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
        OPERATION_IN_PROGRESS,
        PLAYER_NOT_FOUND,
        PROFILE_SERVICE_UNAVAILABLE,
        IDENTITY_CONFLICT,
        ALREADY_MEMBER,
        DATABASE_ERROR
    }

    private static final String DAILY_LOBBY_TEAM_ID = "ccd_lobby";
    private final ConcurrentHashMap<String, ChampionshipTeam> cachedTeams =
            new ConcurrentHashMap<>();

    /**
     * Match-scoped teams used by DAILY runs. They never enter {@link #cachedTeams} or the database.
     */
    private final ConcurrentHashMap<UUID, ChampionshipTeam> transientTeamByPlayer =
            new ConcurrentHashMap<>();

    // ChampionshipTeam equality is display-name based. DAILY deliberately reuses colour names such
    // as "red team" between matches, so this registry must distinguish the actual runtime objects.
    private final Set<ChampionshipTeam> transientTeams = newTransientTeamRegistry();
    private volatile boolean replacingRoster;
    private final Set<String> pendingTeamNames = ConcurrentHashMap.newKeySet();
    private final Set<String> pendingTeamColors = ConcurrentHashMap.newKeySet();
    private final Set<String> pendingMemberNames = ConcurrentHashMap.newKeySet();
    private final Set<Integer> pendingMemberTeamIds = ConcurrentHashMap.newKeySet();
    private final Set<Integer> pendingTeamDeletions = ConcurrentHashMap.newKeySet();
    private final LifecycleTasks teamTasks = new LifecycleTasks("cc-team-database", 1024);
    private final TeamDaoImpl teamDaoImpl;
    private final BukkitScheduler scheduler;
    private final NativeTeamService nativeTeams;
    private final NativeTeamOverlay transientNativeTeams;
    private final NativeTeamOverlay dailyLobbyNativeTeam;
    private final Scoreboard scoreboard;

    private record FormalTeamSnapshot(
            int id,
            String name,
            String colorName,
            String colorCode,
            Map<UUID, String> members,
            Set<UUID> substitutes) {}

    static Set<ChampionshipTeam> newTransientTeamRegistry() {
        return Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    public TeamManager(ChampionshipsCore championshipsCore) {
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
        LifecycleTasks.Token token;
        try {
            token = teamTasks.token();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }

        String normalizedName = name.toLowerCase(Locale.ROOT);
        String normalizedColor = colorName.toLowerCase(Locale.ROOT);
        synchronized (cachedTeams) {
            if (replacingRoster
                    || name.isBlank()
                    || name.length() > 64
                    || name.chars().anyMatch(Character::isISOControl))
                return CompletableFuture.completedFuture(false);
            if (cachedTeams.values().stream()
                            .anyMatch(team -> team.getName().equalsIgnoreCase(name))
                    || !pendingTeamNames.add(normalizedName))
                return CompletableFuture.completedFuture(false);

            if (Arrays.stream(TeamColors.names()).noneMatch(colorName::equalsIgnoreCase)
                    || cachedTeams.values().stream()
                            .anyMatch(team -> team.getColorName().equalsIgnoreCase(colorName))
                    || !pendingTeamColors.add(normalizedColor)) {
                pendingTeamNames.remove(normalizedName);
                return CompletableFuture.completedFuture(false);
            }
        }
        CompletableFuture<Boolean> result = token.future();
        result.whenComplete(
                (ignored, failure) -> {
                    if (failure != null && token.isCurrent()) {
                        try {
                            token.publish(
                                    () -> {
                                        pendingTeamNames.remove(normalizedName);
                                        pendingTeamColors.remove(normalizedColor);
                                    });
                        } catch (java.util.concurrent.CancellationException stopped) {
                            /* unload owns cleanup */
                        }
                    }
                });
        dispatchAsync(
                token,
                result,
                () -> {
                    int id;
                    try {
                        id = teamDaoImpl.addTeam(name, colorName, colorCode);
                    } catch (RuntimeException failure) {
                        plugin.getLogger()
                                .log(Level.SEVERE, "Unable to create team " + name, failure);
                        id = -1;
                    }
                    int createdId = id;
                    dispatchMain(
                            token,
                            result,
                            () -> {
                                try {
                                    if (createdId < 0) {
                                        result.complete(false);
                                        return;
                                    }
                                    Team scoreboardTeam =
                                            nativeTeams.replaceTeam(
                                                    colorName,
                                                    name,
                                                    colorName,
                                                    colorCode,
                                                    Set.of(),
                                                    Team.OptionStatus.ALWAYS);
                                    cachedTeams.put(
                                            name,
                                            new ChampionshipTeam(
                                                    createdId,
                                                    name,
                                                    colorName,
                                                    colorCode,
                                                    scoreboardTeam));
                                    publishTeamChange("team-created");
                                    result.complete(true);
                                } finally {
                                    pendingTeamNames.remove(normalizedName);
                                    pendingTeamColors.remove(normalizedColor);
                                }
                            });
                });
        return result;
    }

    /**
     * Replaces the formal roster. {@code resetScores} also ends the current score epoch; otherwise
     * team ids, valid points and game order are kept and only the roster changes.
     */
    public CompletionStage<Boolean> replaceFormalTeams(
            @NotNull List<TeamImportEntry> teams, boolean resetScores) {
        LifecycleTasks.Token token;
        try {
            token = teamTasks.token();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        synchronized (cachedTeams) {
            if (replacingRoster
                    || !pendingTeamNames.isEmpty()
                    || !pendingTeamDeletions.isEmpty()
                    || !pendingMemberTeamIds.isEmpty()
                    || cachedTeams.values().stream()
                            .anyMatch(
                                    team ->
                                            plugin.getGameManager().getTeamCurrentArea(team)
                                                    != null))
                return CompletableFuture.completedFuture(false);
            replacingRoster = true;
        }
        CompletableFuture<Boolean> result = token.future();
        result.whenComplete((ignored, failure) -> replacingRoster = false);
        dispatchAsync(
                token,
                result,
                () -> {
                    boolean replaced = teamDaoImpl.replaceAllTeams(teams, resetScores);
                    if (!replaced) {
                        result.complete(false);
                        return;
                    }
                    token.check();
                    refreshFormalTeamsFromDatabase()
                            .whenComplete(
                                    (ignored, failure) -> {
                                        if (!token.isCurrent()) return;
                                        if (failure != null) {
                                            result.completeExceptionally(failure);
                                            return;
                                        }
                                        plugin.getRankManager()
                                                .refreshFromDatabase()
                                                .whenComplete(
                                                        (rankIgnored, rankFailure) -> {
                                                            if (!token.isCurrent()) return;
                                                            if (rankFailure != null)
                                                                result.completeExceptionally(
                                                                        rankFailure);
                                                            else {
                                                                publishTeamChange(
                                                                        "event-teams-imported");
                                                                result.complete(true);
                                                            }
                                                        });
                                    });
                });
        return result;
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
        CompletableFuture<List<FormalTeamSnapshot>> query = token.future();
        dispatchAsync(
                token,
                query,
                () -> {
                    try {
                        List<FormalTeamSnapshot> snapshots = new ArrayList<>();
                        List<TeamEntry> entries =
                                teamDaoImpl
                                        .getTeamListIfAvailable()
                                        .orElseThrow(
                                                () ->
                                                        new IllegalStateException(
                                                                "Unable to query formal team"
                                                                        + " list"));
                        for (TeamEntry entry : entries) {
                            token.check();
                            Map<UUID, String> members = new LinkedHashMap<>();
                            Set<UUID> substitutes = new HashSet<>();
                            Set<TeamMemberEntry> queriedMembers =
                                    teamDaoImpl
                                            .getTeamMembersIfAvailable(entry.getId())
                                            .orElseThrow(
                                                    () ->
                                                            new IllegalStateException(
                                                                    "Unable to query members for"
                                                                            + " team "
                                                                            + entry.getId()));
                            for (TeamMemberEntry member : queriedMembers) {
                                members.put(member.getUuid(), member.getUsername());
                                if (member.isSubstitute()) substitutes.add(member.getUuid());
                            }
                            snapshots.add(
                                    new FormalTeamSnapshot(
                                            entry.getId(),
                                            entry.getName(),
                                            entry.getColorName(),
                                            entry.getColorCode(),
                                            Map.copyOf(members),
                                            Set.copyOf(substitutes)));
                        }
                        query.complete(List.copyOf(snapshots));
                    } catch (RuntimeException failure) {
                        query.completeExceptionally(failure);
                    }
                });
        return query.thenCompose(snapshots -> applyFormalTeamSnapshots(token, snapshots));
    }

    private CompletionStage<Void> applyFormalTeamSnapshots(
            LifecycleTasks.Token token, List<FormalTeamSnapshot> snapshots) {
        CompletableFuture<Void> applied = token.future();
        Runnable apply =
                () -> {
                    try {
                        token.check();
                        Set<UUID> changedMembers = new HashSet<>();
                        synchronized (cachedTeams) {
                            Map<Integer, FormalTeamSnapshot> snapshotById = new HashMap<>();
                            for (FormalTeamSnapshot snapshot : snapshots)
                                snapshotById.put(snapshot.id(), snapshot);

                            for (ChampionshipTeam cached : List.copyOf(cachedTeams.values())) {
                                if (pendingMemberTeamIds.contains(cached.getId())
                                        || pendingTeamDeletions.contains(cached.getId())) continue;
                                FormalTeamSnapshot snapshot = snapshotById.get(cached.getId());
                                boolean metadataMatches =
                                        snapshot != null
                                                && cached.getName().equals(snapshot.name())
                                                && cached.getColorName()
                                                        .equals(snapshot.colorName())
                                                && cached.getColorCode()
                                                        .equals(snapshot.colorCode())
                                                && cached.getMembers()
                                                        .equals(snapshot.members().keySet())
                                                && snapshot.members().keySet().stream()
                                                        .allMatch(
                                                                uuid ->
                                                                        cached.isSubstitute(uuid)
                                                                                == snapshot.substitutes()
                                                                                        .contains(
                                                                                                uuid));
                                if (metadataMatches) continue;
                                // Running games retain their exact team object until the next
                                // reconciliation.
                                if (plugin.getGameManager().getTeamCurrentArea(cached) != null)
                                    continue;
                                cachedTeams.remove(cached.getName(), cached);
                                changedMembers.addAll(cached.getMembers());
                                unregister(cached.getTeam());
                            }

                            for (FormalTeamSnapshot snapshot : snapshots) {
                                if (pendingTeamDeletions.contains(snapshot.id())
                                        || pendingTeamNames.contains(
                                                snapshot.name().toLowerCase(Locale.ROOT))) continue;
                                ChampionshipTeam team = getTeamById(snapshot.id());
                                if (team == null) {
                                    team = createFormalTeam(snapshot);
                                    cachedTeams.put(snapshot.name(), team);
                                    changedMembers.addAll(snapshot.members().keySet());
                                }
                                if (!pendingMemberTeamIds.contains(team.getId()))
                                    reconcileFormalMembers(
                                            team,
                                            snapshot.members(),
                                            snapshot.substitutes(),
                                            changedMembers);
                            }
                        }
                        for (UUID playerId : changedMembers)
                            plugin.getVisibilityManager().reconcilePlayer(playerId);
                        applied.complete(null);
                    } catch (RuntimeException failure) {
                        applied.completeExceptionally(failure);
                    }
                };
        if (Bukkit.isPrimaryThread()) apply.run();
        else dispatchMain(token, applied, apply);
        return applied;
    }

    private void dispatchAsync(
            LifecycleTasks.Token token, CompletableFuture<?> result, Runnable action) {
        token.submit(action)
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure != null) result.completeExceptionally(failure);
                        });
    }

    private void dispatchMain(
            LifecycleTasks.Token token, CompletableFuture<?> result, Runnable action) {
        token.dispatch(task -> scheduler.runTask(plugin, task), action)
                .whenComplete(
                        (ignored, failure) -> {
                            if (failure != null) result.completeExceptionally(failure);
                        });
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
                        Team.OptionStatus.ALWAYS);
        snapshot.members()
                .forEach(
                        (uuid, username) ->
                                plugin.getPlayerManager().cacheKnownIdentity(username, uuid));
        return new ChampionshipTeam(
                snapshot.id(),
                snapshot.name(),
                snapshot.colorName(),
                snapshot.colorCode(),
                snapshot.members(),
                snapshot.substitutes(),
                scoreboardTeam);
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
                changedMembers.add(member);
            }
        }
        for (UUID member : authoritative.keySet()) {
            plugin.getPlayerManager().cacheKnownIdentity(authoritative.get(member), member);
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
        pendingTeamNames.clear();
        pendingTeamColors.clear();
        pendingMemberNames.clear();
        pendingMemberTeamIds.clear();
        pendingTeamDeletions.clear();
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
        LifecycleTasks.Token token;
        try {
            token = teamTasks.token();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }

        ChampionshipTeam championshipTeam = getTeam(name);
        if (championshipTeam == null)
            return CompletableFuture.completedFuture(TeamDeletionResult.NOT_FOUND);

        if (plugin.getGameManager().getTeamCurrentArea(championshipTeam) != null)
            return CompletableFuture.completedFuture(TeamDeletionResult.ACTIVE);
        if (replacingRoster || pendingMemberTeamIds.contains(championshipTeam.getId()))
            return CompletableFuture.completedFuture(TeamDeletionResult.ACTIVE);

        ChampionshipTeam deleting = championshipTeam;
        if (!pendingTeamDeletions.add(deleting.getId()))
            return CompletableFuture.completedFuture(TeamDeletionResult.ACTIVE);
        if (!cachedTeams.remove(deleting.getName(), deleting)) {
            pendingTeamDeletions.remove(deleting.getId());
            return CompletableFuture.completedFuture(TeamDeletionResult.NOT_FOUND);
        }
        CompletableFuture<TeamDeletionResult> result = token.future();
        result.whenComplete(
                (ignored, failure) -> {
                    if (failure != null && token.isCurrent()) {
                        try {
                            token.publish(
                                    () -> {
                                        cachedTeams.putIfAbsent(deleting.getName(), deleting);
                                        pendingTeamDeletions.remove(deleting.getId());
                                    });
                        } catch (java.util.concurrent.CancellationException stopped) {
                            /* unload owns cleanup */
                        }
                    }
                });
        dispatchAsync(
                token,
                result,
                () -> {
                    boolean deleted;
                    try {
                        deleted = teamDaoImpl.deleteTeamCascade(deleting.getId());
                    } catch (RuntimeException failure) {
                        plugin.getLogger()
                                .log(
                                        Level.SEVERE,
                                        "Unable to delete team " + deleting.getName(),
                                        failure);
                        deleted = false;
                    }
                    boolean deletionSucceeded = deleted;
                    dispatchMain(
                            token,
                            result,
                            () -> {
                                try {
                                    if (deletionSucceeded) {
                                        unregister(deleting.getTeam());
                                        publishTeamChange("team-deleted");
                                        result.complete(TeamDeletionResult.DELETED);
                                    } else {
                                        cachedTeams.putIfAbsent(deleting.getName(), deleting);
                                        result.complete(TeamDeletionResult.FAILED);
                                    }
                                } finally {
                                    pendingTeamDeletions.remove(deleting.getId());
                                }
                            });
                });
        return result;
    }

    @Nullable
    public ChampionshipTeam getTeamByPlayer(@NotNull UUID uuid) {
        ChampionshipTeam transientTeam = transientTeamByPlayer.get(uuid);
        if (transientTeam != null) return transientTeam;
        for (ChampionshipTeam championshipTeam : cachedTeams.values()) {
            for (UUID playerUUID : championshipTeam.getMembers()) {
                if (playerUUID.equals(uuid)) return championshipTeam;
            }
        }
        return null;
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
                        id, displayName, colorName, colorCode, memberNames, scoreboardTeam);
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
                        DAILY_LOBBY_TEAM_ID, "DAILY", "white", "#ffffff", Team.OptionStatus.ALWAYS);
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
                                        MessageConfig.codeText(
                                                "team-manager.remove-transient-teams-1"),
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
        for (ChampionshipTeam championshipTeam : cachedTeams.values()) {
            if (championshipTeam.isTeamMember(uuid)) return championshipTeam;
        }
        return null;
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
            Set<UUID> aliases = new HashSet<>(migration.previousUuids());
            aliases.add(migration.currentUuid());
            for (ChampionshipTeam team : cachedTeams.values()) {
                for (UUID alias : aliases) {
                    team.deleteMember(alias);
                }
                team.getTeam().removeEntry(migration.username());
            }

            if (migration.hasTeamConflict() || migration.resolvedTeamId() == null) return;

            ChampionshipTeam resolvedTeam = getTeamById(migration.resolvedTeamId());
            if (resolvedTeam == null) {
                plugin.getLogger()
                        .warning(
                                LogText.formatModuleLog(
                                        "Team",
                                        "IdentitySync",
                                        MessageConfig.codeText(
                                                "team-manager.apply-identity-migration-1",
                                                migration.username(),
                                                migration.resolvedTeamId())));
                return;
            }
            resolvedTeam.addMember(migration.currentUuid(), migration.username());
            resolvedTeam.getTeam().addEntry(migration.username());
        }

        Player player = Bukkit.getPlayer(migration.currentUuid());
        if (player != null) plugin.getGameManager().leaveSpectating(player);
        else plugin.getGameManager().removeSpectatingPlayerFromList(migration.currentUuid());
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
        LifecycleTasks.Token token;
        try {
            token = teamTasks.token();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }

        if (!username.matches("[A-Za-z0-9_]{3,16}"))
            return CompletableFuture.completedFuture(MemberAddResult.INVALID_PLAYER_NAME);
        String normalizedName = username.toLowerCase(Locale.ROOT);
        if (targetTeam == null || getTeam(targetTeam.getName()) != targetTeam)
            return CompletableFuture.completedFuture(MemberAddResult.TEAM_NOT_FOUND);
        if (targetTeam.getMembers().size() >= CCConfig.TEAM_MAX_MEMBERS)
            return CompletableFuture.completedFuture(MemberAddResult.TEAM_FULL);
        if (!reserveMemberMutation(normalizedName, Set.of(targetTeam.getId())))
            return CompletableFuture.completedFuture(MemberAddResult.OPERATION_IN_PROGRESS);

        CompletableFuture<MemberAddResult> result = token.future();
        result.whenComplete(
                (ignored, failure) -> {
                    if (failure != null && token.isCurrent()) {
                        try {
                            token.publish(
                                    () -> {
                                        releaseMemberMutation(
                                                normalizedName, Set.of(targetTeam.getId()));
                                    });
                        } catch (java.util.concurrent.CancellationException stopped) {
                            /* unload owns cleanup */
                        }
                    }
                });
        plugin.getPlayerManager()
                .resolvePlayerUUID(username, expectedUuid)
                .whenComplete(
                        (uuid, identityFailure) ->
                                dispatchMain(
                                        token,
                                        result,
                                        () -> {
                                            if (identityFailure != null || uuid == null) {
                                                finishMemberMutation(
                                                        normalizedName,
                                                        Set.of(targetTeam.getId()),
                                                        result,
                                                        memberAddFailure(identityFailure));
                                                return;
                                            }
                                            if (getTeam(targetTeam.getName()) != targetTeam) {
                                                finishMemberMutation(
                                                        normalizedName,
                                                        Set.of(targetTeam.getId()),
                                                        result,
                                                        MemberAddResult.TEAM_NOT_FOUND);
                                                return;
                                            }
                                            if (getFormalTeamByPlayer(uuid) != null) {
                                                finishMemberMutation(
                                                        normalizedName,
                                                        Set.of(targetTeam.getId()),
                                                        result,
                                                        MemberAddResult.ALREADY_MEMBER);
                                                return;
                                            }
                                            if (targetTeam.getMembers().size()
                                                    >= CCConfig.TEAM_MAX_MEMBERS) {
                                                finishMemberMutation(
                                                        normalizedName,
                                                        Set.of(targetTeam.getId()),
                                                        result,
                                                        MemberAddResult.TEAM_FULL);
                                                return;
                                            }
                                            dispatchAsync(
                                                    token,
                                                    result,
                                                    () -> {
                                                        MemberAddResult persisted =
                                                                MemberAddResult.DATABASE_ERROR;
                                                        try {
                                                            Set<TeamMemberEntry> sameNameMembers =
                                                                    teamDaoImpl.getTeamMembers(
                                                                            username);
                                                            if (sameNameMembers == null) {
                                                                persisted =
                                                                        MemberAddResult
                                                                                .DATABASE_ERROR;
                                                            } else if (!sameNameMembers.isEmpty()) {
                                                                persisted =
                                                                        MemberAddResult
                                                                                .ALREADY_MEMBER;
                                                            } else if (teamDaoImpl.addTeamMember(
                                                                    targetTeam.getId(),
                                                                    uuid,
                                                                    username)) {
                                                                persisted = MemberAddResult.ADDED;
                                                            }
                                                        } catch (RuntimeException failure) {
                                                            plugin.getLogger()
                                                                    .log(
                                                                            Level.SEVERE,
                                                                            "Unable to add team"
                                                                                    + " member "
                                                                                    + username,
                                                                            failure);
                                                        }
                                                        MemberAddResult finalResult = persisted;
                                                        dispatchMain(
                                                                token,
                                                                result,
                                                                () -> {
                                                                    if (finalResult
                                                                            == MemberAddResult
                                                                                    .ADDED) {
                                                                        targetTeam
                                                                                .getTeam()
                                                                                .addEntry(username);
                                                                        targetTeam.addMember(
                                                                                uuid, username);
                                                                        reconcileMemberAfterTeamChange(
                                                                                uuid);
                                                                        publishTeamChange(
                                                                                "team-member-added");
                                                                    }
                                                                    finishMemberMutation(
                                                                            normalizedName,
                                                                            Set.of(
                                                                                    targetTeam
                                                                                            .getId()),
                                                                            result,
                                                                            finalResult);
                                                                });
                                                    });
                                        }));
        return result;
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
        LifecycleTasks.Token token;
        try {
            token = teamTasks.token();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }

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
        if (targetTeam.getMembers().size() >= CCConfig.TEAM_MAX_MEMBERS)
            return CompletableFuture.completedFuture(MemberMoveResult.TARGET_FULL);
        if (plugin.getGameManager().getTeamCurrentArea(targetTeam) != null
                || currentTeam != null
                        && plugin.getGameManager().getTeamCurrentArea(currentTeam) != null)
            return CompletableFuture.completedFuture(MemberMoveResult.TEAM_ACTIVE);

        Set<Integer> teamIds =
                currentTeam == null
                        ? Set.of(targetTeam.getId())
                        : Set.of(currentTeam.getId(), targetTeam.getId());
        String normalizedName = username.toLowerCase(Locale.ROOT);
        if (!reserveMemberMutation(normalizedName, teamIds))
            return CompletableFuture.completedFuture(MemberMoveResult.FAILED);

        CompletableFuture<MemberMoveResult> result = token.future();
        result.whenComplete(
                (ignored, failure) -> {
                    if (failure != null && token.isCurrent()) {
                        try {
                            token.publish(
                                    () -> {
                                        releaseMemberMutation(normalizedName, teamIds);
                                    });
                        } catch (java.util.concurrent.CancellationException stopped) {
                            /* unload owns cleanup */
                        }
                    }
                });
        dispatchAsync(
                token,
                result,
                () -> {
                    boolean moved = false;
                    try {
                        moved = teamDaoImpl.moveTeamMember(targetTeam.getId(), uuid, username);
                    } catch (RuntimeException failure) {
                        plugin.getLogger()
                                .log(
                                        Level.SEVERE,
                                        "Unable to move team member " + username,
                                        failure);
                    }
                    boolean persisted = moved;
                    dispatchMain(
                            token,
                            result,
                            () -> {
                                if (persisted) {
                                    for (ChampionshipTeam team : cachedTeams.values()) {
                                        team.getTeamMemberEntries().stream()
                                                .filter(member -> member.getUuid().equals(uuid))
                                                .forEach(
                                                        member ->
                                                                team.getTeam()
                                                                        .removeEntry(
                                                                                member
                                                                                        .getUsername()));
                                        team.deleteMember(uuid);
                                    }
                                    targetTeam.addMember(uuid, username);
                                    targetTeam.getTeam().addEntry(username);
                                    reconcileMemberAfterTeamChange(uuid);
                                    publishTeamChange("team-member-moved");
                                }
                                releaseMemberMutation(normalizedName, teamIds);
                                result.complete(
                                        persisted
                                                ? MemberMoveResult.SUCCESS
                                                : MemberMoveResult.FAILED);
                            });
                });
        return result;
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
        LifecycleTasks.Token token;
        try {
            token = teamTasks.token();
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }

        if (getTeam(championshipTeam.getName()) != championshipTeam)
            return CompletableFuture.completedFuture(false);
        TeamMemberEntry member =
                championshipTeam.getTeamMemberEntries().stream()
                        .filter(entry -> entry.getUuid().equals(uuid))
                        .findFirst()
                        .orElse(null);
        if (member == null) return CompletableFuture.completedFuture(false);
        String username = member.getUsername();
        String normalizedName = username.toLowerCase(Locale.ROOT);
        Set<Integer> teamIds = Set.of(championshipTeam.getId());
        if (!reserveMemberMutation(normalizedName, teamIds))
            return CompletableFuture.completedFuture(false);

        CompletableFuture<Boolean> result = token.future();
        result.whenComplete(
                (ignored, failure) -> {
                    if (failure != null && token.isCurrent()) {
                        try {
                            token.publish(
                                    () -> {
                                        releaseMemberMutation(normalizedName, teamIds);
                                    });
                        } catch (java.util.concurrent.CancellationException stopped) {
                            /* unload owns cleanup */
                        }
                    }
                });
        dispatchAsync(
                token,
                result,
                () -> {
                    boolean deleted = false;
                    try {
                        deleted = teamDaoImpl.deleteTeamMember(championshipTeam.getId(), uuid);
                    } catch (RuntimeException failure) {
                        plugin.getLogger()
                                .log(
                                        Level.SEVERE,
                                        "Unable to delete team member " + username,
                                        failure);
                    }
                    boolean persisted = deleted;
                    dispatchMain(
                            token,
                            result,
                            () -> {
                                if (persisted) {
                                    championshipTeam.deleteMember(uuid);
                                    plugin.getVisibilityManager().reconcilePlayer(uuid);
                                    championshipTeam.getTeam().removeEntry(username);
                                    publishTeamChange("team-member-deleted");
                                }
                                finishMemberMutation(normalizedName, teamIds, result, persisted);
                            });
                });
        return result;
    }

    private boolean reserveMemberMutation(String normalizedName, Set<Integer> teamIds) {
        synchronized (cachedTeams) {
            if (replacingRoster
                    || pendingMemberNames.contains(normalizedName)
                    || teamIds.stream().anyMatch(pendingTeamDeletions::contains)
                    || teamIds.stream().anyMatch(pendingMemberTeamIds::contains)) return false;
            pendingMemberNames.add(normalizedName);
            pendingMemberTeamIds.addAll(teamIds);
            return true;
        }
    }

    private void releaseMemberMutation(String normalizedName, Set<Integer> teamIds) {
        synchronized (cachedTeams) {
            pendingMemberNames.remove(normalizedName);
            pendingMemberTeamIds.removeAll(teamIds);
        }
    }

    private <T> void finishMemberMutation(
            String normalizedName, Set<Integer> teamIds, CompletableFuture<T> result, T value) {
        releaseMemberMutation(normalizedName, teamIds);
        result.complete(value);
    }

    private void reconcileMemberAfterTeamChange(UUID uuid) {
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) plugin.getGameManager().leaveSpectating(player);
        else plugin.getGameManager().removeSpectatingPlayerFromList(uuid);
        plugin.getVisibilityManager().reconcilePlayer(uuid);
    }

    /** Prevents a match from freezing a roster while its database mutation is still in flight. */
    public boolean isMutationPending(@NotNull ChampionshipTeam team) {
        return replacingRoster
                || pendingMemberTeamIds.contains(team.getId())
                || pendingTeamDeletions.contains(team.getId());
    }

    public String getTeamInfo(ChampionshipTeam championshipTeam) {
        StringBuilder stringBuilder = new StringBuilder();
        stringBuilder
                .append(
                        MessageConfig.codeText(
                                "team-manager.info-header",
                                championshipTeam.getColorCode(),
                                championshipTeam.getName()))
                .append("\n");

        for (TeamMemberEntry teamMemberEntry : championshipTeam.getTeamMemberEntries()) {
            stringBuilder
                    .append(
                            MessageConfig.codeText(
                                    "team-manager.info-member", teamMemberEntry.getUsername()))
                    .append("\n");
        }

        return LegacyText.translateColorCodes(stringBuilder.toString());
    }

    public void setCollision(boolean collision) {
        for (Team team : scoreboard.getTeams()) {
            if (collision) {
                team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.ALWAYS);
            } else {
                team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
            }
        }
    }

    private void publishTeamChange(String reason) {
        plugin.getRedisManager().publishDatabaseChange(reason, DatabaseSyncDomain.TEAM);
    }
}
