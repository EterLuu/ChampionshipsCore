package ink.ziip.championshipscore.spi.game.bingo;

import org.bukkit.Material;

import java.util.List;
import java.util.concurrent.CompletionStage;

public interface BingoContent {

    CompletionStage<Boolean> reloadContentConfiguration();

    int dailyVoteSeconds();

    int dailyGenesisSeconds();

    int dailyGenesisOptions();

    boolean dailyRemixEnabled();

    double dailyRemixChance();

    List<Material> genesisItems();
}
