package ink.ziip.championshipscore.games.craftingfeast.model;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery.Event;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery.Timing;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class FeastDeliveryTest {
    private static final Timing TIMING = new Timing(3, 10, 5);

    private static FeastRequest request(int index) {
        return new FeastRequest("dish" + index, "Dish " + index, Material.BREAD, 1, 200);
    }

    private static FeastDelivery race(int contenders) {
        return new FeastDelivery(TIMING, FeastDeliveryTest::request, contenders);
    }

    private static void open(FeastDelivery race) {
        for (int i = 0; i < 60; i++) if (race.tick(true) == Event.OPENED) return;
        fail("no order opened");
    }

    @Test
    void theBonusFallsEvenlyToTheSixthPlaceAndThenOnlyBasePointsRemain() {
        var bonuses = new ArrayList<Integer>();
        for (int place = 1; place <= 8; place++)
            bonuses.add(FeastDelivery.bonusPercent(place, 100));
        assertEquals(List.of(100, 83, 67, 50, 33, 17, 0, 0), bonuses);
        assertEquals(400, request(0).deliveryPoints(FeastDelivery.bonusPercent(1, 100)));
        assertEquals(200, request(0).deliveryPoints(FeastDelivery.bonusPercent(7, 100)));
        assertThrows(IllegalArgumentException.class, () -> FeastDelivery.bonusPercent(0, 100));
    }

    @Test
    void placesFollowTheHandInOrderAndTiesShareOne() {
        var race = race(16);
        open(race);
        assertEquals(1, race.finish(List.of("a")));
        assertEquals(2, race.finish(List.of("b", "c")));
        assertEquals(4, race.finish(List.of("d")));
        assertEquals(
                List.of(1, 2, 2, 4),
                List.of(race.place("a"), race.place("b"), race.place("c"), race.place("d")));
        assertEquals(0, race.place("e"));
        assertEquals(4, race.finished());
        race.finish(List.of("a"));
        assertEquals(1, race.place("a"), "a second hand-in cannot change a place");
    }

    @Test
    void theDeadlineClosesTheOrderForEveryoneAndTheNextOneStartsClean() {
        var race = race(3);
        assertNull(race.order());
        open(race);
        assertEquals(1, race.order().number());
        assertEquals(10, race.countdown());
        race.finish(List.of("a"));
        for (int i = 0; i < 9; i++) assertEquals(Event.NONE, race.tick(true));
        assertEquals(Event.CLOSED, race.tick(true));
        assertNull(race.order());
        assertThrows(IllegalStateException.class, () -> race.finish(List.of("b")));
        for (int i = 0; i < 4; i++) assertEquals(Event.NONE, race.tick(true));
        assertEquals(Event.OPENED, race.tick(true));
        assertEquals("dish1", race.order().request().id());
        assertEquals(0, race.place("a"));
    }

    @Test
    void anOrderEveryoneHandedInClosesAtOnce() {
        var race = race(2);
        open(race);
        race.finish(List.of("a"));
        assertEquals(Event.NONE, race.tick(true));
        race.finish(List.of("b"));
        assertEquals(Event.CLOSED, race.tick(true));
        assertEquals(5, race.countdown());
    }

    @Test
    void anOrderOnlyOpensWhenItsWholeWindowFitsIntoTheRemainingService() {
        var race = race(2);
        assertTrue(race.fits(14));
        assertFalse(race.fits(13));
        for (int i = 0; i < 20; i++) assertEquals(Event.NONE, race.tick(false));
        open(race);
        assertTrue(race.fits(1), "an open order runs to its deadline");
    }

    @Test
    void theCustomTimelineOffersFiveOrdersAndNoneIsOpenAtTheClosingBell() {
        var race = new FeastDelivery(new Timing(30, 90, 20), FeastDeliveryTest::request, 16);
        var opened = new ArrayList<Integer>();
        for (int timer = 599; timer > 0; timer--)
            if (race.tick(race.fits(timer)) == Event.OPENED) opened.add(600 - timer);
        assertEquals(List.of(30, 140, 250, 360, 470), opened);
        assertNull(race.order());
    }

    @Test
    void invalidTimelinesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Timing(0, 90, 20));
        assertThrows(IllegalArgumentException.class, () -> new Timing(30, 9, 20));
        assertThrows(IllegalArgumentException.class, () -> new Timing(30, 90, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new FeastDelivery(TIMING, FeastDeliveryTest::request, 0));
    }
}
