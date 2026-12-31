package ink.ziip.championshipscore.core.visibility;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.presentation.text.SidelineLabels;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Single lifecycle owner for player-entity visibility. Persistent decisions are UUID based; Bukkit
 * Player instances are resolved only while applying a decision to an online connection.
 */
public final class PlayerVisibilityManager extends BaseManager implements Listener {
    private static final String DEFAULT_OWNER = "system:default";
    private static final PlayerVisibilityState DEFAULT_STATE =
            PlayerVisibilityState.all(
                    DEFAULT_OWNER, MessageConfig.codeText("admin.visibility.unrestricted"));

    private volatile boolean loaded;
    private final Set<UUID> deferred = new HashSet<>();

    private long generation;
    private final Map<UUID, PlayerVisibilityState> states = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> sessionByPlayer = new ConcurrentHashMap<>();

    public PlayerVisibilityManager(RuntimePlugin plugin) {
        super(plugin);
    }

    /** Mode and inventory events can reconcile synchronously inside a participant restore. */
    public void deferReconciliation(UUID id, Runnable restore) {
        boolean outer = deferred.add(id);
        try {
            restore.run();
        } finally {
            if (outer) {
                deferred.remove(id);
                reconcilePlayer(id);
            }
        }
    }

    @Override
    public void load() {
        if (loaded) return;
        loaded = true;
        generation++;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        reconcileAll();
    }

    @Override
    public void unload() {
        loaded = false;
        generation++;
        HandlerList.unregisterAll(this);
        states.clear();
        sessionByPlayer.clear();
        if (plugin.getPlayerPackets() != null) plugin.getPlayerPackets().restoreVisibility();
    }

    public void setState(@NotNull UUID viewerId, @NotNull PlayerVisibilityState state) {
        PlayerVisibilityState previous = states.put(viewerId, state);
        if (!state.equals(previous)) reconcileViewer(viewerId);
    }

    public void seeAll(@NotNull UUID viewerId, @NotNull String owner, @NotNull String reason) {
        setState(viewerId, PlayerVisibilityState.all(owner, reason));
    }

    public void seeTeammates(
            @NotNull UUID viewerId, @NotNull String owner, @NotNull String reason) {
        setState(viewerId, PlayerVisibilityState.teammates(owner, reason));
    }

    public void seeSelf(@NotNull UUID viewerId, @NotNull String owner, @NotNull String reason) {
        setState(viewerId, PlayerVisibilityState.self(owner, reason));
    }

    public void seePlayers(
            @NotNull UUID viewerId,
            @NotNull Set<UUID> playerIds,
            @NotNull String owner,
            @NotNull String reason) {
        setState(viewerId, PlayerVisibilityState.players(playerIds, owner, reason));
    }

    /** Adds/removes one UUID from a PLAYERS policy without retaining either live Player object. */
    public void setPlayerVisible(
            @NotNull UUID viewerId,
            @NotNull UUID targetId,
            boolean visible,
            @NotNull String owner,
            @NotNull String reason) {
        if (viewerId.equals(targetId)) return;
        runOnServerThread(
                () -> {
                    states.compute(
                            viewerId,
                            (ignored, current) -> {
                                if (current == null
                                        || current.mode() == PlayerVisibilityMode.ALL
                                        || !current.owner().equals(owner)) {
                                    if (visible) return current;
                                    Set<UUID> currentlyVisible = new HashSet<>();
                                    for (Player online : Bukkit.getOnlinePlayers()) {
                                        UUID onlineId = online.getUniqueId();
                                        if (!onlineId.equals(targetId)
                                                && isVisible(viewerId, onlineId))
                                            currentlyVisible.add(onlineId);
                                    }
                                    return PlayerVisibilityState.players(
                                            currentlyVisible, owner, reason);
                                }
                                if (current.mode() != PlayerVisibilityMode.PLAYERS
                                        && current.mode() != PlayerVisibilityMode.SELF)
                                    return current;
                                Set<UUID> allowed = new HashSet<>(current.playerIds());
                                if (visible) allowed.add(targetId);
                                else allowed.remove(targetId);
                                return PlayerVisibilityState.players(allowed, owner, reason);
                            });
                    reconcilePairNow(viewerId, targetId);
                });
    }

    /** Clears a policy only if it is still owned by the releasing game/module. */
    public void release(@NotNull UUID viewerId, @NotNull String owner) {
        PlayerVisibilityState current = states.get(viewerId);
        if (current != null && current.owner().equals(owner) && states.remove(viewerId, current))
            reconcileViewer(viewerId);
    }

    public void releaseAll(@NotNull Iterable<UUID> viewerIds, @NotNull String owner) {
        for (UUID viewerId : viewerIds) release(viewerId, owner);
    }

    public void assignSession(@NotNull UUID playerId, @NotNull UUID sessionId) {
        UUID previous = sessionByPlayer.put(playerId, sessionId);
        if (!sessionId.equals(previous)) reconcilePlayer(playerId);
    }

