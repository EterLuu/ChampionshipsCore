package ink.ziip.championshipscore.games.craftingfeast.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;
import ink.ziip.championshipscore.games.craftingfeast.presentation.FeastBoardText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class FeastDeliveryDeskTest {
    @Test
    void onlyActualIncreasesChangeShelfCreditEvenWithinOneTick() {
        var cook = java.util.UUID.randomUUID();
        var other = java.util.UUID.randomUUID();
        var credit = new ShelfCredit();
        credit.beforeAction(cook, 0);
        credit.beforeAction(other, 2);
        assertEquals(cook, credit.resolve(2));
        credit.beforeAction(other, 2);
        assertEquals(cook, credit.resolve(1));
        credit.beforeAction(other, 1);
        assertEquals(other, credit.resolve(3));
        credit.beforeAction(cook, 3);
        assertNull(credit.resolve(0));
    }

    private static final FeastRequest BREAD =
            new FeastRequest("secret", "秘密菜品", Material.BREAD, 1, 200);

    private final CraftingFeastConfig config = mock(CraftingFeastConfig.class);
    private final FeastDelivery race =
            new FeastDelivery(new FeastDelivery.Timing(1, 60, 20), i -> BREAD, 16);

    /** A restaurant whose shelf state the test decides. */
    private final class Kitchen {
        final FeastRestaurant restaurant = mock(FeastRestaurant.class);
        final FeastDeliveryDesk desk = spy(allocate(FeastDeliveryDesk.class));
        boolean cooked;

        Kitchen(String name) throws Exception {
            var team = mock(ink.ziip.championshipscore.api.team.ChampionshipTeam.class);
            when(team.getColoredName()).thenReturn(name);
            when(restaurant.acceptingDeliveries()).thenReturn(true);
            when(config.getDeliveryBonusPercent()).thenReturn(100);
            set(restaurant, "delivery", desk);
            set(restaurant, "team", team);
            set(desk, "restaurant", restaurant);
            set(desk, "config", config);
            set(desk, "delivery", race);
            doAnswer(call -> cooked).when(desk).ready();
            doNothing().when(desk).opened();
            doNothing().when(desk).expired();
            doNothing().when(desk).finish(anyInt());
            doNothing().when(desk).rivalFinished(any(), anyInt());
        }
    }

    @Test
    void restaurantsFinishingInTheSameInstantShareThePlaceWhateverTheirIndex() throws Exception {
        var a = new Kitchen("A");
        var b = new Kitchen("B");
        var c = new Kitchen("C");
        var all = java.util.List.of(a.restaurant, b.restaurant, c.restaurant);
        CraftingFeastSession.advanceRace(race, all, true, true);
        verify(a.desk).opened();
        b.cooked = c.cooked = true;
        CraftingFeastSession.advanceRace(race, all, false, true);
        verify(b.desk).finish(1);
        verify(c.desk).finish(1);
        verify(a.desk).rivalFinished("B", 1);
        verify(b.desk, never()).rivalFinished(any(), anyInt());
        b.cooked = c.cooked = false;
        a.cooked = true;
        CraftingFeastSession.advanceRace(race, all, false, true);
        verify(a.desk).finish(3);
    }

    @Test
    void anOrderCompletedInTheDeadlineSecondStillCounts() throws Exception {
        var a = new Kitchen("A");
        var all = java.util.List.of(a.restaurant, new Kitchen("B").restaurant);
        CraftingFeastSession.advanceRace(race, all, true, true);
        for (int i = 0; i < 59; i++) CraftingFeastSession.advanceRace(race, all, true, true);
        assertEquals(1, race.countdown());
        a.cooked = true;
        CraftingFeastSession.advanceRace(race, all, true, true);
        var order = inOrder(a.desk);
        order.verify(a.desk).finish(1);
        order.verify(a.desk).expired();
        assertNull(race.order());
    }

    @Test
    void theBoardShowsTheOpenBonusThenTheOwnPlaceButNeverTheDish() throws Exception {
        var kitchen = new Kitchen("A");
        int width = FeastRestaurant.boardWidth();
        race.tick(true);
        String open = kitchen.desk.boardText();
        assertTrue(open.contains(FeastKitchen.text("delivery-prize", 1, 100)), open);
        race.finish(java.util.List.of("other"));
        assertTrue(kitchen.desk.boardText().contains(FeastKitchen.text("delivery-prize", 2, 83)));
        race.finish(java.util.List.of(kitchen.restaurant));
        String done = kitchen.desk.boardText();
        assertTrue(done.contains(FeastKitchen.text("delivery-place", 2)), done);
        assertTrue(done.contains(FeastKitchen.text("delivery-finished", 2)), done);
        assertFalse(done.contains("秘密菜品"));
        for (String text : java.util.List.of(open, done))
            for (String row : text.lines().limit(2).toList())
                assertEquals(width, FeastBoardText.width(row), row);
        assertTrue(LegacyText.plainText(open).contains("W1"));
        assertEquals(3, open.lines().count());
    }

    @Test
    void closingTwiceIsSafe() throws Exception {
        var desk = allocate(FeastDeliveryDesk.class);
        desk.close();
        desk.close();
        assertFalse(desk.ready());
    }
}
