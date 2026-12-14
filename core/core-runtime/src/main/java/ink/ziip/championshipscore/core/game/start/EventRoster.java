package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.*;

/** The ordered sides and registered members accepted for one formal event. */
public final class EventRoster {
    private final List<ChampionshipTeam> teams;
    private final Map<ChampionshipTeam, Set<UUID>> members;

    public EventRoster(List<ChampionshipTeam> teams) {
        this.teams = List.copyOf(teams);
        members = new HashMap<>();
        for (var team : this.teams) members.put(team, team.getMembers());
    }

    public List<ChampionshipTeam> teams() {
        return teams;
    }

    public boolean includes(ChampionshipTeam team) {
        return members.containsKey(team);
    }

    public boolean includes(UUID player) {
        return members.values().stream().anyMatch(roster -> roster.contains(player));
    }

    public boolean unchanged() {
        return teams.stream().allMatch(team -> members.get(team).equals(team.getMembers()));
    }
}
