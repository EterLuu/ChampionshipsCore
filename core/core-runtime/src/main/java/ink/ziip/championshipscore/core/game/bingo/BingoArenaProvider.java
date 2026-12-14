package ink.ziip.championshipscore.core.game.bingo;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.spi.game.bingo.BingoContent;

public interface BingoArenaProvider
        extends BingoContent<ChampionshipTeam, BaseMultiTeamGameInstance> {}
