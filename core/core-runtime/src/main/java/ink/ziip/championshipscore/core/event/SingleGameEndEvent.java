package ink.ziip.championshipscore.core.event;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;

import java.util.List;

public class SingleGameEndEvent extends ChampionshipsCoreEvent {
    private final ArenaSlot<?> arenaSlot;
    private final List<ChampionshipTeam> championshipTeams;

    public SingleGameEndEvent(MultiTeamMatchSession<?> session) {
        this(session.slot(), session.teams());
    }

    /** Snapshot the roster before the local session or remote driver releases it. */
    public SingleGameEndEvent(ArenaSlot<?> arenaSlot, List<ChampionshipTeam> teams) {
        this.arenaSlot = arenaSlot;
        championshipTeams = List.copyOf(teams);
    }

    public ArenaSlot<?> getArenaSlot() {
        return arenaSlot;
    }

    public List<ChampionshipTeam> getChampionshipTeams() {
        return championshipTeams;
    }
}
