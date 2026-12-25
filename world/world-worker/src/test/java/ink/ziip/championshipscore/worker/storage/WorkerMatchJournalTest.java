package ink.ziip.championshipscore.worker.storage;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.transport.DeliveryReceipt;
import ink.ziip.championshipscore.worker.command.WorkerCommands;
import ink.ziip.championshipscore.worker.storage.WorkerMatchJournal.Claim;
import ink.ziip.championshipscore.worker.storage.WorkerMatchJournal.Key;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

class WorkerMatchJournalTest {
    @TempDir Path directory;
    private final Key key = new Key(UUID.randomUUID(), 2);
    private final Map<String, UUID> initial = worlds();
    private final Claim claim = new Claim(key, initial, false, "");
    private final List<MatchEvent> published = new CopyOnWriteArrayList<>();

    @Test
    void generationNamesMayChangeButTheSlotAndCompleteDimensionSetMustMatch() throws Exception {
        var a =
                Map.of(
                        "minehunt_g1",
                        UUID.randomUUID(),
                        "minehunt_g1_nether",
                        UUID.randomUUID(),
                        "minehunt_g1_the_end",
                        UUID.randomUUID());
        var b =
                Map.of(
                        "minehunt_g2",
                        UUID.randomUUID(),
                        "minehunt_g2_nether",
                        UUID.randomUUID(),
                        "minehunt_g2_the_end",
                        UUID.randomUUID());
        var journal = new WorkerMatchJournal(directory.resolve("minehunt"), "minehunt");
        var reservation = new Claim(key, a, false, "");
        assertTrue(journal.claim(reservation));
        assertFalse(reservation.resetRequired(b, false));
        assertThrows(IllegalStateException.class, () -> reservation.resetRequired(initial, false));
        assertThrows(
                IOException.class,
                () -> journal.checkpoint(key.event(1, MatchEventType.STARTED, "state", "RUNNING")));
        try (var outbox = outbox(journal)) {
            assertTrue(
                    journal.recover(b, false, outbox)
                            .toCompletableFuture()
                            .get(5, TimeUnit.SECONDS));
        }
        assertEquals(
                List.of("minehunt", "minehunt"),
                published.stream().map(MatchEvent::slotId).toList());
        assertEquals(MatchEventType.RELEASED, journal.settled(key).type());
    }

    private Map<String, UUID> worlds() {
        return Map.of(
                "bingo",
                UUID.randomUUID(),
                "bingo_nether",
                UUID.randomUUID(),
                "bingo_the_end",
                UUID.randomUUID());
    }

    private WorkerMatchJournal journal() throws IOException {
        return new WorkerMatchJournal(directory.resolve("matches"));
    }

    private DurableEventOutbox outbox(WorkerMatchJournal journal) throws Exception {
        var outbox =
                new DurableEventOutbox(
                        event -> {
                            published.add(event);
                            return CompletableFuture.completedFuture(
                                    new DeliveryReceipt(event.messageId(), "events", "1-0", 1));
                        },
                        directory.resolve("outbox"),
                        event -> fail("staging"),
                        journal);
        outbox.initialize();
        return outbox;
    }

    private boolean recover(Map<String, UUID> worlds) throws Exception {
        return recover(worlds, false);
    }

