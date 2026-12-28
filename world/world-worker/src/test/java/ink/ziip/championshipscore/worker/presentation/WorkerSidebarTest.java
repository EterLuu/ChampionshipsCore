package ink.ziip.championshipscore.worker.presentation;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.protocol.*;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.minehunt.*;
import ink.ziip.championshipscore.protocol.model.*;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation.Sideline;
import ink.ziip.championshipscore.worker.support.WorkerPresentationFixture;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.*;

class WorkerSidebarTest {
    private static final BingoResult RESULT =
            new BingoResult(
                    1,
                    false,
                    Map.of(1, 30, 2, 10),
                    Map.of(1, 3, 2, 1),
                    Map.of(1, 1L, 2, 2L),
                    null,
                    "test");

    private static String text(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }

    private static List<String> lines(WorkerSidebar.Frame frame) {
        return frame.lines().stream().map(WorkerSidebarTest::text).toList();
    }

    private static WorkerSidebar sidebar(MatchManifest m) {
        return new WorkerSidebar(m, warning -> fail(warning));
    }

    @Test
    void configuredFrameUsesViewerTasksAndOwnRankingWithoutLeakingToSpectators() {
        var m =
                WorkerPresentationFixture.manifest(
                        3,
                        BingoRemix.NONE,
                        Map.of(
                                "sidebar.title",
                                "&aCustom",
                                "sidebar.line-count",
                                "3",
                                "sidebar.line.0",
                                "{game.name} {game.status} {viewer.tasks}",
                                "sidebar.line.1",
                                "{ranking}",
                                "sidebar.line.2",
                                "",
                                "sidebar.ranking-line",
                                "{rank.position} {rank.team} {rank.score} {rank.tasks}",
                                "sidebar.own-ranking-line",
                                "Own {rank.position} {rank.team} {rank.score} {rank.tasks}"));
        var sidebar = sidebar(m);
        var player = sidebar.frame(m.participants().get(1), RESULT, MatchState.RUNNING);
        assertEquals("Custom", text(player.title()));
        assertEquals(
                List.of("Bingo progress 1", "1 Team1 30 3", "Own 2 Team2 10 1", ""), lines(player));
        var spectator = sidebar.frame(m.participants().get(2), RESULT, MatchState.RUNNING);
        assertEquals(
                List.of("Bingo progress 0", "1 Team1 30 3", "2 Team2 10 1", ""), lines(spectator));
        assertThrows(UnsupportedOperationException.class, () -> player.lines().clear());
    }

    @Test
    void inspectedCardControlsTasksScoreAndHighlight() {
        var fields = new HashMap<String, String>();
        fields.put("sidebar.line-count", "1");
        fields.put("sidebar.line.0", "{game.score-line}{viewer.status}");
        fields.put("sidebar.waiting-status", " 等待中");
        fields.put("sidebar.viewer-status", " §7• §b观战");
        fields.put("sidebar.score-line", "{score.personal} • {score.team}");
        fields.put("sidebar.spectator-line-count", "3");
        fields.put("sidebar.spectator-line.0", "<muted>{game.score-line}{viewer.status}");
        fields.put("sidebar.spectator-line.1", "Tasks {viewer.tasks}");
        fields.put("sidebar.spectator-line.2", "{ranking}");
        fields.put("sidebar.focus-line", "{viewer.team} {score.team}");
        fields.put("sidebar.overview", "Overview");
        fields.put("sidebar.ranking-line", "{rank.team}");
        fields.put("sidebar.own-ranking-line", "▶ {rank.team}");
        var m = WorkerPresentationFixture.manifest(3, BingoRemix.NONE, fields);
        var player = m.participants().get(1);
        var spectator = m.participants().get(2);
        var board = sidebar(m);
        var points = Map.of(player.uuid(), 10);
        assertEquals(
                List.of("10 • 10 等待中"),
                lines(
                        board.frame(
                                player,
                                RESULT,
                                MatchState.COUNTDOWN,
                                1,
                                points,
                                Sideline.WAITING)));
        assertEquals(
                List.of("10 • 10"),
                lines(board.frame(player, RESULT, MatchState.RUNNING, 1, points, null)));
        assertEquals(
                List.of("Team2 10 • 观战", "Tasks 1", "Team1", "▶ Team2"),
                lines(board.frame(spectator, RESULT, MatchState.RUNNING, 2, points, null)));
        assertEquals(
                List.of("Overview • 观战", "Team1", "Team2"),
                lines(board.frame(spectator, RESULT, MatchState.RUNNING, -1, points, null)));
    }

