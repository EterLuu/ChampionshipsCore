package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.presentation.sidebar.SidebarConfiguration;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarFixture;
import ink.ziip.championshipscore.games.bingo.runtime.BingoSession;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;

class BingoSidebarTest {
    @Test
    void localBingoWithoutARoundContributesZeroTasksAndOnlyRequestedRankingRows(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        var file = directory.resolve("scoreboards.yml").toFile();
        BundledYaml.load("scoreboards.yml").save(file);
        var config = SidebarConfiguration.load(file);
        var values = new HashMap<String, String>();
        var area =
                ink.ziip.championshipscore.core.game.instance.InstanceFixture.isolated(
                                BingoSession.class)
                        .slot();
        for (boolean ranking : List.of(true, false)) {
            var lines = ranking ? List.of("{ranking}") : List.of("{viewer.tasks}");
            var expanded = SidebarFixture.expandRanking(area, config, values, lines);
            assertEquals("0", values.get("viewer.tasks"));
            assertEquals(
                    List.of(ranking ? config.value("ranking.none", "") : "{ranking}"), expanded);
        }
    }
}
