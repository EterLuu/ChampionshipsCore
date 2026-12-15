package ink.ziip.championshipscore.core.event;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;

import java.util.List;

public class SingleGameEndEvent extends ChampionshipsCoreEvent {
    private final ArenaSlot<?> gameInstance;
    private final List<ChampionshipTeam> championshipTeams;

    /**
     * List ownership ends here. Arena reset clears the running roster immediately after routing.
     */
    public SingleGameEndEvent(MultiTeamMatchSession<?> session) {
        this(session.slot());
    }

    public ArenaSlot<?> getArenaSlot() {
        return gameInstance;
    }

    public SingleGameEndEvent(ArenaSlot<?> gameInstance) {
        this.gameInstance = gameInstance;
        this.championshipTeams = List.copyOf(gameInstance.getGameTeams());
    }

    public ArenaSlot<?> getGameInstance() {
        return gameInstance;
    }

    public List<ChampionshipTeam> getChampionshipTeams() {
        return championshipTeams;
    }
}
