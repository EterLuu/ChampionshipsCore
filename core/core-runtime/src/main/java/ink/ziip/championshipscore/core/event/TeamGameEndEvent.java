package ink.ziip.championshipscore.core.event;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.session.PairedMatchSession;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;

public class TeamGameEndEvent extends ChampionshipsCoreEvent {
    private final ChampionshipTeam rightChampionshipTeam;
    private final ChampionshipTeam leftChampionshipTeam;
    private final ArenaSlot<?> gameInstance;

    public TeamGameEndEvent(PairedMatchSession<?> session) {
        this(session.slot());
    }

    public ArenaSlot<?> getArenaSlot() {
        return gameInstance;
    }

    public TeamGameEndEvent(ArenaSlot<?> gameInstance) {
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

    public ArenaSlot<?> getGameInstance() {
        return gameInstance;
    }
}
