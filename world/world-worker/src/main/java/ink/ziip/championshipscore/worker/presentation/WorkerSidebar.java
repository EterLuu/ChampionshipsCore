package ink.ziip.championshipscore.worker.presentation;

import static ink.ziip.championshipscore.worker.presentation.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStyle;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.SharedSidebar;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation.Sideline;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerBoard;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Consumer;

/** Viewer-specific sidebar composition from the frozen manifest and an authoritative result. */
public final class WorkerSidebar {
    record Frame(Component title, List<Component> lines) {
        Frame {
            lines = List.copyOf(lines);
        }
    }

    private final MatchManifest manifest;
    private final WorldMatchPresentation presentation;
    private final Map<Integer, TeamSnapshot> teams;
    private final SharedSidebar sidebar;
    private final RichMessageFormat format;

    public WorkerSidebar(MatchManifest manifest, Consumer<String> warning) {
        this.manifest = manifest;
        presentation = new WorldMatchPresentation(manifest.payload().messages());
        format = WorkerTheme.format(presentation);
        this.teams = manifest.teamsById();
        this.sidebar =
                new SharedSidebar(
                        "cc_" + manifest.slotId(),
                        format.parse(
                                presentation
                                        .messages()
                                        .getOrDefault(
                                                "sidebar.title", plainMessage("board.title"))),
                        warning);
    }

    public void render(
            Player player,
            PlayerSnapshot viewer,
            MatchState state,
            Map<String, Component> values,
            Sideline sideline) {
        var frame = frame(viewer, state, values, sideline);
        sidebar.render(player, frame.title(), frame.lines());
    }

    Frame frame(
            PlayerSnapshot viewer,
            MatchState state,
            Map<String, Component> values,
            Sideline sideline) {
        var fields = presentation.messages();
        var title = format.parse(fields.getOrDefault("sidebar.title", gameName()));
        // Core freezes no sidebar while its own scoreboards.yml has never loaded.
        if (!fields.containsKey("sidebar.line-count")) return new Frame(title, List.of());
        boolean spectator = viewer.role() != ParticipantRole.PLAYER;
        String prefix =
                spectator && fields.containsKey("sidebar.spectator-line-count")
                        ? "sidebar.spectator-line"
                        : "sidebar.line";
        int count = Math.min(15, Integer.parseInt(presentation.message(prefix + "-count")));
        String score =
                fields.getOrDefault(spectator ? "sidebar.overview" : "sidebar.score-line", "");
        String status = WorkerPresentationService.sidebarStatus(presentation, state);
        String viewerStatus = viewerStatus(spectator, sideline);
        var tokens = new HashMap<>(values);
        var team = viewer.teamId() == null ? null : teams.get(viewer.teamId());
        tokens.put(
                "{viewer.team}",
                team == null ? Component.empty() : Component.text(team.name(), teamColor(team)));
        List<Component> lines = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String raw =
                    fields.getOrDefault(prefix + "." + i, "")
                            .replace("{game.score-line}", score)
                            .replace("{score.personal}", "0")
                            .replace("{score.team}", "0")
                            .replace("{spectator.area}", "");
            raw =
                    WorkerPresentationService.sidebarLine(
                            raw, gameName(), status, 0, "", viewerStatus);
            lines.add(ComponentTemplates.render(format.parse(raw), tokens));
        }
        return new Frame(title, identity(viewer, sideline, lines));
    }

    private String viewerStatus(boolean spectator, Sideline sideline) {
        if (sideline != null) return presentation.message(sideline.sidebarKey());
        return spectator ? presentation.messages().getOrDefault("sidebar.viewer-status", "") : "";
    }

    public void result(Player player, Component winner, Component duration) {
        sidebar.render(player, format.parse(plainMessage("game.name")), List.of(winner, duration));
    }

    public void show(Player player) {
        if (!sidebar.isShown(player)) sidebar.show(player);
    }

    public void hide(Player player) {
        sidebar.hide(player);
    }

    public void render(
            Player player,
            PlayerSnapshot viewer,
            WorkerBoard.SidebarSnapshot snapshot,
            MatchState state,
            Integer inspected,
            Sideline sideline) {
        Frame frame =
                frame(viewer, snapshot.result(), state, inspected, snapshot.points(), sideline);
        sidebar.render(player, frame.title(), frame.lines());
    }

    Frame frame(PlayerSnapshot viewer, BingoResult result, MatchState currentState) {
        return frame(viewer, result, currentState, null, Map.of(), null);
    }

    Frame frame(
            PlayerSnapshot viewer,
            BingoResult result,
            MatchState currentState,
            Integer inspected,
            Map<UUID, Integer> points,
            Sideline sideline) {
        Integer viewerTeamId =
                viewer.role() == ParticipantRole.PLAYER
                        ? viewer.teamId()
                        : inspected != null && teams.containsKey(inspected) ? inspected : null;
        if (presentation.messages().containsKey("sidebar.line-count")) {
            return configuredFrame(viewer, result, currentState, viewerTeamId, points, sideline);
        }
        List<Component> lines = new ArrayList<>();
        lines.add(message("board.separator"));
        lines.add(message("board.current_game", "{0}", gameName()));
        lines.add(
                message(
                        "board.current_status",
                        "{0}",
                        WorkerPresentationService.sidebarStatus(presentation, currentState)));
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
            Map<UUID, Integer> points,
            Sideline sideline) {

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
        String viewerStatus = viewerStatus(spectator, sideline);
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
                            raw, gameName(), status, viewerTasks, roundLine, viewerStatus);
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
                identity(viewer, sideline, lines));
    }

    private List<Component> identity(
            PlayerSnapshot viewer, Sideline sideline, List<Component> lines) {
        if (!presentation.messages().containsKey("spectator.view.identity")
                || sideline == null && viewer.role() == ParticipantRole.PLAYER) return lines;
        var role = sideline == null ? SpectatorRole.GUEST : SpectatorRole.valueOf(sideline.name());
        var own =
                sideline == null
                        ? null
                        : teams.values().stream()
                                .filter(team -> team.members().contains(viewer.uuid()))
                                .findFirst()
                                .orElse(null);
        return new SpectatorStyle(presentation.messages(), format)
                .sidebar(
                        lines,
                        role,
                        own == null ? null : Component.text(own.name(), teamColor(own)));
    }

    private void appendConfiguredRanking(
            List<Component> lines,
            BingoResult result,
            Integer viewerTeamId,
            WorldMatchPresentation presentation,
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
        return presentation.messages().getOrDefault(key, "");
    }

    private Component message(String key, String... replacements) {
        return WorkerPresentationService.message(presentation, key, replacements);
    }

    private String gameName() {
        return presentation.message("game.name");
    }
}
