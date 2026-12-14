package ink.ziip.championshipscore.api.game.bingo.card;

import ink.ziip.championshipscore.api.game.bingo.task.GameTask;

import java.util.List;

/** A square grid of {@link GameTask}s in canonical task order. */
public final class BingoCard {
    public final CardSize size;
    private final List<GameTask> tasks;

    public BingoCard(CardSize size, List<GameTask> tasks) {
        this.size = size;
        this.tasks = List.copyOf(tasks);
    }

    /** The map and the detail menu project the same team-specific display permutation. */
    public GameTask atDisplaySlot(int slot, int[] order) {
        return tasks.get(order == null ? slot : order[slot]);
    }

    public List<GameTask> getTasks() {
        return tasks;
    }
}
