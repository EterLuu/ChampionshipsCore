package ink.ziip.championshipscore.core.event;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.session.PairedMatchSession;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;

public class TeamGameEndEvent extends ChampionshipsCoreEvent {
    private final ChampionshipTeam rightChampionshipTeam;
    private final ChampionshipTeam leftChampionshipTeam;
    private final ArenaSlot<?> arenaSlot;

    public TeamGameEndEvent(PairedMatchSession<?> session) {
        arenaSlot = session.slot();
        rightChampionshipTeam = session.rightTeam();
        leftChampionshipTeam = session.leftTeam();
    }

    public ArenaSlot<?> getArenaSlot() {
        return arenaSlot;
    }

    public ChampionshipTeam getRightChampionshipTeam() {
        return rightChampionshipTeam;
    }

    public ChampionshipTeam getLeftChampionshipTeam() {
        return leftChampionshipTeam;
    }
}
