package ink.ziip.championshipscore.worker.runtime.bingo;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import ink.ziip.championshipscore.platform.bukkit.bingo.map.MapColorMatcher;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.TaskCellLayout;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.TaskImageAtlas;
import ink.ziip.championshipscore.platform.bukkit.map.VirtualMapChannel;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.protocol.bingo.rules.RemixSchedule;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.worker.support.WorkerPresentationFixture;

import net.kyori.adventure.key.Key;

import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

class WorkerCardMapRendererTest {
    @Test
    void eventAndDailyCardsOnlyRepaintAfterAnAcceptedChangeOrSettlement() {
        for (var mode : List.of(MatchRunMode.EVENT, MatchRunMode.DAILY)) {
            var match = manifest(mode, BingoVariantRules.FIXED_POINTS);
            var board = new WorkerBoard(match);
            var face = board.view(5, null).tasks().getFirst();
            assertSame(face, board.view(null, null).tasks().getFirst());
            var renderer = new WorkerCardMapRenderer(match, 5, null, board);
            var pixels = new PixelCanvas();
            pixels.paint(renderer);
            assertEquals(128 * 128, pixels.colors.size());
            pixels.colors.clear();
            pixels.paint(renderer);
            assertTrue(pixels.colors.isEmpty());
            claim(board, 1, 0);
            claim(board, 2, 0);
            pixels.paint(renderer);
            assertTrue(pixels.colors.size() <= 22 * 22);
            for (int i : pixels.colors.keySet()) {
                assertTrue(i % 128 >= 28 && i % 128 < 52 && i / 128 >= 28 && i / 128 < 52);
            }
            assertEquals(Set.of(palette(255, 0, 0), palette(0, 0, 255)), pixels.border());
            claim(board, 5, 0);
            pixels.paint(renderer);
            assertEquals(Set.of(palette(0, 255, 0)), pixels.border());
            pixels.colors.clear();
            var player = player(5);
            assertTrue(board.complete(player, 0, board.objectivesFor(player.uuid()), 15).isEmpty());
            pixels.paint(renderer);
            assertTrue(pixels.colors.isEmpty());
            board.finish("timer");
            pixels.paint(renderer);
            assertFalse(pixels.colors.isEmpty());
            assertEquals(Set.of(palette(255, 0, 0)), pixels.border());
        }
    }

    @Test
    void playerAndSpectatorBordersShowAtMostSixTeams() {
        var expected =
                Set.of(
                        palette(255, 0, 0),
                        palette(0, 0, 255),
                        palette(255, 255, 0),
                        palette(255, 255, 255),
                        palette(0, 255, 0),
                        palette(0, 255, 255));
        for (Integer viewer : new Integer[] {8, null}) {
            var match = manifest(MatchRunMode.DAILY, BingoVariantRules.FIXED_POINTS);
            var board = new WorkerBoard(match);
            var renderer = new WorkerCardMapRenderer(match, viewer, null, board);
            var pixels = new PixelCanvas();
            for (int i = 1; i <= 8; i++) {
                claim(board, i, 0);
                pixels.paint(renderer);
                if (i >= 6)
                    assertEquals(
                            i == 8 && viewer != null ? Set.of(palette(170, 0, 170)) : expected,
                            pixels.border());
            }
        }
    }

    @Test
    void rowsColumnsAndBothDiagonalsRequireOwnCompletion() {
        int[][] lines = {{0, 1, 2}, {0, 3, 6}, {0, 4, 8}, {2, 4, 6}};
        int[][] gaps = {{51, 40}, {40, 51}, {52, 52}, {76, 52}};
        for (int i = 0; i < lines.length; i++) {
            var match = manifest(MatchRunMode.EVENT, BingoVariantRules.FIXED_POINTS);
            var board = new WorkerBoard(match);
            var renderer = new WorkerCardMapRenderer(match, 5, null, board);
            var pixels = new PixelCanvas();
            for (var cell : lines[i]) claim(board, 1, cell);
            claim(board, 5, lines[i][0]);
            claim(board, 5, lines[i][1]);
            pixels.paint(renderer);
            int gap = gaps[i][1] * 128 + gaps[i][0];
            assertNotEquals(palette(0, 255, 0), pixels.colors.get(gap));
            claim(board, 5, lines[i][2]);
            pixels.paint(renderer);
            assertEquals(palette(0, 255, 0), pixels.colors.get(gap));
        }
    }

