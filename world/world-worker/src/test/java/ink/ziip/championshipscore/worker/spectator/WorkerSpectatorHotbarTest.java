package ink.ziip.championshipscore.worker.spectator;

import static ink.ziip.championshipscore.worker.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;

class WorkerSpectatorHotbarTest {
    private final WorkerSpectatorHotbar hotbar = new WorkerSpectatorHotbar();
    private final ItemStack[] contents = new ItemStack[41];
    private final Set<Integer> reserved = Set.of(0, 4, 8);
    private final PlayerInventory inventory =
            proxy(
                    PlayerInventory.class,
                    (player, method, args) ->
                            switch (method.getName()) {
                                case "getItem" -> contents[(int) args[0]];
                                case "getSize" -> contents.length;
                                case "getStorageContents" -> Arrays.copyOf(contents, 36);
                                case "setItem" -> {
                                    contents[(int) args[0]] = (ItemStack) args[1];
                                    yield null;
                                }
                                default -> throw new AssertionError(method.getName());
                            });

    // The live server provides the registry. The overlay needs only item identity and cloning.
    private static final class Stack extends ItemStack {
        private final int id;

        Stack(int id) {
            this.id = id;
        }

        @Override
        public ItemStack clone() {
            return new Stack(id);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Stack item && id == item.id;
        }

        @Override
        public int hashCode() {
            return id;
        }
    }

    private boolean control(ItemStack item) {
        return item instanceof Stack stack && stack.id < 0;
    }

    private void refresh() {
        for (int slot : reserved)
            hotbar.put(inventory, slot, new Stack(-1 - slot), reserved, this::control);
    }

    @Test
    void itemsRemainInStorageAndReturnToTheirOwnSlotsAcrossRefreshes() {
        for (int slot : new int[] {0, 4, 8, 16, 36, 40}) contents[slot] = new Stack(slot);
        var before = contents.clone();
        refresh();
        refresh();
        for (int slot : reserved) {
            assertTrue(control(contents[slot]));
            assertEquals(1, Arrays.stream(contents).filter(new Stack(slot)::equals).count());
        }
        assertSame(before[16], contents[16]);
        hotbar.clear(inventory, this::control);
        assertArrayEquals(before, contents);
        hotbar.clear(inventory, this::control);
        assertArrayEquals(before, contents);
    }

    @Test
    void fullInventoryDoesNotLoseItemsOrBorrowArmorAndOffhandSlots() {
        for (int i = 0; i < 36; i++) contents[i] = new Stack(i);
        var before = contents.clone();
        refresh();
        assertArrayEquals(before, contents);
        hotbar.clear(inventory, this::control);
        assertArrayEquals(before, contents);
    }

    @Test
    void displacedItemsNeverOccupyAnotherControlSlot() {
        for (int i = 0; i < 36; i++) contents[i] = new Stack(i);
        contents[4] = null;
        refresh();
        assertEquals(new Stack(0), contents[0]);
        assertTrue(control(contents[4]));
        assertEquals(new Stack(8), contents[8]);
        hotbar.clear(inventory, this::control);
        assertNull(contents[4]);
    }

    @Test
    void cleanupDoesNotRecreateMovedItemsOrOverwriteANewerSlotOwner() {
        contents[4] = new Stack(4);
        refresh();
        var replacement = new Stack(123);
        contents[4] = replacement;
        refresh();
        hotbar.clear(inventory, this::control);
        assertSame(replacement, contents[4]);
        assertEquals(new Stack(4), contents[35]);
        contents[4] = new Stack(5);
        refresh();
        contents[34] = new Stack(321);
        hotbar.clear(inventory, this::control);
        assertNull(contents[4]);
        assertEquals(new Stack(321), contents[34]);
        assertEquals(new Stack(4), contents[35]);
    }
}
