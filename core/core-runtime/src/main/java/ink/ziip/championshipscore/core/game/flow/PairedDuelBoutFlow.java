package ink.ziip.championshipscore.core.game.flow;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.event.TeamGameEndEvent;
import ink.ziip.championshipscore.core.game.session.PairedMatchSession;

import java.util.*;
import java.util.function.BiConsumer;

/** Snapshot opponent attribution before transient team membership can change. */
public final class PairedDuelBoutFlow extends SingleBoutFlow {
    private final Map<UUID, ChampionshipTeam> rivals;

    public PairedDuelBoutFlow(List<ChampionshipTeam> teams) {
        if (teams.size() != 2 || teams.getFirst().getId() == teams.getLast().getId())
            throw new IllegalArgumentException("Expected two opponents");
        Map<UUID, ChampionshipTeam> map = new HashMap<>();
        for (int side = 0; side < 2; side++) {
            var members = teams.get(side).getMembers();
            if (members.isEmpty()) throw new IllegalArgumentException("Empty duel team");
            for (var id : members)
                if (map.put(id, teams.get(1 - side)) != null)
                    throw new IllegalArgumentException("Duplicate participant");
        }
        rivals = Map.copyOf(map);
    }

    public void submit(Set<UUID> recipients, BiConsumer<UUID, ChampionshipTeam> submit) {
        for (var id : recipients) if (rivals.containsKey(id)) submit.accept(id, rivals.get(id));
    }

    public TeamGameEndEvent result(PairedMatchSession<?> session) {
        return new TeamGameEndEvent(session);
    }
}
