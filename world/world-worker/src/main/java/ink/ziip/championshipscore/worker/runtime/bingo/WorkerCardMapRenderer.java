package ink.ziip.championshipscore.worker.runtime.bingo;

import ink.ziip.championshipscore.platform.bukkit.bingo.map.BingoCardPainter;
import ink.ziip.championshipscore.platform.bukkit.map.VirtualMapChannel;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;
import ink.ziip.championshipscore.worker.presentation.WorkerPresentationService;

import net.kyori.adventure.text.format.TextColor;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** The inputs belong to one immutable card projection. Painting never holds the scoring lock. */
public final class WorkerCardMapRenderer {
    private final BingoCardPainter painter;
    private final Integer viewerTeam;
    private final UUID viewerPlayer;
    private final WorkerBoard board;
    private final Map<Integer, TextColor> colors;
    private long renderedRevision = -1;

    public WorkerCardMapRenderer(
            MatchManifest manifest, Integer viewerTeam, UUID viewerPlayer, WorkerBoard board) {

        painter = new BingoCardPainter(manifest.scoring().cardWidth());
        colors =
                manifest.teams().stream()
                        .collect(
                                Collectors.toUnmodifiableMap(
                                        team -> team.id(), WorkerPresentationService::teamColor));
        this.viewerTeam = viewerTeam;
        this.viewerPlayer = viewerPlayer;
        this.board = board;
    }

    void render(VirtualMapChannel channel) {
        var frame = board.viewIfChanged(viewerTeam, viewerPlayer, renderedRevision);
        if (frame == null) return;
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
        painter.flush(channel);
        renderedRevision = frame.revision();
    }
}
