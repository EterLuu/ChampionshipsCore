package ink.ziip.championshipscore.worker.storage;

import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.transport.MatchEventPublisher;

import java.io.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * A reservation predates the first world mutation. Checkpoints follow durable outbox writes and
 * precede publication, so replay can repair a crash between those writes without losing a sequence.
 * Settled receipts fence redeliveries even after a different match has acquired the world.
 */
public final class WorkerMatchJournal {
    private static final int MAGIC = 0x43434a31;
    private static final int SLOT_MAGIC = 0x43434a32;
    private final String slotId;
    private final Path directory;
    private final Path receipts;
    private int untilPrune;

    private void pruneReceipts() {
        if (--untilPrune > 0) return;
        untilPrune = 128;
        try (var paths = Files.list(receipts)) {
            var files =
                    paths.filter(
                                    p ->
                                            p.getFileName()
                                                            .toString()
                                                            .matches(
                                                                    "[a-f0-9-]{36}[-_][0-9]+[.]receipt")
                                                    && Files.isRegularFile(
                                                            p, LinkOption.NOFOLLOW_LINKS))
                            .sorted(
                                    Comparator.comparingLong((Path p) -> p.toFile().lastModified())
                                            .reversed())
                            .skip(2048)
                            .limit(256)
                            .toList();
            long cutoff = System.currentTimeMillis() - java.time.Duration.ofDays(30).toMillis();
            for (var path : files)
                if (Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis() < cutoff)
                    Files.deleteIfExists(path);
        } catch (IOException | UncheckedIOException failure) {
            java.util.logging.Logger.getLogger(WorkerMatchJournal.class.getName())
                    .log(java.util.logging.Level.WARNING, "Receipt cleanup deferred", failure);
        }
    }

    private final BinaryProtocolCodec codec = new BinaryProtocolCodec();

    public record Key(UUID matchId, long epoch) {
        public Key {
            Objects.requireNonNull(matchId);
            if (epoch <= 0) throw new IllegalArgumentException("Invalid Bingo epoch");
        }

        public static Key of(MatchCommand command) {
            return new Key(command.matchId(), command.epoch());
        }

        static Key of(MatchEvent event) {
            return new Key(event.matchId(), event.epoch());
        }

        String name() {
            return matchId + "-" + epoch;
        }

        public MatchEvent event(long sequence, MatchEventType type, String key, String value) {
            return MatchMessages.event(
                    matchId, epoch, sequence, type, Map.of(key, value), Clock.systemUTC());
        }
    }

    public record Claim(Key key, Map<String, UUID> worlds, boolean reuse, String rejection) {
        public Claim {
            worlds = Map.copyOf(worlds);
            if (rejection.isEmpty()
                    ? worlds.size() != 3 || new HashSet<>(worlds.values()).size() != 3
                    : !worlds.isEmpty())
                throw new IllegalArgumentException("Invalid Bingo world claim");
        }

        boolean resetRequired(Map<String, UUID> current, boolean allowReuse) {
            if (worlds.isEmpty()) return false;
            if (current.size() != 3
                    || new HashSet<>(current.values()).size() != 3
                    || !worlds.keySet().equals(current.keySet())
                            && !sameSlot(worlds.keySet(), current.keySet()))
                throw new IllegalStateException(
                        "Bingo dimension names or identities changed during recovery");
            return !(allowReuse && reuse)
                    && !Collections.disjoint(worlds.values(), current.values());
        }
    }

    static boolean sameSlot(Set<String> before, Set<String> after) {
        String first = triadBase(before), second = triadBase(after);
        return first != null && first.equals(second);
    }

    private static String triadBase(Set<String> names) {
        if (names.size() != 3) return null;
        for (String name : names) {
            if (names.contains(name + "_nether") && names.contains(name + "_the_end"))
                return name.replaceFirst("_g[1-9][0-9]*$", "");
        }
        return null;
    }

    private record Entry(Claim claim, long sequence, boolean terminal, MatchEvent reserved) {
        Entry {
            if (sequence < 0
                    || (reserved != null
                            && (!terminal
                                    || reserved.seq() != sequence + 1
                                    || !claim.key().equals(Key.of(reserved))
                                    || !MatchMessages.validRelease(reserved))))
                throw new IllegalArgumentException("Invalid Bingo checkpoint");
        }