    private boolean recover(Map<String, UUID> worlds, boolean allowReuse) throws Exception {
        var journal = journal();
        try (var outbox = outbox(journal)) {
            outbox.replay().toCompletableFuture().get(5, TimeUnit.SECONDS);
            return journal.recover(worlds, allowReuse, outbox)
                    .toCompletableFuture()
                    .get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void interruptingLivePlayRequiresAllThreeWorldsBeforeAbortAndRelease() throws Exception {
        var journal = journal();
        assertTrue(journal.claim(claim));
        journal.checkpoint(key.event(1, MatchEventType.READY, "workerId", "worker"));
        journal.checkpoint(key.event(2, MatchEventType.HEARTBEAT, "state", "RUNNING"));
        assertFalse(recover(initial));
        var partial = new HashMap<>(initial);
        partial.put("bingo", UUID.randomUUID());
        assertFalse(recover(partial));
        assertTrue(published.isEmpty());
        assertTrue(recover(worlds()));
        assertEquals(
                List.of(MatchEventType.ABORTED, MatchEventType.RELEASED),
                published.stream().map(MatchEvent::type).toList());
        assertEquals(List.of(3L, 4L), published.stream().map(MatchEvent::seq).toList());
        assertEquals(published.getLast(), journal().settled(key));
        assertFalse(journal().claim(claim));
        assertTrue(recover(worlds()));
        assertEquals(2, published.size());
    }

    @Test
    void outboxReplayRepairsCrashBetweenEventAndCheckpointEvenAfterFinish() throws Exception {
        assertTrue(journal().claim(claim));
        var terminal = key.event(1, MatchEventType.FINISHED, "reason", "time");
        try (var first =
                new DurableEventOutbox(
                        e -> new CompletableFuture<>(), directory.resolve("outbox"))) {
            first.initialize();
            first.publishEvent(terminal);
            first.staged(key.matchId(), key.epoch()).toCompletableFuture().get(5, TimeUnit.SECONDS);
        }
        assertTrue(recover(worlds()));
        assertEquals(
                List.of(MatchEventType.FINISHED, MatchEventType.RELEASED),
                published.stream().map(MatchEvent::type).toList());
        assertEquals(2, published.getLast().seq());
    }

    @Test
    void reservedIdentitySurvivesPublicationFailureAndDuplicateReservations() throws Exception {
        var journal = journal();
        journal.claim(claim);
        journal.checkpoint(key.event(1, MatchEventType.ABORTED, "reason", "stop"));
        var event = key.event(2, MatchEventType.RELEASED, "worlds", "reset");
        journal.reserve(event);
        journal.reserve(event);
        assertThrows(
                IOException.class,
                () -> journal.reserve(key.event(3, MatchEventType.RELEASED, "worlds", "reset")));
        assertThrows(
                CompletionException.class,
                () ->
                        journal.recover(
                                        worlds(),
                                        false,
                                        ignored ->
                                                CompletableFuture.failedFuture(
                                                        new IOException("offline")))
                                .toCompletableFuture()
                                .join());
        assertFalse(recover(initial));
        assertTrue(recover(worlds()));
        assertEquals(List.of(event), published);
        assertEquals(event, journal.settled(key));
    }

    @Test
    void rejectionAndReuseDoNotRequireFreshWorldsButNeverGiveTheKeyBack() throws Exception {
        for (var rejected : List.of(true, false)) {
            var id = new Key(UUID.randomUUID(), 1);
            var reservation =
                    new Claim(
                            id,
                            rejected ? Map.of() : initial,
                            !rejected,
                            rejected ? "test-disabled" : "");
            var journal = journal();
            assertTrue(journal.claim(reservation));
            assertFalse(journal.claim(reservation));
            assertTrue(recover(initial, true));
            assertFalse(journal.claim(reservation));
            assertEquals(
                    rejected ? MatchEventType.PREPARE_FAILED : MatchEventType.ABORTED,
                    published.getFirst().type());
            assertEquals(
                    rejected ? "unclaimed" : "reused",
                    published.getLast().attributes().get("worlds"));
            published.clear();
        }
    }

    @Test
    void freshMeansThreeDisjointIdentitiesEvenAfterSwitchingOffReuse() throws Exception {
        var journal = journal();
        assertTrue(journal.claim(new Claim(key, initial, true, "")));
        assertFalse(recover(initial));
        var swapped =
                Map.of(
                        "bingo",
                        initial.get("bingo_the_end"),
                        "bingo_nether",
                        initial.get("bingo"),
                        "bingo_the_end",
                        initial.get("bingo_nether"));
        assertFalse(recover(swapped));
        assertThrows(
                ExecutionException.class, () -> recover(Map.of("replacement", UUID.randomUUID())));
        assertTrue(published.isEmpty());
        assertTrue(recover(worlds()));
        assertEquals("reset", published.getLast().attributes().get("worlds"));
        assertThrows(
                IOException.class,
                () ->
                        journal.checkpoint(
                                key.event(2, MatchEventType.RELEASED, "worlds", "reused")));
    }

    @Test
    void enablingReuseLaterCannotOverrideAnEarlierRequiredReset() throws Exception {
        assertTrue(journal().claim(claim));
        assertFalse(recover(initial, true));
        assertTrue(recover(worlds(), true));
        assertEquals("reset", published.getLast().attributes().get("worlds"));
    }

    @Test
    void upgradeRefusesToSkipPendingTestReceipts() throws Exception {
        var folder = Files.createDirectory(directory.resolve("test-releases"));
        var old = Files.writeString(folder.resolve("pending.release"), "pending");
        assertThrows(IOException.class, this::journal);
        assertEquals("pending", Files.readString(old));
    }

    @Test
    void conflictingClaimsGapsAndCorruptFilesStopAdmission() throws Exception {
        var journal = journal();
        journal.claim(claim);
        assertThrows(IOException.class, () -> journal.claim(new Claim(key, worlds(), false, "")));
        assertThrows(
                IOException.class,
                () -> journal.checkpoint(key.event(2, MatchEventType.READY, "workerId", "worker")));
        assertThrows(
                IOException.class,
                () -> journal.checkpoint(key.event(1, MatchEventType.RELEASED, "worlds", "reset")));
        Files.writeString(directory.resolve("matches/invalid.claim"), "corrupt");
        assertThrows(ExecutionException.class, () -> recover(worlds()));
        assertTrue(published.isEmpty());
    }

    @Test
    void stalledCommandDoesNotPreventCancellationOrCompleteTheOperation() throws Exception {
        var original = new CompletableFuture<Boolean>();
        var timed = WorkerCommands.disposition(original, 1, TimeUnit.MILLISECONDS);
        assertEquals(
                ink.ziip.championshipscore.protocol.transport.DeliveryDisposition.RETRY,
                timed.toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertFalse(original.isDone());
        assertTrue(original.complete(true));
    }

    @Test
    void oldReceiptsRetainNewestReplayWindow() throws Exception {
        var folder = Files.createDirectories(directory.resolve("matches/settled"));
        var first = folder.resolve(new Key(UUID.randomUUID(), 1).name() + ".receipt");
        Files.setLastModifiedTime(
                Files.createFile(first), java.nio.file.attribute.FileTime.fromMillis(1000));
        for (int i = 0; i < 2048; i++)
            Files.createFile(folder.resolve(new Key(UUID.randomUUID(), 1).name() + ".receipt"));
        var unrelated = Files.createFile(folder.resolve("unrelated"));
        var journal = journal();
        assertTrue(journal.claim(claim));
        journal.checkpoint(key.event(1, MatchEventType.ABORTED, "reason", "test"));
        journal.checkpoint(key.event(2, MatchEventType.RELEASED, "worlds", "reset"));
        assertFalse(Files.exists(first));
        assertTrue(Files.exists(unrelated));
        try (var paths = Files.list(folder)) {
            assertEquals(2050, paths.count());
        }
    }
}
