package ink.ziip.championshipscore.games.craftingfeast.runtime;

import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastGuest;

import java.util.function.BiConsumer;
import java.util.function.IntSupplier;

/**
 * One restaurant's service record for balance reviews: a line per finished guest visit, a line per
 * delivery order and a closing summary. It only observes; a failing log sink mutes the record and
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

    private final int restaurant;
    private final IntSupplier clock;
    private final BiConsumer<String, Object[]> sink;
    private final int[] visits = new int[Visit.values().length];
    private int admitted;
    private int turnedAway;
    private FeastDelivery.Order ticket;
    private int issuedAt;
    private int deliveries;
    private int deliveriesMissed;
    private int deliveriesFirst;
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
        ticket = order;
        issuedAt = clock.getAsInt();
    }

    void delivered(int place, int points) {
        if (ticket == null) return;
        deliveries++;
        if (place == 1) deliveriesFirst++;
        deliveryPoints += points;
        settle(Visit.SERVED, Integer.toString(place), points);
    }

    void missedDelivery() {
        if (ticket == null) return;
        deliveriesMissed++;
        settle(Visit.LOST, "-", 0);
    }

    /** Writes the race order once; {@code place} is shared by restaurants finishing together. */
    private void settle(Visit outcome, String place, int points) {
        emit(
                "logs.games.CraftingFeast.telemetry.delivery",
                restaurant,
                ticket.number(),
                ticket.request().id(),
                ticket.request().amount(),
                ticket.request().points(),
                outcome,
                place,
                issuedAt,
                clock.getAsInt(),
                points);
        ticket = null;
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
                deliveries,
                deliveriesMissed,
                deliveriesFirst,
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
