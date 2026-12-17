package ink.ziip.championshipscore.platform.bukkit.bingo.map;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Null denotes the aggregate. Team order stays fixed for the match. */
public final class BingoCardSelection<T> {
    private final List<T> teams;
    private final ConcurrentHashMap<UUID, T> selected = new ConcurrentHashMap<>();

    public BingoCardSelection(List<T> teams) {
        this.teams = List.copyOf(teams);
    }

    public @Nullable T team(UUID id) {
        return selected.get(id);
    }

    public void next(UUID id) {
        selected.compute(
                id,
                (viewer, old) -> {
                    int index = old == null ? 0 : teams.indexOf(old) + 1;
                    return index < teams.size() ? teams.get(index) : null;
                });
    }

    public void reset(UUID id) {
        selected.remove(id);
    }
}