    @Test
    void finalFrameRevealsTrueOrderAndOnlyRealLineWinsGetAWinningStroke() {
        var variant =
                new BingoVariantRules(
                        BingoMode.SPEEDRUN, BingoDifficulty.NORMAL, 1, BingoRemix.PARALLAX);
        for (int count : new int[] {2, 3}) {
            var match = manifest(MatchRunMode.DAILY, variant);
            var board = new WorkerBoard(match);
            var before = board.view(1, null);
            assertNotEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8), before.order());
            assertThrows(UnsupportedOperationException.class, () -> before.order().clear());
            for (int cell = 0; cell < count; cell++) claim(board, 5, cell);
            var live = board.view(1, null);
            assertNull(board.viewIfChanged(1, null, live.revision()));
            board.finish(count == 2 ? "timer" : "win-condition");
            var after = board.viewIfChanged(1, null, live.revision());
            assertEquals(5, after.winner());
            assertEquals(count == 3, after.wonByLines());
            assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8), after.order());
            assertTrue(before.details().isEmpty());
            var pixels = new PixelCanvas();
            pixels.paint(new WorkerCardMapRenderer(match, 1, null, board));
            assertEquals(count == 3, palette(0, 255, 0).equals(pixels.colors.get(40 * 128 + 51)));
        }
    }

    private static PlayerSnapshot player(int team) {
        return new PlayerSnapshot(new UUID(0, team), "P" + team, ParticipantRole.PLAYER, team);
    }

    @Test
    void replacementUsesItsFrozenArtAndIgnoresPreviouslyClaimedCells() {
        var game = withLayouts(BingoRemix.VARIATION);
        var board = new WorkerBoard(game);
        var player = player(1);
        var initial = board.view(1, null);
        var obsolete = board.objectivesFor(player.uuid());
        claim(board, 1, 0);
        var next = board.advance().orElseThrow().replacement();
        var frame = board.view(1, null);
        assertSame(initial.tasks().getFirst(), frame.tasks().getFirst());
        assertEquals("batch-0", plain(frame.tasks().get(1)));
        assertTrue(board.complete(player, 1, obsolete, 12).isEmpty());
        var accepted = board.complete(player, 1, next, 12).orElseThrow();
        assertEquals(frame.tasks().get(1).text().name(), accepted.taskName());
        board.advance().orElseThrow();
        var last = board.view(1, null);
        assertSame(frame.tasks().get(1), last.tasks().get(1));
        assertEquals("batch-1", plain(last.tasks().get(2)));
        assertTrue(board.advance().isEmpty());
    }

    @Test
    void personalCardAnnouncementAndSpectatorTeamViewUseTheirOwnFrozenNames() {
        var game = withLayouts(BingoRemix.DIFFERENTIAL);
        var board = new WorkerBoard(game);
        var player = player(1);
        var personal = board.view(1, player.uuid()).tasks().getFirst();
        assertEquals("personal-1", plain(personal));
        assertEquals("team-1", plain(board.view(1, null).tasks().getFirst()));
        assertEquals("Stone", plain(board.view(null, null).tasks().getFirst()));
        assertEquals("personal-2", plain(board.view(2, player(2).uuid()).tasks().getFirst()));
        var accepted =
                board.complete(player, 0, board.objectivesFor(player.uuid()), 10).orElseThrow();
        assertEquals(personal.text().name(), accepted.taskName());
    }

    private static String plain(WorkerTaskDisplay face) {
        return ((net.kyori.adventure.text.TextComponent) face.text().name()).content();
    }

    private static MatchManifest withLayouts(BingoRemix remix) {
        var base = manifest(MatchRunMode.DAILY, BingoVariantRules.FIXED_POINTS);
        var scoring =
                new BingoScoringRules(
                        3,
                        List.of(60, 50),
                        50,
                        2,
                        20,
                        new BingoVariantRules(BingoMode.POINTS, BingoDifficulty.NORMAL, 1, remix));
        var teams = new HashMap<Integer, List<BingoTaskSpec>>();
        var players = new HashMap<UUID, List<BingoTaskSpec>>();
        var batches = new ArrayList<List<BingoTaskSpec>>();
        if (remix == BingoRemix.VARIATION) {
            for (int i = 0; i < RemixSchedule.variationCount(base.durationSeconds()); i++)
                batches.add(namedCard("batch-" + i));
        } else {
            for (int team = 1; team <= 8; team++) {
                teams.put(team, namedCard("team-" + team));
                players.put(player(team).uuid(), namedCard("personal-" + team));
            }
        }
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                base.matchId(),
                1,
                1,
                "worker",
                MatchRunMode.DAILY,
                base.durationSeconds(),
                1,
                "test",
                scoring,
                base.runtimeRules(),
                new BingoDeck(base.deck().base(), teams, players, batches),
                base.teams(),
                base.participants());
    }

    private static List<BingoTaskSpec> namedCard(String label) {
        var fields = new HashMap<>(WorkerPresentationFixture.stone());
        fields.put("display.name", "\"" + label + "\"");
        return java.util.stream.IntStream.range(0, 9)
                .mapToObj(i -> new BingoTaskSpec(i, "cell-" + i, "item", fields))
                .toList();
    }

    private static void claim(WorkerBoard board, int team, int cell) {
        var player = player(team);
        assertTrue(
                board.complete(player, cell, board.objectivesFor(player.uuid()), 10).isPresent());
    }

    private static MatchManifest manifest(MatchRunMode mode, BingoVariantRules rules) {
        List<BingoTaskSpec> tasks = new ArrayList<>();
        for (int cell = 0; cell < 9; cell++) {
            tasks.add(
                    new BingoTaskSpec(
                            cell, "task-" + cell, "item", WorkerPresentationFixture.stone()));
        }
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                UUID.randomUUID(),
                1,
                1,
                "worker",
                mode,
                600,
                1,
                "config",
                new BingoScoringRules(3, List.of(60, 50, 40, 30, 20), 50, 2, 20, rules),
                new BingoRuntimeRules(
                        new BingoStartRules(5, 5, 100, 0, 10, 0, List.of()),
                        false,
                        45,
                        List.of(),
                        BingoIntroductionMode.ADVENTURE,
                        null,
                        null,
                        new WorldMatchPresentation(java.util.Map.of())),
                BingoDeck.shared(tasks),
                List.of(
                        new TeamSnapshot(1, "Red", "red", "#ff0000", List.of(player(1).uuid())),
                        new TeamSnapshot(2, "Blue", "blue", "#0000ff", List.of(player(2).uuid())),
                        new TeamSnapshot(
                                3, "Yellow", "yellow", "#ffff00", List.of(player(3).uuid())),
                        new TeamSnapshot(4, "White", "white", "#ffffff", List.of(player(4).uuid())),
                        new TeamSnapshot(5, "Green", "green", "#00ff00", List.of(player(5).uuid())),
                        new TeamSnapshot(6, "Aqua", "aqua", "#00ffff", List.of(player(6).uuid())),
                        new TeamSnapshot(7, "Black", "black", "#000000", List.of(player(7).uuid())),
                        new TeamSnapshot(
                                8, "Purple", "purple", "#aa00aa", List.of(player(8).uuid()))),
                java.util.stream.IntStream.rangeClosed(1, 8)
                        .mapToObj(WorkerCardMapRendererTest::player)
                        .toList());
    }

    private static Color palette(int red, int green, int blue) {
        return MapColorMatcher.color(MapColorMatcher.matchColor(red, green, blue));
    }

    private static final class PixelCanvas {
        final Map<Integer, Color> colors = new HashMap<>();

        Set<Color> border() {
            Set<Color> result = new HashSet<>();
            for (int y = 1; y < 23; y++)
                for (int x = 1; x < 23; x++)
                    if (x < 3 || x >= 21 || y < 3 || y >= 21)
                        result.add(colors.get((28 + y) * 128 + 28 + x));
            return result;
        }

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
                                    colors.put((z + patch.z()) * 128 + x + patch.x(), color);
                                }
                        });

        void paint(WorkerCardMapRenderer renderer) {
            renderer.render(channel);
            channel.push(viewer, List.of());
        }
    }

    @Test
    void amountCoordinatesMatchLocalRendererForItemsAndStatistics() {
        byte[] item = new byte[16384], stat = new byte[16384];
        TaskCellLayout.drawAmount(item, 2, 3, 4, false);
        TaskCellLayout.drawAmount(stat, 2, 3, 12, true);
        assertEquals(58, item[92 * 128 + 73]);
        assertEquals(58, stat[91 * 128 + 65]);
    }

    @Test
    void composedImagesAndTheirPaletteBuffersAreReused() {
        var item = Key.key("minecraft:stone");
        var badge = TaskImageAtlas.checkBadge();
        assertNotNull(badge);
        var stat = TaskImageAtlas.statisticCell(item, badge);
        var event = TaskImageAtlas.eventCell(item, badge);
        assertNotSame(stat, event);
        for (int i = 0; i < 100; i++) {
            var nextStat = TaskImageAtlas.statisticCell(item, badge);
            var nextEvent = TaskImageAtlas.eventCell(item, badge);
            assertSame(stat, nextStat);
            assertSame(event, nextEvent);
            assertSame(MapColorMatcher.indices(stat), MapColorMatcher.indices(nextStat));
            assertSame(MapColorMatcher.indices(event), MapColorMatcher.indices(nextEvent));
        }
    }

    @Test
    void statisticEntitySpriteUsesTheAdjustedTopRightOffset() {
        BufferedImage entity = TaskImageAtlas.entityImageFor(EntityType.ZOMBIE.key());
        BufferedImage cell =
                TaskImageAtlas.statisticCell(EntityType.ZOMBIE.key(), Statistic.KILL_ENTITY);

        int adjustedMatches = alignedOpaquePixels(cell, entity, 8, -1);
        int previousMatches = alignedOpaquePixels(cell, entity, 6, -4);
        assertTrue(
                adjustedMatches > previousMatches + 20,
                () ->
                        "expected entity sprite at (+8,-1), matches="
                                + adjustedMatches
                                + "; old (+6,-4) matches="
                                + previousMatches);
    }

    @Test
    void travelStatisticsUseTheSharedArrowBadge() {
        BufferedImage arrow = TaskImageAtlas.eventBadgeImage(Key.key("minecraft", "travel_arrow"));
        assertNotNull(arrow);
        BufferedImage cell =
                TaskImageAtlas.statisticCell(Material.LEATHER_BOOTS.key(), Statistic.WALK_ONE_CM);

        int matches = alignedOpaquePixels(cell, arrow, -4, 5);
        assertTrue(matches >= 25, () -> "expected travel arrow at (-4,+5), matches=" + matches);
        assertTrue(
                opaqueColors(arrow).size() >= 3,
                "travel arrow should keep outline, face, and shadow tones");
    }

    @Test
    void checkBadgeIsCompactMultitonePixelArt() {
        BufferedImage check = TaskImageAtlas.checkBadge();
        assertNotNull(check);
        Set<Integer> colors = new HashSet<>();
        int minX = check.getWidth();
        int minY = check.getHeight();
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < check.getHeight(); y++) {
            for (int x = 0; x < check.getWidth(); x++) {
                int pixel = check.getRGB(x, y);
                if ((pixel >>> 24) == 0) continue;
                colors.add(pixel);
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
            }
        }

        assertTrue(colors.size() >= 3, () -> "expected multitone check, colors=" + colors.size());
        int opaqueWidth = maxX - minX + 1;
        int opaqueHeight = maxY - minY + 1;
        assertTrue(
                opaqueWidth <= 13,
                () -> "check should leave room for the task subject, width=" + opaqueWidth);
        assertTrue(
                opaqueHeight <= 11,
                () -> "check should remain a compact corner badge, height=" + opaqueHeight);
    }

    private static Set<Integer> opaqueColors(BufferedImage image) {
        Set<Integer> colors = new HashSet<>();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int pixel = image.getRGB(x, y);
                if ((pixel >>> 24) == 0xFF) colors.add(pixel);
            }
        }
        return colors;
    }

    private static int alignedOpaquePixels(
            BufferedImage cell, BufferedImage sprite, int offsetX, int offsetY) {
        int matches = 0;
        for (int y = 0; y < sprite.getHeight(); y++) {
            for (int x = 0; x < sprite.getWidth(); x++) {
                int targetX = offsetX + x;
                int targetY = offsetY + y;
                if (targetX < 0
                        || targetX >= cell.getWidth()
                        || targetY < 0
                        || targetY >= cell.getHeight()) continue;
                int source = sprite.getRGB(x, y);
                if ((source >>> 24) != 0xFF) continue;
                if (cell.getRGB(targetX, targetY) == source) matches++;
            }
        }
        return matches;
    }
}
