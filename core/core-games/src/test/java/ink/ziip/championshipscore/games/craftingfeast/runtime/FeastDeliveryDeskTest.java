package ink.ziip.championshipscore.games.craftingfeast.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastDelivery;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;
import ink.ziip.championshipscore.games.craftingfeast.presentation.FeastBoardText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.HashMap;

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

    @Test
    void boardHidesContentsAndOnlyTimesAnActiveRider() throws Exception {
        var desk = allocate(FeastDeliveryDesk.class);
        var delivery = new FeastDelivery(new FeastDelivery.Timing(1, 10, 1, 2, 5, 1), 2);
        set(desk, "delivery", delivery);
        set(desk, "inventories", new HashMap<>());
        int width = FeastRestaurant.boardWidth();
        String idle =
                FeastBoardText.row(FeastKitchen.text("delivery-header"), "", width)
                        + "\n"
                        + FeastKitchen.text("delivery-none");
        assertEquals(idle, desk.boardText());
        var request = new FeastRequest("secret", "秘密菜品", Material.BREAD, 7, 100);
        delivery.tick(i -> request);
        assertTrue(desk.boardText().contains(FeastKitchen.text("delivery-eta", 10)));
        // The ticket is flush left and the time until the rider leaves (10 + 5) flush right.
        String ticket = LegacyText.plainText(desk.boardText().lines().toList().get(1));
        assertTrue(ticket.startsWith("W1"), ticket);
        assertTrue(ticket.endsWith("15s"), ticket);
        for (String row : desk.boardText().lines().toList())
            assertEquals(width, FeastBoardText.width(row), row);
        assertFalse(desk.boardText().contains("秘密菜品"));
        assertFalse(desk.boardText().contains("×7"));
        for (int i = 0; i < 10; i++) delivery.tick(n -> request);
        assertTrue(desk.boardText().contains(FeastKitchen.text("delivery-waiting")));
        delivery.pickUp();
        assertEquals(idle, desk.boardText());
        delivery.tick(i -> request);
        assertTrue(desk.boardText().contains("W3"));
        for (int i = 0; i < 15; i++) delivery.tick(n -> request);
        assertEquals(idle, desk.boardText());
    }

    @Test
    void closingBellSettlementDrainsActiveBatchIdempotentlyAndUnsafeCloseIsNullSafe()
            throws Exception {
        var desk = allocate(FeastDeliveryDesk.class);
        var restaurant = allocate(FeastRestaurant.class);
        var delivery = new FeastDelivery(new FeastDelivery.Timing(1, 10, 1, 2, 5, 1), 2);
        set(desk, "restaurant", restaurant);
        set(desk, "delivery", delivery);
        set(desk, "inventories", new HashMap<>());
        var request = new FeastRequest("bread", "面包", Material.BREAD, 1, 100);
        delivery.tick(i -> request);
        assertEquals(FeastDelivery.Phase.DISPATCHED, delivery.phase());

        // First closing-bell settlement drains the batch even if shelves were empty.
        desk.settleAtClosingBell();
        assertEquals(FeastDelivery.Phase.IDLE, delivery.phase());
        assertEquals(0, desk.delivered);
        assertEquals(0, desk.lost);

        // Repeated closing-bell calls and post-close calls are strict no-ops.
        desk.settleAtClosingBell();
        desk.close();
        desk.close();
        desk.settleAtClosingBell();
        assertEquals(0, desk.delivered);
    }

    @Test
    void aBatchFilledInTheLastSecondIsPaidInFull() throws Exception {
        var restaurant = mock(FeastRestaurant.class);
        var config = mock(CraftingFeastConfig.class);
        when(config.getDeliveryBonusPercent()).thenReturn(25);
        var desk = spy(allocate(FeastDeliveryDesk.class));
        var delivery = new FeastDelivery(new FeastDelivery.Timing(1, 10, 1, 1, 5, 20), 1);
        set(desk, "restaurant", restaurant);
        set(desk, "config", config);
        set(desk, "delivery", delivery);
        set(desk, "inventories", new HashMap<>());
        set(desk, "slots", java.util.List.of());
        var request = new FeastRequest("bread", "Bread", Material.BREAD, 1, 100);
        for (int i = 0; i < 15; i++) delivery.tick(n -> request);
        assertTrue(desk.waiting());
        assertEquals(1, delivery.countdown());

        doReturn(true).when(desk).filled(any());
        desk.tick(true, true);
        verify(restaurant).award(125);
        assertEquals(1, desk.delivered);
        assertEquals(0, desk.lost);
        assertEquals(20, delivery.countdown());
    }
}