        MatchEvent next(boolean allowReuse) {
            Key key = claim.key();
            if (reserved != null) return reserved;
            if (!terminal) {
                if (!claim.rejection().isEmpty())
                    return key.event(
                            sequence + 1,
                            MatchEventType.PREPARE_FAILED,
                            "reason",
                            claim.rejection());
                return key.event(
                        sequence + 1, MatchEventType.ABORTED, "reason", "worker-restarted");
            }
            String worlds =
                    !claim.rejection().isEmpty()
                            ? "unclaimed"
                            : allowReuse && claim.reuse() ? "reused" : "reset";
            return key.event(sequence + 1, MatchEventType.RELEASED, "worlds", worlds);
        }
    }

    public WorkerMatchJournal(Path directory) throws IOException {
        this(directory, "bingo");
    }

    public WorkerMatchJournal(Path directory, String slotId) throws IOException {
        this.slotId = ink.ziip.championshipscore.protocol.GameType.fromSlot(slotId).slotId();
        Path previous = directory.resolveSibling("test-releases");
        if (Files.exists(previous)) {
            try (var files = Files.newDirectoryStream(previous, "*.release")) {
                if (files.iterator().hasNext())
                    throw new IOException(
                            "Finish pending test releases with the previous Worker before"
                                    + " upgrading");
            }
        }
        this.directory = Files.createDirectories(directory);
        receipts = Files.createDirectories(directory.resolve("settled"));
    }

    private Path path(Key key) {
        return directory.resolve(key.name() + ".claim");
    }

    private Path receipt(Key key) {
        return receipts.resolve(key.name() + ".receipt");
    }

    public synchronized MatchEvent settled(Key key) throws IOException {
        var file = receipt(key);
        if (Files.notExists(file)) return null;
        MatchEvent event = codec.decodeEvent(Files.readAllBytes(file));
        if (!event.slotId().equals(slotId)
                || !key.equals(Key.of(event))
                || !MatchMessages.validRelease(event))
            throw new IOException("Invalid Bingo release receipt: " + file);
        return event;
    }

    public synchronized boolean claim(Claim claim) throws IOException {
        if (settled(claim.key()) != null) return false;
        Path file = path(claim.key());
        if (!Files.notExists(file)) {
            if (read(file).claim().equals(claim)) return false;
            throw new IOException("Bingo claim changed before release: " + claim.key());
        }
        write(new Entry(claim, 0, false, null));
        return true;
    }

    /** Called by the outbox on its IO thread, including during recovery of pending files. */
    synchronized void checkpoint(MatchEvent event) throws IOException {
        if (!event.slotId().equals(slotId)) throw new IOException("Wrong slot in event");
        Key key = Key.of(event);
        Path file = path(key);
        if (Files.notExists(file)) {
            var released = settled(key);
            if (released != null && (event.seq() < released.seq() || event.equals(released)))
                return;
            throw new IOException("No claim for Bingo event " + event.messageId());
        }
        var entry = read(file);
        if (event.seq() <= entry.sequence()) return;
        if (event.seq() != entry.sequence() + 1)
            throw new IOException("Missing Bingo event before " + event.messageId());
        if (event.type() == MatchEventType.RELEASED) {
            if (!entry.terminal()
                    || !MatchMessages.validRelease(event)
                    || (entry.reserved() != null && !entry.reserved().equals(event)))
                throw new IOException("Bingo release conflicts with durable state");
            atomicWrite(receipt(key), codec.encodeEvent(event));
            Files.delete(file);
            pruneReceipts();
            return;
        }
        if (entry.reserved() != null) throw new IOException("Bingo release was already reserved");
        boolean terminal =
                switch (event.type()) {
                    case ABORTED, FINISHED, FAILED, PREPARE_FAILED -> true;
                    default -> entry.terminal();
                };
        write(new Entry(entry.claim(), event.seq(), terminal, null));
    }

    public synchronized void reserve(MatchEvent release) throws IOException {
        if (!slotId.equals(release.slotId()) || !"reset".equals(release.attributes().get("worlds")))
            throw new IOException("Only a pending world reset may reserve a release");
        var entry = read(path(Key.of(release)));
        if (entry.reserved() != null) {
            if (release.equals(entry.reserved())) return;
            throw new IOException("Bingo release changed before reset");
        }
        write(new Entry(entry.claim(), entry.sequence(), entry.terminal(), release));
    }