    public void clearSession(@NotNull UUID playerId, @NotNull UUID expectedSession) {
        if (sessionByPlayer.remove(playerId, expectedSession)) reconcilePlayer(playerId);
    }

    public void clearSession(@NotNull UUID playerId) {
        if (sessionByPlayer.remove(playerId) != null) reconcilePlayer(playerId);
    }

    public void clearAllSessions() {
        Set<UUID> affected = Set.copyOf(sessionByPlayer.keySet());
        sessionByPlayer.clear();
        for (UUID playerId : affected) reconcilePlayer(playerId);
    }

    /** The packet layer applies viewer preferences after this gameplay policy. */
    public void clearManualOverrides(@NotNull UUID viewerId) {
        reconcileViewer(viewerId);
    }

    public boolean sameSession(@NotNull UUID first, @NotNull UUID second) {
        UUID session = sessionByPlayer.get(first);
        return session != null && session.equals(sessionByPlayer.get(second));
    }

    private record LocatorField(ArenaSlot<?> instance, int partition, UUID session) {}

    /** Locator filtering is independent of Tab and never widens a game's entity policy. */
    public Map<UUID, Set<UUID>> locatorAudiences() {
        Map<UUID, ViewerPolicy> policies = new java.util.HashMap<>();
        Map<LocatorField, List<UUID>> fields = new java.util.HashMap<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            UUID id = online.getUniqueId();
            ViewerPolicy policy = viewerPolicy(id);
            policies.put(id, policy);
            var area = plugin.getGameManager().locatorProvider(id);
            if (area == null) continue;
            int partition = area.locatorArenaOf(id);
            if (partition < 0) continue;
            var field = new LocatorField(area, partition, sessionByPlayer.get(id));
            fields.computeIfAbsent(field, ignored -> new ArrayList<>()).add(id);
        }
        Map<UUID, Set<UUID>> result = new java.util.HashMap<>();
        for (List<UUID> members : fields.values()) {
            for (UUID viewer : members) {
                Set<UUID> allowed = new HashSet<>();
                for (UUID target : members) {
                    if (!viewer.equals(target)
                            && (policies.get(viewer).spectator()
                                    || !policies.get(target).spectator())
                            && isVisible(policies.get(viewer), target)
                            && !hiddenByPackets(viewer, target)) allowed.add(target);
                }
                result.put(viewer, Set.copyOf(allowed));
            }
        }
        return Map.copyOf(result);
    }

    private boolean hiddenByPackets(UUID viewer, UUID target) {
        var packets = plugin.getPlayerPackets();
        return packets != null && packets.hidden(viewer, target);
    }

    public void reconcileAll() {
        runOnServerThread(
                () -> {
                    for (Player viewer : Bukkit.getOnlinePlayers())
                        reconcileViewerNow(viewer.getUniqueId());
                });
    }

    /** Re-applies both directions, which is required after a new Player instance joins. */
    public void reconcilePlayer(@NotNull UUID playerId) {
        runOnServerThread(
                () -> {
                    syncDiscreet(playerId);
                    for (Player online : Bukkit.getOnlinePlayers()) {
                        UUID otherId = online.getUniqueId();
                        if (otherId.equals(playerId)) continue;
                        reconcilePairNow(playerId, otherId);
                        reconcilePairNow(otherId, playerId);
                    }
                });
    }

    public void reconcileViewer(@NotNull UUID viewerId) {
        runOnServerThread(() -> reconcileViewerNow(viewerId));
    }

    private void syncDiscreet(UUID viewerId) {
        var packets = plugin.getPlayerPackets();
        if (packets != null)
            packets.setDiscreet(viewerId, states.getOrDefault(viewerId, DEFAULT_STATE).discreet());
    }

    private void reconcileViewerNow(UUID viewerId) {
        syncDiscreet(viewerId);
        var viewer = viewerPolicy(viewerId);
        for (Player target : Bukkit.getOnlinePlayers()) {
            UUID id = target.getUniqueId();
            if (!viewerId.equals(id)) apply(viewerId, id, isVisible(viewer, id));
        }
    }

    public @NotNull List<String> describe(@NotNull UUID playerId) {
        PlayerVisibilityState state = states.getOrDefault(playerId, DEFAULT_STATE);
        ArenaSlot<?> participant = plugin.getGameManager().getBasePlayerArea(playerId);
        ArenaSlot<?> spectator = plugin.getGameManager().getPlayerSpectatorStatus(playerId);
        var sideline = plugin.getGameManager().presence().presenceOf(playerId).sideline();
        boolean forcedAll =
                plugin.getGameManager().getSpectatorManager().isGameSpectator(playerId)
                        || spectator != null
                        || participant == null;
        int visible = 0;
        int hidden = 0;
        for (Player target : Bukkit.getOnlinePlayers()) {
            if (target.getUniqueId().equals(playerId)) continue;
            if (isVisible(playerId, target.getUniqueId())
                    && !hiddenByPackets(playerId, target.getUniqueId())) visible++;
            else hidden++;
        }
        List<String> result = new ArrayList<>();
        result.add(MessageConfig.codeText("admin.visibility.mode", state.mode(), state.owner()));
        result.add(MessageConfig.codeText("admin.visibility.reason", state.reason()));
        result.add(
                MessageConfig.codeText(
                        "admin.visibility.identity",
                        (plugin.getGameManager().getSpectatorManager().isGameSpectator(playerId)
                                ? sideline != null
                                        ? MessageConfig.codeText(
                                                "admin.visibility.sidelined",
                                                SidelineLabels.of(sideline))
                                        : MessageConfig.codeText("admin.visibility.spectator")
                                : participant != null
                                        ? MessageConfig.codeText("admin.visibility.participant")
                                        : MessageConfig.codeText("admin.visibility.idle")),
                        (forcedAll
                                ? MessageConfig.codeText("admin.visibility.always-visible")
                                : "")));
        result.add(MessageConfig.codeText("admin.visibility.policy"));
        if (!state.teamIds().isEmpty())
            result.add(MessageConfig.codeText("admin.visibility.teams", state.teamIds()));
        if (!state.playerIds().isEmpty())
            result.add(MessageConfig.codeText("admin.visibility.players", state.playerIds()));
        UUID session = sessionByPlayer.get(playerId);
        if (session != null)
            result.add(MessageConfig.codeText("admin.visibility.session", session));
        result.add(MessageConfig.codeText("admin.visibility.counts", visible, hidden));
        return List.copyOf(result);
    }

    public @NotNull PlayerVisibilityState getState(@NotNull UUID playerId) {
        return states.getOrDefault(playerId, DEFAULT_STATE);
    }

    private void reconcilePairNow(UUID viewerId, UUID targetId) {
        apply(viewerId, targetId, isVisible(viewerId, targetId));
    }

    private boolean isVisible(UUID viewerId, UUID targetId) {
        return isVisible(viewerPolicy(viewerId), targetId);
    }

    private record ViewerPolicy(
            UUID id, boolean spectator, ArenaSlot<?> area, ChampionshipTeam team) {}

    private ViewerPolicy viewerPolicy(UUID id) {
        return new ViewerPolicy(
                id,
                plugin.getGameManager().getSpectatorManager().isGameSpectator(id),
                plugin.getGameManager().getBasePlayerArea(id),
                plugin.getTeamManager().getTeamByPlayer(id));
    }

    private boolean isVisible(ViewerPolicy viewer, UUID targetId) {
        UUID viewerId = viewer.id();
        boolean viewerIsSpectator = viewer.spectator();
        if (viewerIsSpectator) return true;
        ArenaSlot<?> participant = viewer.area();
        boolean viewerAlwaysSeesAll = participant == null;
        ChampionshipTeam viewerTeam = viewer.team();
        ChampionshipTeam targetTeam = plugin.getTeamManager().getTeamByPlayer(targetId);
        ArenaSlot<?> targetSpectatorArea =
                plugin.getGameManager().getPlayerSpectatorStatus(targetId);
        ArenaSlot<?> targetParticipantArea = plugin.getGameManager().getBasePlayerArea(targetId);
        boolean targetIsSpectator =
                plugin.getGameManager().getSpectatorManager().isGameSpectator(targetId);
        boolean targetIsCorrespondingSpectator =
                participant != null
                        && (targetSpectatorArea == participant
                                || targetParticipantArea == participant && targetIsSpectator);
        boolean sameTeam = viewerTeam != null && viewerTeam.equals(targetTeam);
        Integer targetTeamId = targetTeam == null ? null : targetTeam.getId();
        return PlayerVisibilityPolicy.allows(
                states.getOrDefault(viewerId, DEFAULT_STATE),
                viewerId,
                targetId,
                viewerAlwaysSeesAll,
                viewerIsSpectator,
                targetIsSpectator,
                targetIsCorrespondingSpectator,
                sameTeam,
                targetTeamId,
                sessionByPlayer.get(viewerId),
                sessionByPlayer.get(targetId));
    }

    private void apply(UUID viewerId, UUID targetId, boolean visible) {
        if (deferred.contains(viewerId) || deferred.contains(targetId)) return;
        var packets = plugin.getPlayerPackets();
        if (packets != null) packets.setVisible(viewerId, targetId, visible);
    }

    private void runOnServerThread(@NotNull Runnable task) {
        if (!loaded) return;
        long expected = generation;
        Runnable fenced =
                () -> {
                    if (loaded && generation == expected) task.run();
                };
        if (Bukkit.isPrimaryThread()) fenced.run();
        else Bukkit.getScheduler().runTask(plugin, fenced);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        reconcilePlayer(playerId);
        long expected = generation;
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (loaded
                                    && expected == generation
                                    && Bukkit.getPlayer(playerId) == player
                                    && player.isOnline()) reconcilePlayer(playerId);
                        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerGameModeChange(PlayerGameModeChangeEvent event) {
        if (!plugin.isEnabled()) return;
        UUID playerId = event.getPlayer().getUniqueId();
        reconcilePlayer(playerId);
    }
}
