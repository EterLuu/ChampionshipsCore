package ink.ziip.championshipscore.core.daily.queue;

import ink.ziip.championshipscore.core.daily.DailyRules;
import ink.ziip.championshipscore.minehunt.rules.MineHuntPreference;

import java.util.*;

/** The selected entries stay in the FIFO queue until the adapter commits their match. */
public final class DailyMineHuntPreferences {
    private final DailyRules rules;
    private final int huntersPerRunner;
    private final List<DailyQueue.Group> groups;
    private final Map<UUID, MineHuntPreference> choices = new LinkedHashMap<>();
    private int seconds;

    DailyMineHuntPreferences(
            List<DailyQueue.Group> groups, DailyRules rules, int huntersPerRunner, int seconds) {
        this.groups = new ArrayList<>(groups);
        this.rules = rules;
        this.huntersPerRunner = huntersPerRunner;
        this.seconds = seconds;
        for (var group : groups)
            for (UUID id : group.players()) choices.put(id, MineHuntPreference.RANDOM);
    }

    public int seconds() {
        return seconds;
    }

    Set<UUID> players() {
        return Set.copyOf(choices.keySet());
    }

    List<DailyQueue.Group> groups() {
        return List.copyOf(groups);
    }

    public MineHuntPreference preference(UUID id) {
        return choices.get(id);
    }

    public boolean choose(UUID id, MineHuntPreference preference) {
        return preference != null && seconds > 0 && choices.replace(id, preference) != null;
    }

    Set<UUID> leave(UUID id) {
        for (var iterator = groups.iterator(); iterator.hasNext(); ) {
            var members = iterator.next().players();
            if (members.contains(id)) {
                iterator.remove();
                members.forEach(choices::remove);
                if (choices.size() < Math.max(2, rules.minPlayers())) cancel();
                return members;
            }
        }
        return Set.of();
    }

    void cancel() {
        seconds = -1;
    }

    boolean tick() {
        return seconds > 0 && --seconds == 0;
    }

    List<Set<UUID>> teams() {
        return seconds == 0
                ? DailyTeamAllocator.hunt(groups, rules, huntersPerRunner, choices)
                : List.of();
    }
}
