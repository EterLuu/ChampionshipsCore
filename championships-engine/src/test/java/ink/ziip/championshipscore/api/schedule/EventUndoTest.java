package ink.ziip.championshipscore.api.schedule;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.entry.GameStatusEntry;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;

class EventUndoTest {
    private final Queue<Runnable> main = new ArrayDeque<>();
    private final EventUndo request = new EventUndo(main::add);
    private final GameStatusEntry row =
            GameStatusEntry.builder().game(GameTypeEnum.Bingo).id(17).build();
    private final CompletableFuture<Void> released = new CompletableFuture<>();
    private final CompletableFuture<Void> committed = new CompletableFuture<>();
    private final List<String> calls = new ArrayList<>();

    private CompletableFuture<Optional<GameTypeEnum>> start(Optional<GameStatusEntry> latest) {
        return request.execute(
                        () -> CompletableFuture.completedFuture(latest),
                        game -> {
                            calls.add("stop " + game.name());
                            return released;
                        },
                        target -> {
                            calls.add("undo " + target.getId());
                            return committed;
                        })
                .toCompletableFuture();
    }

    private void drain() {
        while (!main.isEmpty()) main.remove().run();
    }

    @Test
    void waitsForReleaseThenConfirmsOnlyAfterCommit() {
        var result = start(Optional.of(row));
        assertTrue(calls.isEmpty());
        drain();
        assertEquals(List.of("stop Bingo"), calls);
        released.complete(null);
        drain();
        assertEquals(List.of("stop Bingo", "undo 17"), calls);
        assertFalse(result.isDone());
        committed.complete(null);
        drain();
        assertEquals(Optional.of(GameTypeEnum.Bingo), result.join());
    }

    @Test
    void cancelledReleaseCannotDeleteANewerRun() {
        var result = start(Optional.of(row));
        drain();
        released.complete(null);
        request.cancel();
        drain();
        assertTrue(result.isCompletedExceptionally());
        assertEquals(List.of("stop Bingo"), calls);
    }

    @Test
    void failedReleaseNeverDeletesPoints() {
        var result = start(Optional.of(row));
        released.completeExceptionally(new IllegalStateException());
        drain();
        assertTrue(result.isCompletedExceptionally());
        assertEquals(List.of("stop Bingo"), calls);
    }

    @Test
    void missingGameStopsNothing() {
        var result = start(Optional.empty());
        drain();
        assertTrue(result.join().isEmpty());
        assertTrue(calls.isEmpty());
    }
}
