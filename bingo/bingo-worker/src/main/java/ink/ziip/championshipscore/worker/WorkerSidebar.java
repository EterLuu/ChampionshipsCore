package ink.ziip.championshipscore.worker;

import static ink.ziip.championshipscore.worker.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.SharedSidebar;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;
import ink.ziip.championshipscore.protocol.*;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Consumer;

/** Viewer-specific sidebar composition from the frozen manifest and an authoritative result. */
final class WorkerSidebar {
    record Frame(Component title, List<Component> lines) {
        Frame {
            lines = List.copyOf(lines);
        }
    }

    private final MatchManifest manifest;
    private final Map<Integer, TeamSnapshot> teams;
    private final SharedSidebar sidebar;
    private final RichMessageFormat format;

    WorkerSidebar(MatchManifest manifest, Consumer<String> warning) {
        this.manifest = manifest;
        format = WorkerTheme.format(manifest.runtimeRules().presentation());
        this.teams = manifest.teamsById();
        this.sidebar =
                new SharedSidebar(
                        "cc_bingo",
                        format.parse(
                                manifest.runtimeRules()
                                        .presentation()
                                        .messages()
                                        .getOrDefault(
                                                "sidebar.title", plainMessage("board.title"))),
                        warning);
    }

    void show(Player player) {
        if (!sidebar.isShown(player)) sidebar.show(player);
    }

    void hide(Player player) {
        sidebar.hide(player);
    }

    void render(
            Player player,
            PlayerSnapshot viewer,
            WorkerBoard.SidebarSnapshot snapshot,
            MatchState state,
            Integer inspected) {
        Frame frame = frame(viewer, snapshot.result(), state, inspected, snapshot.points());
        sidebar.render(player, frame.title(), frame.lines());
    }

    Frame frame(PlayerSnapshot viewer, BingoResult result, MatchState currentState) {
        return frame(viewer, result, currentState, null, Map.of());
    }

    Frame frame(
            PlayerSnapshot viewer,
            BingoResult result,
            MatchState currentState,
            Integer inspected,
            Map<UUID, Integer> points) {
        Integer viewerTeamId =
                viewer.role() == ParticipantRole.PLAYER
                        ? viewer.teamId()
                        : inspected != null && teams.containsKey(inspected) ? inspected : null;
        if (manifest.runtimeRules().presentation().messages().containsKey("sidebar.line-count")) {
            return configuredFrame(viewer, result, currentState, viewerTeamId, points);
        }
        List<Component> lines = new ArrayList<>();
        lines.add(message("board.separator"));
        lines.add(message("board.current_game", "{0}", gameName()));
        lines.add(
                message(
                        "board.current_status",
                        "{0}",
                        WorkerPresentationService.sidebarStatus(
                                manifest.runtimeRules().presentation(), currentState)));
        lines.add(message("board.teams_header"));

        for (WorkerSidebarRanking.Entry entry :
                WorkerSidebarRanking.selectBounded(result, teams, viewerTeamId, 8)) {
            TeamSnapshot team = entry.team();
            String key = entry.viewerTeam() ? "board.own_team_score" : "board.team_score";
            Component teamName = Component.text(team.name(), teamColor(team));
            if (entry.viewerTeam()) teamName = teamName.decorate(TextDecoration.BOLD);
            Component row =
                    message(
                            key,
                            "{0}",
                            Integer.toString(entry.rank()),
                            "{2}",
                            Integer.toString(result.teamScores().getOrDefault(team.id(), 0)),
                            "{3}",
                            Integer.toString(result.completedCells().getOrDefault(team.id(), 0)),
                            "{4}",
                            Integer.toString(manifest.deck().base().size()));
            Component finalTeamName = teamName;
            lines.add(
                    row.replaceText(
                            builder -> builder.matchLiteral("{1}").replacement(finalTeamName)));
        }
        lines.add(Component.empty());
        lines.add(message("board.footer"));
        return new Frame(message("board.title"), lines);
    }

