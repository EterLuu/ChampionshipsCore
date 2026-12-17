package ink.ziip.championshipscore.games.bingo.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import ink.ziip.championshipscore.games.bingo.card.BingoCard;
import ink.ziip.championshipscore.games.bingo.card.CardSize;
import ink.ziip.championshipscore.games.bingo.task.GameTask;
import ink.ziip.championshipscore.games.bingo.task.ItemTask;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.MapColorMatcher;
import ink.ziip.championshipscore.platform.bukkit.map.VirtualMapChannel;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

class BingoCardMapRendererTest {
    @Test
    void completionRefreshesToFullOwnBorderEvenAfterFourOtherTeams() {
        for (int tiers : new int[] {0, 2, 4, 6}) {
            BingoCard card = card();
            GameTask task = card.getTasks().getFirst();
            BingoCardMapRenderer renderer =
                    new BingoCardMapRenderer(card, "own", NamedTextColor.GREEN, tiers);
            Pixels pixels = new Pixels();
            pixels.paint(renderer);

            complete(task, "red", NamedTextColor.RED);
            complete(task, "blue", NamedTextColor.BLUE);
            pixels.paint(renderer);
            assertTrue(pixels.firstBorder().contains(palette(NamedTextColor.RED)));
            assertTrue(pixels.firstBorder().contains(palette(NamedTextColor.BLUE)));

            complete(task, "yellow", NamedTextColor.YELLOW);
            complete(task, "white", NamedTextColor.WHITE);
            pixels.paint(renderer);
            complete(task, "own", NamedTextColor.GREEN);
            pixels.paint(renderer);
            assertEquals(Set.of(palette(NamedTextColor.GREEN)), pixels.firstBorder());

            complete(task, "late", NamedTextColor.AQUA);
            pixels.paint(renderer);
            assertEquals(Set.of(palette(NamedTextColor.GREEN)), pixels.firstBorder());
        }
    }

    @Test
    void standaloneSendsTheTightBorderRectangle() {
        var card = card();
        var renderer = new BingoCardMapRenderer(card, "own", NamedTextColor.GREEN);
        var pixels = new Pixels();
        pixels.paint(renderer);
        assertEquals(16384, pixels.writes);
        pixels.writes = 0;
        pixels.paint(renderer);
        assertEquals(0, pixels.writes);
        complete(card.getTasks().getFirst(), "own", NamedTextColor.GREEN);
        pixels.paint(renderer);
        assertEquals(22 * 22, pixels.writes);
        assertEquals(Set.of(palette(NamedTextColor.GREEN)), pixels.firstBorder());
        pixels.writes = 0;
        pixels.channel.reset();
        pixels.paint(renderer);
        assertEquals(16384, pixels.writes);
    }

    @Test
    void spectatorKeepsAllCompletionColors() {
        BingoCard card = card();
        complete(card.getTasks().getFirst(), "red", NamedTextColor.RED);
        complete(card.getTasks().getFirst(), "blue", NamedTextColor.BLUE);
        Pixels pixels = new Pixels();
        pixels.paint(new BingoCardMapRenderer(card, null, null));
        assertEquals(
                Set.of(palette(NamedTextColor.RED), palette(NamedTextColor.BLUE)),
                pixels.firstBorder());
    }

    @Test
    void playerAndSpectatorBordersShowAtMostSixTeams() {
        for (String viewer : new String[] {"own", null}) {
            BingoCard card = card();
            GameTask task = card.getTasks().getFirst();
            BingoCardMapRenderer renderer =
                    new BingoCardMapRenderer(
                            card, viewer, viewer == null ? null : NamedTextColor.GREEN);
            Pixels pixels = new Pixels();
            Set<Color> expected = new HashSet<>();
            TextColor[] colors = {
                NamedTextColor.RED,
                NamedTextColor.BLUE,
                NamedTextColor.YELLOW,
                NamedTextColor.WHITE,
                NamedTextColor.AQUA,
                NamedTextColor.GOLD
            };
            for (int index = 0; index < colors.length; index++) {
                complete(task, "other-" + index, colors[index]);
                expected.add(palette(colors[index]));
                pixels.paint(renderer);
                assertEquals(expected, pixels.firstBorder());
            }

            complete(task, "seventh", NamedTextColor.DARK_PURPLE);
            pixels.paint(renderer);
            assertEquals(expected, pixels.firstBorder());
            complete(task, "own", NamedTextColor.GREEN);
            pixels.paint(renderer);
            assertEquals(
                    viewer == null ? expected : Set.of(palette(NamedTextColor.GREEN)),
                    pixels.firstBorder());
        }
    }

    @Test
    void liveRowsColumnsAndBothDiagonalsAppearOnlyWhenOwnLineIsComplete() {
        int[][] lines = {{0, 1, 2}, {0, 3, 6}, {0, 4, 8}, {2, 4, 6}};
        int[][] gaps = {{51, 40}, {40, 51}, {52, 52}, {76, 52}};
        for (int index = 0; index < lines.length; index++) {
            BingoCard card = card();
            BingoCardMapRenderer renderer =
                    new BingoCardMapRenderer(card, "own", NamedTextColor.GREEN);
            Pixels pixels = new Pixels();
            for (int cell : lines[index])
                complete(card.getTasks().get(cell), "other", NamedTextColor.RED);
            complete(card.getTasks().get(lines[index][0]), "own", NamedTextColor.GREEN);
            complete(card.getTasks().get(lines[index][1]), "own", NamedTextColor.GREEN);
            pixels.paint(renderer);
            int x = gaps[index][0], y = gaps[index][1];
            assertNotEquals(palette(NamedTextColor.GREEN), pixels.colors[y][x]);

            complete(card.getTasks().get(lines[index][2]), "own", NamedTextColor.GREEN);
            pixels.paint(renderer);
            assertEquals(palette(NamedTextColor.GREEN), pixels.colors[y][x]);
        }
    }

    private static BingoCard card() {
        ArrayList<GameTask> tasks = new ArrayList<>();
        for (int cell = 0; cell < 9; cell++) tasks.add(new GameTask(new ItemTask(Material.STONE)));
        return new BingoCard(CardSize.X3, tasks);
    }

    private static void complete(GameTask task, String team, TextColor color) {
        assertTrue(
                task.complete(new GameTask.Completion(null, Component.empty(), color, team, 1L)));
    }

    private static Color palette(TextColor color) {
        return MapColorMatcher.color(
                MapColorMatcher.matchColor(color.red(), color.green(), color.blue()));
    }

    private static final class Pixels {
        int writes;
        final Color[][] colors = new Color[128][128];
        final Player viewer = mock(Player.class);
        final VirtualMapChannel channel =
                new VirtualMapChannel(
                        2,
                        (p, id, scale, icons, patch) -> {
                            for (int z = 0; z < patch.rows(); z++)
                                for (int x = 0; x < patch.columns(); x++) {
                                    var color =
                                            MapColorMatcher.color(
                                                    patch.pixels()[z * patch.columns() + x]);
                                    writes++;
                                    colors[z + patch.z()][x + patch.x()] = color;
                                }
                        });

        void paint(BingoCardMapRenderer renderer) {
            renderer.render(channel);
            channel.push(viewer, List.of());
        }

        Set<Color> firstBorder() {
            Set<Color> result = new HashSet<>();
            for (int y = 1; y < 23; y++) {
                for (int x = 1; x < 23; x++) {
                    if (x < 3 || x >= 21 || y < 3 || y >= 21) result.add(colors[28 + y][28 + x]);
                }
            }
            return result;
        }
    }
}