    private synchronized List<Entry> pending() throws IOException {
        var result = new ArrayList<Entry>();
        try (var files = Files.newDirectoryStream(directory, "*.claim")) {
            for (var file : files) {
                var entry = read(file);
                if (settled(entry.claim().key()) == null) result.add(entry);
                else Files.delete(file);
            }
        }
        return List.copyOf(result);
    }

    /** Replay the outbox first. A surviving claim without a live session cannot resume gameplay. */
    public CompletionStage<Boolean> recover(
            Map<String, UUID> current, boolean allowReuse, MatchEventPublisher events) {
        return CompletableFuture.supplyAsync(
                        () -> {
                            try {
                                return pending();
                            } catch (IOException failure) {
                                throw new UncheckedIOException(failure);
                            }
                        })
                .thenCompose(
                        entries -> {
                            CompletionStage<Boolean> chain =
                                    CompletableFuture.completedFuture(true);
                            for (var entry : entries) {
                                if (entry.claim().resetRequired(current, allowReuse)) {
                                    chain = chain.thenApply(ignored -> false);
                                    continue;
                                }
                                chain =
                                        chain.thenCompose(
                                                ready ->
                                                        resume(entry, allowReuse, events)
                                                                .thenApply(ignored -> ready));
                            }
                            return chain;
                        });
    }

    private CompletionStage<?> resume(Entry entry, boolean allowReuse, MatchEventPublisher events) {
        var event = entry.next(allowReuse);
        if (!event.slotId().equals(slotId)) event = event.withSlot(slotId);
        var sent = events.publishEvent(event);
        if (entry.terminal()) return sent;
        var release =
                new Entry(entry.claim(), event.seq(), true, null).next(allowReuse).withSlot(slotId);
        return sent.thenCompose(ignored -> events.publishEvent(release));
    }

    private Entry read(Path file) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            int magic = in.readInt();
            if (magic != SLOT_MAGIC && magic != MAGIC)
                throw new IOException("Invalid world claim version");
            if (!slotId.equals(magic == MAGIC ? "bingo" : in.readUTF()))
                throw new IOException("Wrong slot in journal");
            var key = new Key(UUID.fromString(in.readUTF()), in.readLong());
            if (!file.equals(path(key))) throw new IOException("Invalid Bingo claim identity");
            boolean reuse = in.readBoolean();
            String rejection = in.readUTF();
            Map<String, UUID> worlds = new TreeMap<>();
            int count = in.readUnsignedByte();
            for (int i = 0; i < count; i++)
                if (worlds.put(in.readUTF(), UUID.fromString(in.readUTF())) != null)
                    throw new IOException("Duplicate Bingo world");
            long sequence = in.readLong();
            boolean terminal = in.readBoolean();
            int size = in.readInt();
            if (size < 0 || size > 4 * 1024 * 1024)
                throw new IOException("Invalid Bingo release size");
            byte[] data = in.readNBytes(size);
            if (data.length != size || in.read() != -1)
                throw new IOException("Corrupt Bingo claim");
            return new Entry(
                    new Claim(key, worlds, reuse, rejection),
                    sequence,
                    terminal,
                    size == 0 ? null : codec.decodeEvent(data));
        } catch (RuntimeException failure) {
            throw new IOException("Invalid Bingo claim: " + file, failure);
        }
    }

    private void write(Entry entry) throws IOException {
        var bytes = new ByteArrayOutputStream();
        Claim claim = entry.claim();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(SLOT_MAGIC);
            out.writeUTF(slotId);
            out.writeUTF(claim.key().matchId().toString());
            out.writeLong(claim.key().epoch());
            out.writeBoolean(claim.reuse());
            out.writeUTF(claim.rejection());
            out.writeByte(claim.worlds().size());
            for (var world : new TreeMap<>(claim.worlds()).entrySet()) {
                out.writeUTF(world.getKey());
                out.writeUTF(world.getValue().toString());
            }
            out.writeLong(entry.sequence());
            out.writeBoolean(entry.terminal());
            var event =
                    entry.reserved() == null ? new byte[0] : codec.encodeEvent(entry.reserved());
            out.writeInt(event.length);
            out.write(event);
        }
        atomicWrite(path(claim.key()), bytes.toByteArray());
    }

    private static void atomicWrite(Path target, byte[] data) throws IOException {
        Path temp = Files.createTempFile(target.getParent(), ".checkpoint-", ".tmp");
        try {
            Files.write(temp, data, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
            Files.move(
                    temp,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
