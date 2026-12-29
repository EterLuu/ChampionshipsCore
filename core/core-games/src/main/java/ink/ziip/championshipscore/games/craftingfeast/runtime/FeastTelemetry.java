package ink.ziip.championshipscore.games.craftingfeast.runtime;

import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastGuest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.IntSupplier;

/**
 * One restaurant's service record for balance reviews: a line per finished guest visit, a line per
 * delivery batch and a closing summary. It only observes; a failing log sink mutes the record and
 * never reaches the game. Times are seconds since opening, and {@code -} marks a step that never
 * happened.
 */
final class FeastTelemetry {
    enum Visit {
        SERVED,
        LOST,
        /** Released by a blocked path or a removed entity, without a penalty. */
        BLOCKED,
        /** Still in the restaurant when service ended. */
        OPEN
    }

    enum Batch {
        FULL,
        PARTIAL,
        MISSED,
        BELL_FULL,
        BELL_PARTIAL,
        BELL_MISSED
    }

    /** A guest's timestamps; the restaurant keeps it next to the live customer. */
    static final class GuestRecord {
        private final FeastGuest guest;
        private final int arrived;
        private int ordering = -1;
        private int seated = -1;
        private boolean closed;

        private GuestRecord(FeastGuest guest, int arrived) {
            this.guest = guest;
            this.arrived = arrived;
        }
    }

    private static final class TicketRecord {
        final FeastDelivery.Order order;
        final int issued;
        int ready = -1;

        TicketRecord(FeastDelivery.Order order, int issued) {
            this.order = order;
            this.issued = issued;
        }

        @Override
        public String toString() {
            return "W"
                    + order.number()
                    + ":"
                    + order.request().id()
                    + "x"
                    + order.request().amount()
                    + "@"
                    + issued
                    + "/"
                    + time(ready);
        }
    }

    private final int restaurant;
    private final IntSupplier clock;
    private final BiConsumer<String, Object[]> sink;
    private final List<TicketRecord> tickets = new ArrayList<>();
    private final int[] visits = new int[Visit.values().length];
    private final int[] batches = new int[Batch.values().length];
    private int admitted;
    private int turnedAway;
    private int batch;
    private int hurriedAt = -1;
    private int riderAt = -1;
    private int hurriedBatches;
    private int dineInPoints;
    private int deliveryPoints;
    private boolean muted;

    /** {@code sink} receives a complete log message key and its arguments. */
    FeastTelemetry(int restaurant, IntSupplier clock, BiConsumer<String, Object[]> sink) {
        this.restaurant = restaurant;
        this.clock = clock;
        this.sink = sink;
    }

    // ----------------------------------------------------------------- guests

    GuestRecord admitted(FeastGuest guest) {
        admitted++;
        return new GuestRecord(guest, clock.getAsInt());
    }

    /** No free seat or no room in the line; the same ticket is offered again next time. */
    void turnedAway(int ticket) {
        turnedAway++;
        emit(
                "logs.games.CraftingFeast.telemetry.turned-away",
                restaurant,
                ticket,
                clock.getAsInt());
    }

    void ordering(GuestRecord record) {
        record.ordering = clock.getAsInt();
    }

    void seated(GuestRecord record) {
        record.seated = clock.getAsInt();
    }

    /** Writes the visit once; later calls for the same guest are ignored. */
    void finished(GuestRecord record, Visit outcome, int remaining, int points) {
        if (record.closed) return;
        record.closed = true;
        visits[outcome.ordinal()]++;
        dineInPoints += points;
        FeastGuest guest = record.guest;
        emit(
                "logs.games.CraftingFeast.telemetry.guest",
                restaurant,
                guest.ticket(),
                kind(guest),
                guest.request().id(),
                guest.request().amount(),
                guest.request().points(),
                outcome,
                record.arrived,
                time(record.ordering),
                time(record.seated),
                clock.getAsInt(),
                remaining,
                points);
    }

    private static String kind(FeastGuest guest) {
        if (guest.isSpecial()) return "SPECIAL";
        if (guest.vip()) return "VIP";
        return guest.request().clue() ? "CLUE" : "NORMAL";
    }

    // --------------------------------------------------------------- delivery

    void issued(FeastDelivery.Order order) {
        if (tickets.isEmpty()) {
            batch++;
            hurriedAt = -1;
            riderAt = -1;
        }
        tickets.add(new TicketRecord(order, clock.getAsInt()));
    }

    /** Keeps the first time a ticket was complete, even if items are taken out again. */
    void ready(FeastDelivery.Order order) {
        for (TicketRecord ticket : tickets)
            if (ticket.order.number() == order.number() && ticket.ready < 0)
                ticket.ready = clock.getAsInt();
    }

    void hurried() {
        hurriedAt = clock.getAsInt();
        hurriedBatches++;
    }

    void riderArrived() {
        riderAt = clock.getAsInt();
    }

    void settled(Batch outcome, int fulfilled, int points) {
        if (tickets.isEmpty()) return;
        batches[outcome.ordinal()]++;
        deliveryPoints += points;
        emit(
                "logs.games.CraftingFeast.telemetry.delivery",
                restaurant,
                batch,
                outcome,
                fulfilled,
                tickets.size(),
                String.join(",", tickets.stream().map(TicketRecord::toString).toList()),
                time(hurriedAt),
                time(riderAt),
                clock.getAsInt(),
                points);
        tickets.clear();
    }

    // ---------------------------------------------------------------- summary

    /**
     * Closes the record. {@code expected} and {@code awarded} are the team points the revenue is
     * worth and the points actually booked; a difference in any total marks the line MISMATCH.
     */
    void summary(
            String team, int members, int online, int revenue, double expected, double awarded) {
        int closed = 0;
        for (int count : visits) closed += count;
        boolean balanced =
                closed == admitted
                        && dineInPoints + deliveryPoints == revenue
                        && Math.abs(expected - awarded) < 0.01;
        emit(
                "logs.games.CraftingFeast.telemetry.summary",
                restaurant,
                team,
                online,
                members,
                admitted,
                turnedAway,
                visits[Visit.SERVED.ordinal()],
                visits[Visit.LOST.ordinal()],
                visits[Visit.BLOCKED.ordinal()],
                visits[Visit.OPEN.ordinal()],
                batches[Batch.FULL.ordinal()],
                batches[Batch.PARTIAL.ordinal()],
                batches[Batch.MISSED.ordinal()],
                batches[Batch.BELL_FULL.ordinal()]
                        + batches[Batch.BELL_PARTIAL.ordinal()]
                        + batches[Batch.BELL_MISSED.ordinal()],
                hurriedBatches,
                dineInPoints,
                deliveryPoints,
                String.format(java.util.Locale.ROOT, "%.2f", awarded),
                balanced ? "OK" : "MISMATCH");
    }

    private void emit(String key, Object... arguments) {
        if (muted) return;
        try {
            sink.accept(key, arguments);
        } catch (RuntimeException failure) {
            muted = true;
        }
    }

    private static String time(int seconds) {
        return seconds < 0 ? "-" : Integer.toString(seconds);
    }
}