    @Test
    void emptyRankingWithoutManifestLabelUsesTheLegacyResource() {
        var manifest =
                WorkerPresentationFixture.manifest(
                        3,
                        BingoRemix.NONE,
                        Map.of("sidebar.line-count", "1", "sidebar.line.0", "{ranking}"));
        var empty = new BingoResult(1, false, Map.of(), Map.of(), Map.of(), null, "test");
        var frame =
                sidebar(manifest)
                        .frame(manifest.participants().getFirst(), empty, MatchState.RUNNING);
        assertEquals(List.of("—"), lines(frame));
    }

    @Test
    void legacyManifestRetainsLayoutRankingsAndCardSize() {
        var m = WorkerPresentationFixture.manifest(5, BingoRemix.NONE, Map.of());
        var frame = sidebar(m).frame(m.participants().getFirst(), RESULT, MatchState.FINISHED);
        assertEquals("Legacy title", text(frame.title()));
        assertEquals(
                List.of(
                        "---",
                        "Game Bingo",
                        "State end",
                        "Teams",
                        "Own 1:Team1:30:3/25",
                        "2:Team2:10:1/25",
                        "",
                        "Footer"),
                lines(frame));
    }

    @Test
    void explicitEmptyTitleAndLinesDoNotFallBackToLegacy() {
        var m =
                WorkerPresentationFixture.manifest(
                        3, BingoRemix.NONE, Map.of("sidebar.title", "", "sidebar.line-count", "0"));
        var frame = sidebar(m).frame(m.participants().getFirst(), RESULT, MatchState.RUNNING);
        assertEquals("", text(frame.title()));
        assertTrue(frame.lines().isEmpty());
    }

    @Test
    void malformedHistoricalLineCountRetainsEmptyBoardFallback() {
        var m =
                WorkerPresentationFixture.manifest(
                        3, BingoRemix.NONE, Map.of("sidebar.line-count", "broken"));
        var frame = sidebar(m).frame(m.participants().getFirst(), RESULT, MatchState.RUNNING);
        assertEquals("Legacy title", text(frame.title()));
        assertTrue(frame.lines().isEmpty());
    }

    @Test
    void configuredLinesAreLimitedToFifteenAfterExpansion() {
        var values = new HashMap<String, String>();
        values.put("sidebar.line-count", "16");
        for (int i = 0; i < 16; i++) values.put("sidebar.line." + i, "Line" + i);
        var m = WorkerPresentationFixture.manifest(3, BingoRemix.NONE, values);
        var frame = sidebar(m).frame(m.participants().getFirst(), RESULT, MatchState.RUNNING);
        assertEquals(15, frame.lines().size());
        assertEquals("Line14", text(frame.lines().getLast()));
    }

    @ParameterizedTest
    @EnumSource(MatchState.class)
    void statesUseTheFrozenManifestLabels(MatchState state) {
        var m =
                WorkerPresentationFixture.manifest(
                        3,
                        BingoRemix.NONE,
                        Map.of("sidebar.line-count", "1", "sidebar.line.0", "{game.status}"));
        var frame = sidebar(m).frame(m.participants().getFirst(), RESULT, state);
        assertEquals(
                List.of(
                        WorkerPresentationService.sidebarStatus(
                                m.runtimeRules().presentation(), state)),
                lines(frame));
    }

    @Test
    void ordinaryFieldValuesAreNotReinterpretedAsOtherTokens() {
        var m =
                WorkerPresentationFixture.manifest(
                        3,
                        BingoRemix.NONE,
                        Map.of(
                                "game.name",
                                "{viewer.tasks}",
                                "sidebar.line-count",
                                "1",
                                "sidebar.line.0",
                                "{game.name} {viewer.tasks}"));
        assertEquals(
                List.of("{viewer.tasks} 3"),
                lines(sidebar(m).frame(m.participants().getFirst(), RESULT, MatchState.RUNNING)));
    }

