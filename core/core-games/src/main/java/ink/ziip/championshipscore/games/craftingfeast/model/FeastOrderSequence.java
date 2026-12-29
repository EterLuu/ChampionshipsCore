package ink.ziip.championshipscore.games.craftingfeast.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The game's shared guest sequence. Every restaurant draws the same n-th guest, so teams face
 * identical orders, VIPs and rare special guests while the menu is reshuffled each round.
 */
public final class FeastOrderSequence {
    /** Base-point threshold above which two orders should not appear back-to-back if avoidable. */
    public static final int HEAVY_ORDER_POINTS = 220;

    /**
     * Base points of the delivery race: a step above the usual table order, short of the longest
     * production chains, which would leave most teams without a chance before the deadline.
     */
    public static final int DELIVERY_MIN_POINTS = 180;

    public static final int DELIVERY_MAX_POINTS = 250;

    private final Random random;
    private final int vipEvery;
    private final List<FeastGuestProfile> specials;
    private final int specialChancePercent;
    private final List<FeastGuestProfile> vips;
    private final Deck deck;
    private final Deck deliveries;
    private final List<FeastGuest> guests = new ArrayList<>();

    public FeastOrderSequence(List<FeastRequest> menu, long seed, int vipEvery) {
        this(menu, seed, vipEvery, List.of(), 0, List.of());
    }

    public FeastOrderSequence(
            List<FeastRequest> menu,
            long seed,
            int vipEvery,
            List<FeastGuestProfile> specials,
            int specialChancePercent,
            List<FeastGuestProfile> vips) {
        if (menu == null || menu.isEmpty()) throw new IllegalArgumentException("Empty menu");
        if (vipEvery < 0) throw new IllegalArgumentException("Negative VIP interval");
        if (specialChancePercent < 0 || specialChancePercent > 100)
            throw new IllegalArgumentException("Invalid special guest chance");
        this.random = new Random(seed);
        this.vipEvery = vipEvery;
        this.specials = List.copyOf(specials);
        this.vips = List.copyOf(vips);
        this.specialChancePercent = specials.isEmpty() ? 0 : specialChancePercent;
        deck = new Deck(menu, random);
        // Delivery orders draw from their own shuffled deck so they never shift the guests. Clue
        // orders stay at the tables: a shelf ticket always names its item. Only a menu made of
        // nothing but clues still delivers them.
        List<FeastRequest> named = menu.stream().filter(request -> !request.clue()).toList();
        List<FeastRequest> hard =
                named.stream()
                        .filter(
                                request ->
                                        request.points() >= DELIVERY_MIN_POINTS
                                                && request.points() <= DELIVERY_MAX_POINTS)
                        .toList();
        deliveries =
                new Deck(
                        !hard.isEmpty() ? hard : named.isEmpty() ? menu : named,
                        new Random(seed ^ 0x6A09E667F3BCC909L));
    }

    public FeastGuest guest(int index) {
        if (index < 0) throw new IllegalArgumentException("Negative guest index");
        while (guests.size() <= index) guests.add(next(guests.size()));
        return guests.get(index);
    }

    private FeastGuest next(int index) {
        if (specialChancePercent > 0 && random.nextInt(100) < specialChancePercent)
            return namedGuest(index, specials, false);
        boolean vip = vipEvery > 0 && index % vipEvery == vipEvery - 1;
        if (vip && !vips.isEmpty()) return namedGuest(index, vips, true);
        return new FeastGuest(index + 1, deck.next(), vip, null);
    }

    private FeastGuest namedGuest(int index, List<FeastGuestProfile> profiles, boolean vip) {
        FeastGuestProfile profile = profiles.get(random.nextInt(profiles.size()));
        FeastRequest request = profile.requests().get(random.nextInt(profile.requests().size()));
        return new FeastGuest(index + 1, request, vip, profile);
    }

    /**
     * The n-th delivery order, never a clue and never a VIP's or special guest's own dish; every
     * restaurant receives the same delivery sequence.
     */
    public FeastRequest delivery(int index) {
        if (index < 0) throw new IllegalArgumentException("Negative delivery index");
        return deliveries.get(index);
    }

    /** A menu reshuffled round after round. */
    private static final class Deck {
        private final List<FeastRequest> menu;
        private final Random random;
        private final List<FeastRequest> cards = new ArrayList<>();
        private int dealt;

        Deck(List<FeastRequest> menu, Random random) {
            this.menu = List.copyOf(menu);
            this.random = random;
        }

        FeastRequest next() {
            return get(dealt++);
        }

        FeastRequest get(int index) {
            while (cards.size() <= index) {
                List<FeastRequest> round = new ArrayList<>(menu);
                java.util.Collections.shuffle(round, random);
                FeastRequest previous = cards.isEmpty() ? null : cards.getLast();
                // Never serve the same dish twice in a row across a reshuffle boundary.
                if (round.size() > 1 && previous != null && previous.equals(round.getFirst()))
                    round.add(round.removeFirst());
                spreadHeavyOrders(round, previous);
                cards.addAll(round);
            }
            return cards.get(index);
        }

        private static void spreadHeavyOrders(List<FeastRequest> round, FeastRequest beforeFirst) {
            int n = round.size();
            if (n < 3) return;
            for (int i = 0; i < n; i++) {
                FeastRequest prev = i == 0 ? beforeFirst : round.get(i - 1);
                if (prev == null || !isHeavy(prev) || !isHeavy(round.get(i))) continue;
                int swapWith = findLightSwapTarget(round, beforeFirst, i);
                if (swapWith >= 0) java.util.Collections.swap(round, i, swapWith);
            }
        }

        private static int findLightSwapTarget(
                List<FeastRequest> round, FeastRequest beforeFirst, int heavyIdx) {
            int n = round.size();
            FeastRequest heavyItem = round.get(heavyIdx);
            FeastRequest prevOfHeavy = heavyIdx == 0 ? beforeFirst : round.get(heavyIdx - 1);
            FeastRequest nextOfHeavy = heavyIdx + 1 < n ? round.get(heavyIdx + 1) : null;
            // Search forward first, then backward into non-adjacent slots for tail clusters.
            for (int pass = 0; pass < 2; pass++) {
                int start = pass == 0 ? heavyIdx + 1 : 0;
                int end = pass == 0 ? n : Math.max(0, heavyIdx - 1);
                for (int j = start; j < end; j++) {
                    FeastRequest light = round.get(j);
                    if (isHeavy(light)) continue;
                    if (light.equals(prevOfHeavy)
                            || (nextOfHeavy != null
                                    && j != heavyIdx + 1
                                    && light.equals(nextOfHeavy))) continue;
                    FeastRequest prevOfJ =
                            j == 0 ? beforeFirst : (j - 1 == heavyIdx ? light : round.get(j - 1));
                    FeastRequest nextOfJ =
                            j + 1 >= n ? null : (j + 1 == heavyIdx ? light : round.get(j + 1));
                    if (prevOfJ != null && (isHeavy(prevOfJ) || heavyItem.equals(prevOfJ)))
                        continue;
                    if (nextOfJ != null && (isHeavy(nextOfJ) || heavyItem.equals(nextOfJ)))
                        continue;
                    return j;
                }
            }
            return -1;
        }

        private static boolean isHeavy(FeastRequest request) {
            return request.points() >= HEAVY_ORDER_POINTS;
        }
    }
}
