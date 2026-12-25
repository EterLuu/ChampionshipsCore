package ink.ziip.championshipscore.core.daily.queue;

import ink.ziip.championshipscore.core.daily.DailyRules;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** FIFO queue whose indivisible unit is a Party or a solo player. */
public final class DailyQueue {
    private final GameTypeEnum game;
    private final LinkedHashMap<UUID, Group> groups = new LinkedHashMap<>();
    private final LinkedHashMap<UUID, UUID> groupByPlayer = new LinkedHashMap<>();
    private int countdown = -1;
    private long revision;

    public DailyQueue(GameTypeEnum game) {
        this.game = game;
    }

    public GameTypeEnum game() {
        return game;
    }

    public synchronized boolean canAdd(Set<UUID> players, DailyRules rules) {
        if (players.isEmpty()
                || players.size()
                        > (game == GameTypeEnum.LaserShowdown || game == GameTypeEnum.MineHunt
                                ? rules.maxPlayers()
                                : rules.teamSize())) return false;
        return players.stream().noneMatch(groupByPlayer::containsKey);
    }

    public synchronized boolean add(
            @NotNull UUID groupId, @NotNull Set<UUID> players, @NotNull DailyRules rules) {
        if (!canAdd(players, rules) || groups.containsKey(groupId)) return false;
        Group group = new Group(groupId, new LinkedHashSet<>(players));
        groups.put(groupId, group);
        for (UUID player : players) groupByPlayer.put(player, groupId);
        revision++;
        return true;
    }

    public synchronized Set<UUID> removePlayer(UUID player) {
        UUID groupId = groupByPlayer.get(player);
        return groupId == null ? Set.of() : removeGroup(groupId);
    }

    public synchronized Set<UUID> removeGroup(UUID groupId) {
        Group removed = groups.remove(groupId);
        if (removed == null) return Set.of();
        for (UUID member : removed.players()) groupByPlayer.remove(member);
        countdown = -1;
        revision++;
        return removed.players();
    }

    /** Selection is tentative. Leave, migration and cancellation keep their FIFO semantics. */
    private long plannedRevision = -1;

    private DailyRules plannedRules;
    private List<Group> planned;

    public synchronized boolean ready(DailyRules rules) {
        return !selection(rules).isEmpty();
    }

    synchronized List<Group> select(DailyRules rules) {
        countdown = -1;
        return selection(rules);
    }

    private List<Group> selection(DailyRules rules) {
        if (plannedRevision != revision || !rules.equals(plannedRules)) {
            planned = DailySelection.choose(List.copyOf(groups.values()), rules, game);
            plannedRules = rules;
            plannedRevision = revision;
        }
        return planned;
    }

    synchronized List<Group> select(int maximumPlayers) {
        countdown = -1;
        return DailySelection.fill(List.copyOf(groups.values()), maximumPlayers);
    }

    synchronized boolean retains(List<Group> selected) {
        return selected.stream().allMatch(group -> groups.get(group.id()) == group);
    }

    synchronized boolean commit(List<Group> selected) {
        if (!retains(selected)) return false;
        for (Group group : selected) removeGroup(group.id());
        return true;
    }

    public synchronized int size() {
        return groupByPlayer.size();
    }

    public synchronized int groupCount() {
        return groups.size();
    }

    public synchronized Set<UUID> players() {
        return Set.copyOf(groupByPlayer.keySet());
    }

    public synchronized int countdown() {
        return countdown;
    }

    public synchronized void countdown(int value) {
        countdown = value;
    }

    synchronized long revision() {
        return revision;
    }

    record Group(UUID id, LinkedHashSet<UUID> players) {
        Group {
            players = new LinkedHashSet<>(players);
        }

        @Override
        public LinkedHashSet<UUID> players() {
            return new LinkedHashSet<>(players);
        }
    }

    public synchronized boolean contains(UUID player) {
        return groupByPlayer.containsKey(player);
    }
}
