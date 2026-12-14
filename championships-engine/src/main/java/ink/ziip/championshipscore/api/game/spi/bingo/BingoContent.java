package ink.ziip.championshipscore.api.game.spi.bingo;

import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;

import org.bukkit.Material;

import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;

public interface BingoContent {
    boolean startLocal(BingoStartRequest request, Predicate<BaseMultiTeamGameInstance> admit);

    CompletionStage<Boolean> reloadContentConfiguration();

    int dailyVoteSeconds();

    int dailyGenesisSeconds();

    int dailyGenesisOptions();

    boolean dailyRemixEnabled();

    double dailyRemixChance();

    List<Material> genesisItems();
}
