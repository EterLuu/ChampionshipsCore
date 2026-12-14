package ink.ziip.championshipscore.core.event;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.instance.paired.BasePairedGameInstance;

public class TeamGameEndEvent extends ChampionshipsCoreEvent {
    private final ChampionshipTeam rightChampionshipTeam;
    private final ChampionshipTeam leftChampionshipTeam;
    private final BasePairedGameInstance gameInstance;

    public TeamGameEndEvent(BasePairedGameInstance gameInstance) {
        this.gameInstance = gameInstance;
        this.rightChampionshipTeam =
                java.util.Objects.requireNonNull(gameInstance.getRightChampionshipTeam());
        this.leftChampionshipTeam =
                java.util.Objects.requireNonNull(gameInstance.getLeftChampionshipTeam());
    }

    public ChampionshipTeam getRightChampionshipTeam() {
        return rightChampionshipTeam;
    }

    public ChampionshipTeam getLeftChampionshipTeam() {
        return leftChampionshipTeam;
    }

    public BasePairedGameInstance getGameInstance() {
        return gameInstance;
    }
}