    private Frame configuredFrame(
            PlayerSnapshot viewer,
            BingoResult result,
            MatchState currentState,
            Integer viewerTeamId,
            Map<UUID, Integer> points) {
        BingoPresentation presentation = manifest.runtimeRules().presentation();
        boolean spectator = viewer.role() != ParticipantRole.PLAYER;
        var fields = presentation.messages();
        boolean dual = spectator && fields.containsKey("sidebar.spectator-line-count");
        String prefix = dual ? "sidebar.spectator-line" : "sidebar.line";
        var selected = viewerTeamId == null ? null : teams.get(viewerTeamId);
        String scoreLine =
                fields.getOrDefault(
                        !spectator
                                ? "sidebar.score-line"
                                : selected == null ? "sidebar.overview" : "sidebar.focus-line",
                        "");
        int total =
                selected == null
                        ? 0
                        : selected.members().stream()
                                .mapToInt(id -> points.getOrDefault(id, 0))
                                .sum();
        int count;
        try {
            count = Integer.parseInt(fields.getOrDefault(prefix + "-count", "0"));
        } catch (NumberFormatException ignored) {
            count = 0;
        }
        String status = WorkerPresentationService.sidebarStatus(presentation, currentState);
        String roundLine = presentation.messages().getOrDefault("sidebar.round-line", "");

        int viewerTasks =
                viewerTeamId == null ? 0 : result.completedCells().getOrDefault(viewerTeamId, 0);
        int effectiveCount = count;
        if (roundLine.isBlank()) {
            for (int index = 0; index < count; index++) {
                if ("{game.round-line}"
                        .equals(presentation.messages().getOrDefault(prefix + "." + index, ""))) {
                    effectiveCount--;
                }
            }
        }
        int leaderLimit =
                Math.max(1, Math.min(WorkerSidebarRanking.LEADER_LIMIT, 16 - effectiveCount));
        List<Component> lines = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            String raw = presentation.messages().getOrDefault(prefix + "." + index, "");
            if ("{game.round-line}".equals(raw) && roundLine.isBlank()) continue;
            if ("{ranking}".equals(raw)) {
                appendConfiguredRanking(lines, result, viewerTeamId, presentation, leaderLimit);
                continue;
            }
            if (dual && selected == null && raw.contains("{viewer.tasks}")) continue;
            raw =
                    raw.replace("{game.score-line}", scoreLine)
                            .replace(
                                    "{score.personal}",
                                    Integer.toString(points.getOrDefault(viewer.uuid(), 0)))
                            .replace("{score.team}", Integer.toString(total))
                            .replace("{spectator.area}", "");
            raw =
                    WorkerPresentationService.sidebarLine(
                            raw, gameName(), status, viewerTasks, roundLine);
            Component teamName =
                    selected == null
                            ? Component.empty()
                            : Component.text(selected.name(), teamColor(selected));
            lines.add(
                    ComponentTemplates.render(
                            format.parse(raw), Map.of("{viewer.team}", teamName)));
        }
        if (lines.size() > 15) lines = new ArrayList<>(lines.subList(0, 15));
        return new Frame(
                format.parse(
                        presentation
                                .messages()
                                .getOrDefault("sidebar.title", plainMessage("board.title"))),
                lines);
    }

    private void appendConfiguredRanking(
            List<Component> lines,
            BingoResult result,
            Integer viewerTeamId,
            BingoPresentation presentation,
            int leaderLimit) {
        String normal =
                presentation
                        .messages()
                        .getOrDefault(
                                "sidebar.ranking-line",
                                WorkerPresentationService.legacyText("sidebar.ranking-line"));
        String own = presentation.messages().getOrDefault("sidebar.own-ranking-line", normal);
        var entries = WorkerSidebarRanking.selectBounded(result, teams, viewerTeamId, leaderLimit);
        if (entries.isEmpty()) {
            lines.add(
                    format.parse(
                            presentation
                                    .messages()
                                    .getOrDefault(
                                            "sidebar.ranking-none",
                                            WorkerPresentationService.legacyText(
                                                    "sidebar.ranking-none"))));
            return;
        }
        for (WorkerSidebarRanking.Entry entry : entries) {
            TeamSnapshot team = entry.team();
            String raw =
                    (entry.viewerTeam() ? own : normal)
                            .replace("{rank.team-color}", team.colorCode())
                            .replace("{rank.position}", Integer.toString(entry.rank()))
                            .replace(
                                    "{rank.score}",
                                    Integer.toString(
                                            result.teamScores().getOrDefault(team.id(), 0)))
                            .replace(
                                    "{rank.tasks}",
                                    Integer.toString(
                                            result.completedCells().getOrDefault(team.id(), 0)));
            lines.add(
                    ComponentTemplates.render(
                            format.parse(raw), Map.of("{rank.team}", Component.text(team.name()))));
        }
    }

    private String plainMessage(String key) {
        return manifest.runtimeRules().presentation().messages().getOrDefault(key, "");
    }

    private Component message(String key, String... replacements) {
        return WorkerPresentationService.message(
                manifest.runtimeRules().presentation(), key, replacements);
    }

    private String gameName() {
        return manifest.runtimeRules().presentation().message("game.name");
    }
}
