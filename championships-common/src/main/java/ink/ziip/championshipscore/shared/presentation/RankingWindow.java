package ink.ziip.championshipscore.shared.presentation;

import java.util.ArrayList;
import java.util.List;

/** Selects visible leaders while retaining an out-of-range viewer entry. */
public final class RankingWindow {
    private RankingWindow() {}

    public static <T> List<T> select(List<T> ranked, T viewerEntry, int leaderLimit) {
        if (leaderLimit < 0) throw new IllegalArgumentException("leaderLimit must not be negative");
        List<T> selected = new ArrayList<>(ranked.subList(0, Math.min(leaderLimit, ranked.size())));
        if (viewerEntry != null
                && ranked.contains(viewerEntry)
                && !selected.contains(viewerEntry)) {
            selected.add(viewerEntry);
        }
        return List.copyOf(selected);
    }

    /**
     * Selects at most {@code maxRows} entries while keeping {@code viewerEntry} visible when
     * present in {@code ranked}.
     */
    public static <T> List<T> selectBounded(List<T> ranked, T viewerEntry, int maxRows) {
        if (maxRows < 0) throw new IllegalArgumentException("maxRows must not be negative");
        if (maxRows == 0 || ranked.isEmpty()) return List.of();
        int visible = Math.min(maxRows, ranked.size());
        List<T> selected = new ArrayList<>(ranked.subList(0, visible));
        if (viewerEntry != null
                && ranked.contains(viewerEntry)
                && !selected.contains(viewerEntry)) {
            if (selected.size() >= maxRows) selected.remove(selected.size() - 1);
            selected.add(viewerEntry);
        }
        return List.copyOf(selected);
    }
}
