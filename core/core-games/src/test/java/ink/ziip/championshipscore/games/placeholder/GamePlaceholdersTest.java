package ink.ziip.championshipscore.games.placeholder;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.core.integration.papi.BasePlaceholder;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

class GamePlaceholdersTest {
    @Test
    void contributesEveryExpansionOnceIncludingBothSkyIslandModes() {
        var expansions = new GamePlaceholders().create(null);
        List<String> ids = expansions.stream().map(BasePlaceholder::getIdentifier).toList();
        var expected =
                Set.of(
                        "acerace",
                        "battlebox",
                        "bingo",
                        "buildmart",
                        "craftingfeast",
                        "decarnival",
                        "dodgebolt",
                        "hotycodydusky",
                        "lasershowdown",
                        "parkourtag",
                        "parkourwarrior",
                        "tgttos",
                        "tntrun",
                        "skywars",
                        "skyblockle");
        assertEquals(expected.size(), ids.size());
        assertEquals(expected, Set.copyOf(ids));
    }
}
