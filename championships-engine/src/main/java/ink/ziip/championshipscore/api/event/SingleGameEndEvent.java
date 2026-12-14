package ink.ziip.championshipscore.api.event;

import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.List;

public class SingleGameEndEvent extends ChampionshipsCoreEvent {
    private final BaseMultiTeamGameInstance gameInstance;
    private final List<ChampionshipTeam> championshipTeams;

    /**
     * List ownership ends here. Arena reset clears the running roster immediately after routing.
     */
    public SingleGameEndEvent(BaseMultiTeamGameInstance gameInstance) {
        this.gameInstance = gameInstance;
        this.championshipTeams = List.copyOf(gameInstance.getGameTeams());
    }

    public BaseMultiTeamGameInstance getGameInstance() {
        return gameInstance;
    }

    public List<ChampionshipTeam> getChampionshipTeams() {
        return championshipTeams;
    }
}