    @Test
    void mineHuntUsesOnlyFrozenGameSidebarFieldsForPlayersAndViewers() {
        UUID runner = UUID.randomUUID(), hunter = UUID.randomUUID();
        var players =
                List.of(
                        new PlayerSnapshot(runner, "runner", ParticipantRole.PLAYER, 1),
                        new PlayerSnapshot(hunter, "hunter", ParticipantRole.PLAYER, 2),
                        new PlayerSnapshot(
                                UUID.randomUUID(), "viewer", ParticipantRole.SPECTATOR, null));
        var fields =
                Map.ofEntries(
                        Map.entry("game.name", "Hunt"),
                        Map.entry("sidebar.title", "Custom"),
                        Map.entry("sidebar.status.progress", "In play"),
                        Map.entry("sidebar.score-line", "Score {score.team}"),
                        Map.entry("sidebar.overview", "Overview"),
                        Map.entry("sidebar.line-count", "4"),
                        Map.entry("sidebar.line.0", "{game.name} / {game.status}{viewer.status}"),
                        Map.entry("sidebar.viewer-status", " Watching"),
                        Map.entry("sidebar.eliminated-status", " Out"),
                        Map.entry("sidebar.line.1", "{game.score-line}"),
                        Map.entry("sidebar.line.2", "{hunt.elapsed} {hunt.phase}"),
                        Map.entry("sidebar.line.3", "{hunt.runners} vs {hunt.hunters}"));
        var board = sidebar(huntManifest(players, fields));
        var values =
                Map.<String, Component>of(
                        "{hunt.elapsed}",
                        Component.text("01:23:45"),
                        "{hunt.phase}",
                        Component.text("Released"),
                        "{hunt.runners}",
                        Component.text(1),
                        "{hunt.hunters}",
                        Component.text(2));
        var eliminated = new PlayerSnapshot(runner, "runner", ParticipantRole.SPECTATOR, null);
        assertEquals(
                "Hunt / In play Out",
                lines(board.frame(eliminated, MatchState.RUNNING, values, Sideline.ELIMINATED))
                        .getFirst());
        assertEquals(
                "Hunt / In play Watching",
                lines(board.frame(players.getLast(), MatchState.RUNNING, values, null)).getFirst());
        var frame = board.frame(players.getFirst(), MatchState.RUNNING, values, null);
        assertEquals("Custom", text(frame.title()));
        assertEquals(
                List.of("Hunt / In play", "Score 0", "01:23:45 Released", "1 vs 2"), lines(frame));
        assertEquals(
                "Overview",
                lines(board.frame(players.getLast(), MatchState.RUNNING, values, null)).get(1));
    }

    /** Core freezes no sidebar at all while its own scoreboards.yml has never loaded. */
    @Test
    void mineHuntWithoutAFrozenSidebarShowsOnlyItsTitle() {
        var players =
                List.of(
                        new PlayerSnapshot(UUID.randomUUID(), "runner", ParticipantRole.PLAYER, 1),
                        new PlayerSnapshot(UUID.randomUUID(), "hunter", ParticipantRole.PLAYER, 2));
        var frame =
                sidebar(huntManifest(players, Map.of("game.name", "Hunt")))
                        .frame(players.getFirst(), MatchState.RUNNING, Map.of(), null);
        assertEquals("Hunt", text(frame.title()));
        assertEquals(List.of(), frame.lines());
    }

    private static MatchManifest huntManifest(
            List<PlayerSnapshot> players, Map<String, String> fields) {
        UUID runner = players.get(0).uuid(), hunter = players.get(1).uuid();
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                UUID.randomUUID(),
                1,
                1,
                "world-1",
                MatchRunMode.DAILY,
                0,
                "hash",
                new MineHuntManifestPayload(
                        MineHuntSettings.defaults(), Set.of(runner), Set.of(hunter), fields),
                WorldBorderSpec.defaults(GameType.MINEHUNT),
                List.of(
                        new TeamSnapshot(1, "R", "RED", "#FF0000", List.of(runner)),
                        new TeamSnapshot(2, "H", "BLUE", "#0000FF", List.of(hunter))),
                players,
                null);
    }
}
