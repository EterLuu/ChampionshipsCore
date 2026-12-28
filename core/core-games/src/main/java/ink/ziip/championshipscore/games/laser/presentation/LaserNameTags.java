package ink.ziip.championshipscore.games.laser.presentation;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;

import net.kyori.adventure.text.format.NamedTextColor;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Match-owned name-tag suppression. Existing teams retain their members and presentation; only
 * NAME_TAG_VISIBILITY changes. Unassigned entries use a temporary, otherwise ordinary team. Board
 * leases are shared so releasing one match cannot restore another match's active tags.
 */
public final class LaserNameTags implements AutoCloseable {
    private static final Map<Scoreboard, BoardState> BOARDS = new IdentityHashMap<>();
    private final Plugin plugin;
    private final ArenaSlot<?> slot;
    private final Map<UUID, String> groups = new HashMap<>();
    private final Map<UUID, NamedTextColor> colors = new HashMap<>();
    private final Map<UUID, Scoreboard> originalBoards = new HashMap<>();
    private Scoreboard spectatorBoard;
    private Scoreboard contestantBoard;
    private final PlatformScheduler scheduler;
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<UUID, Scoreboard> viewerBoards = new HashMap<>();
    private final Set<Scoreboard> heldBoards =
            java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private Set<UUID> roster = Set.of();
    private boolean closed;

    public LaserNameTags(Plugin plugin, ArenaSlot<?> slot, Collection<ChampionshipTeam> teams) {
        this.slot = slot;
        for (var team : teams) {
            var color = TeamColors.parse(team.getColorCode());
            for (var id : team.getMembers()) {
                groups.put(id, "ls" + Integer.toUnsignedString(team.getId()));
                if (color != null) colors.put(id, NamedTextColor.nearestTo(color));
            }
        }
        this.plugin = plugin;
        scheduler = new PlatformScheduler(plugin);
    }

