package ink.ziip.championshipscore.games.craftingfeast.model;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * The delivery race. Every contender gets the same order at the same moment; the earlier it hands
 * the order in, the larger the bonus. From the seventh place on only the base points remain, and
 * the deadline closes the order for everyone.
 */
public final class FeastDelivery {
    /** Places that earn a bonus on top of the base points. */
    public static final int BONUS_PLACES = 6;

    public enum Event {
        NONE,
        /** A new order opened for every contender. */
        OPENED,
        /** The order closed, at the deadline or because everyone handed it in. */
        CLOSED
    }

    /** One race order; {@code number} counts from 1 and is shown as W1, W2... */
    public record Order(int number, FeastRequest request) {}

    public record Timing(int firstSeconds, int windowSeconds, int breakSeconds) {
        public Timing {
            if (firstSeconds < 1
                    || firstSeconds > 3600
                    || windowSeconds < 10
                    || windowSeconds > 600
                    || breakSeconds < 1
                    || breakSeconds > 600)
                throw new IllegalArgumentException("Invalid Crafting Feast delivery timing");
        }
    }

    private final Timing timing;
    private final IntFunction<FeastRequest> orders;
    private final int contenders;
    private final Map<Object, Integer> places = new HashMap<>();
    private Order order;
    private int issued;
    private int countdown;

    public FeastDelivery(Timing timing, IntFunction<FeastRequest> orders, int contenders) {
        if (timing == null || orders == null || contenders < 1)
            throw new IllegalArgumentException("Invalid delivery");
        this.timing = timing;
        this.orders = orders;
        this.contenders = contenders;
        countdown = timing.firstSeconds();
    }

    /** The open order, or null between two races. */
    public Order order() {
        return order;
    }

    /** Seconds to the deadline of the open order, or to the next order. */
    public int countdown() {
        return countdown;
    }

    public Timing timing() {
        return timing;
    }

    /** The place {@code contender} took in the open order, or 0. */
    public int place(Object contender) {
        return places.getOrDefault(contender, 0);
    }

    /** Contenders that handed in the open order. */
    public int finished() {
        return places.size();
    }

    /** The place the next contender will take. */
    public int nextPlace() {
        return places.size() + 1;
    }

    /** Whether the open order, or the next one, still ends within {@code remaining} seconds. */
    public boolean fits(int remaining) {
        return order != null || remaining - countdown > timing.windowSeconds();
    }

    /** Advances one second. {@code accepting} allows a new order to open. */
    public Event tick(boolean accepting) {
        if (order == null) {
            if (!accepting || --countdown > 0) return Event.NONE;
            order = new Order(issued + 1, orders.apply(issued));
            issued++;
            countdown = timing.windowSeconds();
            return Event.OPENED;
        }
        if (--countdown > 0 && places.size() < contenders) return Event.NONE;
        order = null;
        places.clear();
        countdown = timing.breakSeconds();
        return Event.CLOSED;
    }

    /**
     * Hands in the open order for everyone who completed it in the same instant. They share one
     * place, and the next contender is ranked behind all of them.
     */
    public int finish(Collection<?> together) {
        if (order == null) throw new IllegalStateException("No open delivery order");
        int place = nextPlace();
        for (Object contender : together) places.putIfAbsent(contender, place);
        return place;
    }

    /** The bonus falls in even steps from {@code firstPercent} to nothing at seventh place. */
    public static int bonusPercent(int place, int firstPercent) {
        if (place < 1) throw new IllegalArgumentException("Places count from 1");
        if (place > BONUS_PLACES) return 0;
        return Math.round((float) firstPercent * (BONUS_PLACES + 1 - place) / BONUS_PLACES);
    }
}
