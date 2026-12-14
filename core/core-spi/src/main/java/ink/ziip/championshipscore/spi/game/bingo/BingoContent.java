package ink.ziip.championshipscore.spi.game.bingo;

import org.bukkit.Material;

import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;

public interface BingoContent<T, A> {
    boolean startLocal(BingoStartRequest<T> request, Predicate<A> admit);

    CompletionStage<Boolean> reloadContentConfiguration();

    int dailyVoteSeconds();

    int dailyGenesisSeconds();

    int dailyGenesisOptions();

    boolean dailyRemixEnabled();

    double dailyRemixChance();

    List<Material> genesisItems();
}