    /** Resolves each name and scoreboard on that viewer's current entity thread. */
    public synchronized void refresh(Collection<UUID> participants) {
        if (closed) return;
        var all = new HashSet<>(participants);
        all.addAll(slot.getSpectatorUniqueIds());
        roster = Set.copyOf(all);
        for (UUID id : Set.copyOf(originalBoards.keySet())) if (!roster.contains(id)) restore(id);
        names.keySet().retainAll(participants);
        viewerBoards.keySet().retainAll(roster);
        reconcileBoards();
        for (UUID id : roster) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) {
                remove(id);
                continue;
            }
            Runnable capture = () -> capture(player, id);
            if (Bukkit.isOwnedByCurrentRegion(player)) capture.run();
            else if (!scheduler.runEntity(player, capture, () -> retired(player, id)))
                retired(player, id);
        }
    }

    private synchronized void capture(Player player, UUID id) {
        if (closed
                || !plugin.isEnabled()
                || !roster.contains(id)
                || !player.isOnline()
                || Bukkit.getPlayer(id) != player) return;
        if (slot.isManagedSpectator(player)) {
            showSpectator(player);
            return;
        }
        if (!slot.getParticipantUniqueIds().contains(id)) return;
        String name = player.getName();
        String previousName = names.put(id, name);
        if (!name.equals(previousName)) syncMirrors();
        Scoreboard board = player.getScoreboard();
        if (board == spectatorBoard) {
            restore(id);
            board = player.getScoreboard();
        }
        if (board != contestantBoard && !matchesRoster(board)) {
            if (contestantBoard == null)
                contestantBoard = Bukkit.getScoreboardManager().getNewScoreboard();
            syncMirror(contestantBoard, false);
            originalBoards.put(id, board);
            player.setScoreboard(contestantBoard);
            board = contestantBoard;
        }
        Scoreboard previousBoard = viewerBoards.put(id, board);
        // refresh() has already checked all existing boards for external changes.
        if (!name.equals(previousName)) reconcileBoards();
        else if (board != previousBoard) reconcileBoards(board);
    }

    private boolean matchesRoster(Scoreboard board) {
        var byGroup = new HashMap<String, Team>();
        var seen = new HashSet<Team>();
        for (var e : names.entrySet()) {
            Team team = board.getEntryTeam(e.getValue());
            if (team == null) return false;
            var previous = byGroup.putIfAbsent(group(e.getKey()), team);
            if (previous == null ? !seen.add(team) : !previous.equals(team)) return false;
        }
        return true;
    }

    private String group(UUID id) {
        return groups.getOrDefault(id, "u" + Integer.toUnsignedString(id.hashCode()));
    }

    private void syncMirrors() {
        if (spectatorBoard != null) syncMirror(spectatorBoard, true);
        if (contestantBoard != null) syncMirror(contestantBoard, false);
    }

    private void syncMirror(Scoreboard board, boolean spectator) {
        names.forEach(
                (id, name) -> {
                    mirrorEntry(board, group(id), name, spectator);
                    mirrorColor(board.getTeam(group(id)), colors.get(id));
                });
    }

    static void mirrorEntry(Scoreboard board, String group, String name, boolean spectator) {
        Team team = board.getTeam(group);
        if (team == null) {
            team = board.registerNewTeam(group);
            team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
        }
        var rule = spectator ? Team.OptionStatus.ALWAYS : Team.OptionStatus.FOR_OTHER_TEAMS;
        if (team.getOption(Team.Option.NAME_TAG_VISIBILITY) != rule)
            team.setOption(Team.Option.NAME_TAG_VISIBILITY, rule);
        if (!team.equals(board.getEntryTeam(name))) team.addEntry(name);
    }

    /** Private boards need the team colour too: it tints name tags and glowing outlines. */
    static void mirrorColor(Team team, NamedTextColor color) {
        if (color != null && (!team.hasColor() || !color.equals(team.color()))) team.color(color);
    }

    public synchronized void showSpectator(Player viewer) {
        if (closed) return;
        var id = viewer.getUniqueId();
        if (viewerBoards.remove(id) != null) reconcileBoards();
        if (spectatorBoard == null)
            spectatorBoard = Bukkit.getScoreboardManager().getNewScoreboard();
        if (viewer.getScoreboard() == spectatorBoard) return;
        if (viewer.getScoreboard() != contestantBoard)
            originalBoards.put(id, viewer.getScoreboard());
        syncMirror(spectatorBoard, true);
        viewer.setScoreboard(spectatorBoard);
    }

    public synchronized void restore(UUID id) {
        var original = originalBoards.remove(id);
        if (original == null) return;
        var player = Bukkit.getPlayer(id);
        if (player == null) return;
        Runnable release =
                () -> {
                    if (Bukkit.getPlayer(id) == player
                            && (player.getScoreboard() == spectatorBoard
                                    || player.getScoreboard() == contestantBoard))
                        player.setScoreboard(original);
                };
        if (Bukkit.isOwnedByCurrentRegion(player)) release.run();
        else scheduler.runEntity(player, release, () -> {});
    }

    private synchronized void retired(Player player, UUID id) {
        Player current = Bukkit.getPlayer(id);
        if (current == null || current == player) remove(id);
    }

    public synchronized void remove(UUID id) {
        restore(id);
        names.remove(id);
        viewerBoards.remove(id);
        reconcileBoards();
    }

    private void reconcileBoards() {
        reconcileBoards(null);
    }

    private void reconcileBoards(Scoreboard capturedBoard) {
        Set<Scoreboard> wanted = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        if (!closed) wanted.addAll(viewerBoards.values());
        synchronized (BOARDS) {
            for (Scoreboard board : java.util.List.copyOf(heldBoards)) {
                if (wanted.contains(board)) continue;
                BoardState state = BOARDS.get(board);
                if (state != null) {
                    state.release(this);
                    if (state.empty()) BOARDS.remove(board);
                }
                heldBoards.remove(board);
            }
            Set<String> entries = Set.copyOf(names.values());
            for (Scoreboard board : wanted) {
                if (capturedBoard != null && board != capturedBoard) continue;
                BOARDS.computeIfAbsent(board, BoardState::new).update(this, entries);
                heldBoards.add(board);
            }
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        Set.copyOf(originalBoards.keySet()).forEach(this::restore);
        names.clear();
        viewerBoards.clear();
        roster = Set.of();
        reconcileBoards();
    }

    /** Pure scoreboard ownership; no Player references or gameplay/spectator identity. */
    static final class BoardState {
        private record Lease(Team team, Team.OptionStatus original) {}

        private final Scoreboard board;
        private final Map<Object, Set<String>> scopes = new IdentityHashMap<>();
        private final Map<String, Lease> leases = new LinkedHashMap<>();
        private final Map<String, Team> temporary = new HashMap<>();

        BoardState(Scoreboard board) {
            this.board = board;
        }

        void update(Object owner, Set<String> entries) {
            scopes.put(owner, Set.copyOf(entries));
            apply();
        }

        void release(Object owner) {
            scopes.remove(owner);
            apply();
        }

        boolean empty() {
            return scopes.isEmpty();
        }

        private void apply() {
            Set<String> entries = new HashSet<>();
            scopes.values().forEach(entries::addAll);
            Map<String, Team> wanted = new LinkedHashMap<>();
            Set<String> fallback = new HashSet<>();
            for (String entry : entries) {
                Team team = board.getEntryTeam(entry);
                if (team == null || team.equals(temporary.get(entry))) fallback.add(entry);
                else wanted.put(team.getName(), team);
            }
            for (var iterator = leases.entrySet().iterator(); iterator.hasNext(); ) {
                var entry = iterator.next();
                if (!registered(entry.getValue().team())
                        || wanted.containsKey(entry.getKey())
                                && !entry.getValue().team().equals(wanted.get(entry.getKey()))) {
                    iterator.remove();
                } else if (!wanted.containsKey(entry.getKey())) {
                    restore(entry.getValue());
                    iterator.remove();
                }
            }
            for (var entry : wanted.entrySet()) {
                Team team = entry.getValue();
                Team.OptionStatus current = team.getOption(Team.Option.NAME_TAG_VISIBILITY);
                if (!leases.containsKey(entry.getKey())
                        || current != Team.OptionStatus.FOR_OTHER_TEAMS)
                    leases.put(entry.getKey(), new Lease(team, current));
                // CraftTeam broadcasts a team packet even for an unchanged option.
                if (current != Team.OptionStatus.FOR_OTHER_TEAMS)
                    team.setOption(
                            Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.FOR_OTHER_TEAMS);
            }
            // A plugin can remove native memberships between captures. Never group unrelated
            // players on the same fallback team, even for the remainder of a refresh.
            temporary
                    .entrySet()
                    .removeIf(
                            entry -> {
                                Team team = entry.getValue();
                                if (!registered(team)) return true;
                                if (fallback.contains(entry.getKey())) return false;
                                team.unregister();
                                return true;
                            });
            for (String name : fallback) {
                Team team =
                        temporary.computeIfAbsent(
                                name,
                                ignored -> {
                                    String id =
                                            "laser"
                                                    + UUID.randomUUID()
                                                            .toString()
                                                            .replace("-", "")
                                                            .substring(0, 10);
                                    var created = board.registerNewTeam(id);
                                    created.setOption(
                                            Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
                                    created.setOption(
                                            Team.Option.NAME_TAG_VISIBILITY,
                                            Team.OptionStatus.FOR_OTHER_TEAMS);
                                    return created;
                                });
                if (!team.equals(board.getEntryTeam(name))) team.addEntry(name);
            }
        }

        private static boolean registered(Team team) {
            try {
                return team.getScoreboard() != null;
            } catch (IllegalStateException ignored) {
                return false;
            }
        }

        private static void restore(Lease lease) {
            if (lease.original() != Team.OptionStatus.FOR_OTHER_TEAMS
                    && lease.team().getOption(Team.Option.NAME_TAG_VISIBILITY)
                            == Team.OptionStatus.FOR_OTHER_TEAMS)
                lease.team().setOption(Team.Option.NAME_TAG_VISIBILITY, lease.original());
        }
    }
}
