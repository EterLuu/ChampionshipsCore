package ink.ziip.championshipscore.platform.bukkit.scoreboard;

import fr.mrmicky.fastboard.adventure.FastBoard;

import net.kyori.adventure.text.Component;

import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Component-native, packet-backed sidebar that never touches Bukkit's scoreboard API.
 *
 * <p>Folia deliberately disables that global API. Call {@link #show(Player)}, {@link
 * #refresh(Player)} and {@link #hide(Player)} from the player's entity scheduler. Rendering only
 * replaces an immutable snapshot and is safe from a global coordinator thread.
 */
public final class SharedSidebar {
    private static final int MAX_LINES = 15;
    private final Map<UUID, Viewer> viewers = new ConcurrentHashMap<>();
    private final Consumer<String> warning;
    private final Function<Player, Board> createBoard;
    private volatile Component title;
    private volatile List<Component> lines = List.of();

    public SharedSidebar(String objectiveName, Component title) {
        this(objectiveName, title, ignored -> {});
    }

    public SharedSidebar(String objectiveName, Component title, Consumer<String> warning) {
        this(objectiveName, title, warning, player -> new PacketBoard(new FastBoard(player)));
    }

    SharedSidebar(
            String objectiveName,
            Component title,
            Consumer<String> warning,
            Function<Player, Board> createBoard) {
        this.createBoard = createBoard;
        // objectiveName remains in the API so callers can keep a stable logical identifier. The
        // packet library allocates a collision-safe per-viewer objective internally.
        if (objectiveName == null || objectiveName.isBlank()) {
            throw new IllegalArgumentException("objectiveName must not be blank");
        }
        this.title = java.util.Objects.requireNonNull(title, "title");
        this.warning = java.util.Objects.requireNonNull(warning, "warning");
    }

    public void render(Component title, List<Component> requestedLines) {
        this.title = java.util.Objects.requireNonNull(title, "title");
        this.lines = normalize(requestedLines);
    }

    /**
     * Renders a viewer-specific snapshot without changing the defaults used for newly shown boards.
     * The caller must invoke this from that player's entity scheduler.
     */
    public void render(Player player, Component title, List<Component> requestedLines) {
        Viewer viewer = viewers.get(player.getUniqueId());
        if (viewer != null && viewer.player == player) viewer.update(title, requestedLines);
    }

    public void show(Player player) {
        UUID id = player.getUniqueId();
        Viewer viewer = viewers.get(id);
        if (viewer == null || viewer.player != player) {
            viewer = new Viewer(player);
            Viewer previous = viewers.put(id, viewer);
            if (previous != null) previous.delete();
        }
        viewer.update(title, lines);
    }

    public void refresh(Player player) {
        render(player, title, lines);
    }

    public void hide(Player player) {
        UUID id = player.getUniqueId();
        Viewer viewer = viewers.get(id);
        if (viewer != null && viewer.player == player && viewers.remove(id, viewer))
            viewer.delete();
    }

    /** Deletes every client-side objective owned by this sidebar during shutdown. */
    public void hideAll() {
        viewers.forEach(
                (id, viewer) -> {
                    if (viewers.remove(id, viewer)) viewer.delete();
                });
    }

    public boolean isShown(Player player) {
        Viewer viewer = viewers.get(player.getUniqueId());
        return viewer != null && viewer.player == player && viewer.board != null;
    }

    private static List<Component> normalize(List<Component> requestedLines) {
        List<Component> snapshot = List.copyOf(requestedLines);
        return snapshot.size() <= MAX_LINES
                ? snapshot
                : List.copyOf(snapshot.subList(0, MAX_LINES));
    }

    interface Board {
        void update(Component title, List<Component> lines);

        void delete();
    }

    private record PacketBoard(FastBoard board) implements Board {
        @Override
        public void update(Component title, List<Component> lines) {
            board.updateTitle(title);
            board.updateLines(lines);
        }

        @Override
        public void delete() {
            if (!board.isDeleted()) board.delete();
        }
    }

    /** Keep the connection after a failure so the next Worker frame can recreate its board. */
    private final class Viewer {
        private final Player player;
        private volatile Board board;
        private long lastWarning;

        Viewer(Player player) {
            this.player = player;
        }

        void update(Component title, List<Component> lines) {
            try {
                if (board == null) board = createBoard.apply(player);
                board.update(java.util.Objects.requireNonNull(title, "title"), normalize(lines));
            } catch (RuntimeException | LinkageError failure) {
                warn(failure);
                delete();
            }
        }

        void delete() {
            Board previous = board;
            board = null;
            if (previous == null) return;
            try {
                previous.delete();
            } catch (RuntimeException | LinkageError failure) {
                warn(failure);
            }
        }

        private void warn(Throwable failure) {
            long now = System.nanoTime();
            if (lastWarning != 0 && now - lastWarning < TimeUnit.MINUTES.toNanos(1)) return;
            lastWarning = now;
            warning.accept("Sidebar failure for " + player.getUniqueId() + ": " + failure);
        }
    }
}
