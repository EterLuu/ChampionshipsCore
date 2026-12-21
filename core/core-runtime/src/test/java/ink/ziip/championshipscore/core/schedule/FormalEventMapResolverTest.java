package ink.ziip.championshipscore.core.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ink.ziip.championshipscore.core.daily.DailyGameRegistry;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.start.GameStartRules;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

class FormalEventMapResolverTest {
    @Test
    void integrationGuideCoversTheRegisteredTopologyAndRoundPlans() throws IOException {
        var root = Path.of("").toAbsolutePath();
        if (!Files.isDirectory(root.resolve("docs"))) root = root.getParent().getParent();
        var guide = Files.readString(root.resolve("docs/04-development/06-game-integration.md"));
        var rows =
                guide.lines()
                        .dropWhile(line -> !line.equals("## 游戏接入表"))
                        .skip(1)
                        .takeWhile(line -> !line.startsWith("## "))
                        .filter(line -> line.startsWith("| `"))
                        .map(line -> line.split("[|]"))
                        .collect(
                                Collectors.toMap(
                                        cells ->
                                                GameTypeEnum.valueOf(
                                                        cells[1].strip().replace("`", "")),
                                        cells -> cells));
        assertEquals(EnumSet.allOf(GameTypeEnum.class), rows.keySet());
        rows.forEach(
                (game, cells) -> {
                    var topology = GameStartRules.topology(game);
                    String label =
                            switch (topology) {
                                case PAIRED_COPIES -> "双队副本";
                                case PAIRED_FINAL -> "决赛";
                                case MULTI_TEAM -> "多队";
                            };
                    assertEquals("`" + game.commandName() + "`", cells[2].strip(), game.name());
                    assertEquals(label, cells[3].strip(), game.name());
                    assertEquals(
                            GameStartRules.internalArenas(game) ? "是" : "否",
                            cells[4].strip(),
                            game.name());
                    assertEquals(
                            DailyGameRegistry.supportedGames().contains(game) ? "有" : "无",
                            cells[6].strip(),
                            game.name());
                    String rotation = cells[5].strip();
                    if (game == GameTypeEnum.MineHunt) {
                        assertEquals("仅日常", rotation);
                        assertEquals("有", cells[6].strip());
                        return;
                    }
                    if (FinaleGameRegistry.isRegistered(game)) {
                        assertEquals("决赛", rotation, game.name());
                        return;
                    }
                    var maps = List.of("a", "b");
                    List<String> expected =
                            switch (rotation) {
                                case "按序" -> maps;
                                case "首图三轮" -> List.of("a", "a", "a");
                                case "循环三轮" -> List.of("a", "b", "a");
                                case "配对" ->
                                        Collections.nCopies(
                                                FormalPairingScheduler.totalRounds(6), "a");
                                default -> throw new AssertionError(game.name() + " " + rotation);
                            };
                    assertEquals(
                            expected, FormalEventMapResolver.roundMaps(game, maps, 6), game.name());
                });
    }

    @Test
    void roundSelectionCyclesUpToThreeMapsAndLeavesAnEmptySelectionEmpty() {
        var examples =
                Map.of(
                        List.<String>of(), List.<String>of(),
                        List.of("raft"), List.of("raft", "raft", "raft"),
                        List.of("a", "b"), List.of("a", "b", "a"),
                        List.of("a", "b", "c", "d"), List.of("a", "b", "c"));
        for (var example : examples.entrySet()) {
            assertEquals(
                    example.getValue(),
                    FormalEventMapResolver.cycle(example.getKey(), 3),
                    "selected=" + example.getKey());
        }
    }

    @Test
    void mapsAreFrozenBeforeConfigurationChanges() {
        var configured = new ArrayList<>(List.of("raft"));
        var rounds = FormalEventMapResolver.cycle(configured, 3);
        configured.clear();
        assertEquals(List.of("raft", "raft", "raft"), rounds);
        assertThrows(UnsupportedOperationException.class, () -> rounds.set(0, "other"));
    }

    @Test
    void cycleSupportsOtherRoundCounts() {
        assertEquals(List.of(), FormalEventMapResolver.cycle(List.of("a", "b"), 0));
        assertEquals(
                List.of("a", "b", "a", "b"), FormalEventMapResolver.cycle(List.of("a", "b"), 4));
    }
}
