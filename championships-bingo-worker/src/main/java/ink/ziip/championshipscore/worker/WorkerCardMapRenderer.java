package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.bingo.map.BingoCardPainter;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;

import net.kyori.adventure.text.format.TextColor;

import org.bukkit.entity.Player;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** The inputs belong to one immutable card projection. Painting never holds the scoring lock. */
final class WorkerCardMapRenderer extends MapRenderer {
    private final int width;
    private final Integer viewerTeam;
    private final UUID viewerPlayer;
    private final WorkerBoard board;
    private final Map<Integer, TextColor> colors;
    private long renderedRevision = -1;

    WorkerCardMapRenderer(
            MatchManifest manifest, Integer viewerTeam, UUID viewerPlayer, WorkerBoard board) {
        super(false);
        width = manifest.scoring().cardWidth();
        colors =
                manifest.teams().stream()
                        .collect(
                                Collectors.toUnmodifiableMap(
                                        team -> team.id(), WorkerPresentationService::teamColor));
        this.viewerTeam = viewerTeam;
        this.viewerPlayer = viewerPlayer;
        this.board = board;
    }

    @Override
    public synchronized void render(
            @NotNull MapView view, @NotNull MapCanvas canvas, @NotNull Player player) {
        var frame = board.viewIfChanged(viewerTeam, viewerPlayer, renderedRevision);
        if (frame == null) return;
        var painter = new BingoCardPainter(canvas, width);
        painter.background();
        for (int slot = 0; slot < frame.tasks().size(); slot++) {
            int cell = frame.cellAt(slot);
            var claims = frame.claims(cell);
            boolean locked = frame.locked().contains(cell);
            if (BingoTaskPresentation.masked(
                    !claims.isEmpty(), frame.hidden().contains(cell), locked)) {
                painter.blocked(slot, locked, frame.theme());
                continue;
            }
            frame.tasks().get(cell).art().draw(painter, slot);
            painter.border(
                    slot,
                    claims,
                    c -> viewerTeam != null && viewerTeam == c.teamId(),
                    c -> colors.get(c.teamId()),
                    0);
        }
        Integer team = frame.finished() ? frame.winner() : viewerTeam;
        if (team != null) {
            if (!frame.finished() || frame.wonByLines())
                painter.lines(colors.get(team), i -> frame.completed(i, team));
            else painter.highlight(colors.get(team), i -> frame.completed(i, team));
        }
        renderedRevision = frame.revision();
    }
}
