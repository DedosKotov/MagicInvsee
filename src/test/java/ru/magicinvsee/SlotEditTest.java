package ru.magicinvsee;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class SlotEditTest {
    @Test
    void mapsEveryDisplayedSlotToPlayerInventory() {
        for (int raw = 0; raw < 27; raw++) assertEquals(raw + 9, SlotEdit.playerSlot(raw));
        for (int raw = 27; raw < 36; raw++) assertEquals(raw - 27, SlotEdit.playerSlot(raw));
        assertEquals(39, SlotEdit.playerSlot(36)); // helmet
        assertEquals(38, SlotEdit.playerSlot(37)); // chestplate
        assertEquals(37, SlotEdit.playerSlot(38)); // leggings
        assertEquals(36, SlotEdit.playerSlot(39)); // boots
        assertEquals(40, SlotEdit.playerSlot(40)); // offhand
    }

    @Test
    void rejectsControlAndOutOfRangeSlots() {
        assertThrows(IllegalArgumentException.class, () -> SlotEdit.playerSlot(-1));
        assertThrows(IllegalArgumentException.class, () -> SlotEdit.playerSlot(41));
    }

    @Test
    void refusesToEditWhenPreviewIsStale() {
        assertNull(SlotEdit.plan(stack(Material.STONE, 4), stack(Material.STONE, 3), null, false, 64));
        assertNull(SlotEdit.plan(stack(Material.STONE, 4), stack(Material.DIRT, 4), null, false, 64));
        assertNull(SlotEdit.plan(stack(Material.STONE, 4), null, null, false, 64));
    }

    @Test
    void leftClickTakesWholeStackAndKeepsInputsUnchanged() {
        ItemStack preview = stack(Material.STONE, 12);
        ItemStack live = stack(Material.STONE, 12);
        SlotEdit edit = SlotEdit.plan(preview, live, null, false, 64);

        assertNull(edit.slot());
        assertStack(Material.STONE, 12, edit.cursor());
        assertStack(Material.STONE, 12, preview);
        assertStack(Material.STONE, 12, live);
    }

    @Test
    void rightClickTakesRoundedUpHalf() {
        SlotEdit odd = SlotEdit.plan(stack(Material.STONE, 5), stack(Material.STONE, 5), null, true, 64);
        assertStack(Material.STONE, 2, odd.slot());
        assertStack(Material.STONE, 3, odd.cursor());

        SlotEdit even = SlotEdit.plan(stack(Material.STONE, 6), stack(Material.STONE, 6), null, true, 64);
        assertStack(Material.STONE, 3, even.slot());
        assertStack(Material.STONE, 3, even.cursor());
    }

    @Test
    void leftClickStacksUpToCapacityAndReturnsRemainder() {
        SlotEdit edit = SlotEdit.plan(stack(Material.STONE, 60), stack(Material.STONE, 60), stack(Material.STONE, 10), false, 64);
        assertStack(Material.STONE, 64, edit.slot());
        assertStack(Material.STONE, 6, edit.cursor());
    }

    @Test
    void rightClickPlacesOneAndDifferentItemSwaps() {
        SlotEdit placeOne = SlotEdit.plan(null, null, stack(Material.STONE, 7), true, 64);
        assertStack(Material.STONE, 1, placeOne.slot());
        assertStack(Material.STONE, 6, placeOne.cursor());

        SlotEdit swap = SlotEdit.plan(stack(Material.DIRT, 2), stack(Material.DIRT, 2), stack(Material.STONE, 5), false, 64);
        assertStack(Material.STONE, 5, swap.slot());
        assertStack(Material.DIRT, 2, swap.cursor());
    }

    @Test
    void placesHeldStackIntoEmptySlot() {
        SlotEdit edit = SlotEdit.plan(null, null, stack(Material.STONE, 7), false, 64);
        assertStack(Material.STONE, 7, edit.slot());
        assertNull(edit.cursor());
    }

    @Test
    void respectsReducedContainerCapacity() {
        SlotEdit edit = SlotEdit.plan(null, null, stack(Material.STONE, 12), false, 8);
        assertStack(Material.STONE, 8, edit.slot());
        assertStack(Material.STONE, 4, edit.cursor());
        ItemStack dirt = stack(Material.DIRT, 2);
        assertNull(SlotEdit.plan(dirt, dirt, stack(Material.STONE, 12), false, 8));
        assertNull(SlotEdit.plan(null, dirt, stack(Material.STONE, 1), false, 8));
    }

    private static ItemStack stack(Material material, int amount) {
        return new TestStack(material, amount);
    }

    // Standalone API tests have no server registry or CraftItemStack factory.
    private static final class TestStack extends ItemStack {
        private final Material type;
        private int count;

        TestStack(Material type, int count) {
            this.type = type;
            this.count = count;
        }

        @Override public Material getType() { return type; }
        @Override public int getAmount() { return count; }
        @Override public void setAmount(int amount) { count = amount; }
        @Override public boolean isEmpty() { return count <= 0; }
        @Override public int getMaxStackSize() { return 64; }
        @Override public ItemStack clone() { return new TestStack(type, count); }
        @Override public boolean isSimilar(ItemStack other) { return other != null && type == other.getType(); }
        @Override public boolean equals(Object other) {
            return other instanceof TestStack stack && isSimilar(stack) && count == stack.count;
        }
        @Override public int hashCode() { return 31 * type.hashCode() + count; }
    }

    private static void assertStack(Material material, int amount, ItemStack actual) {
        assertNotNull(actual);
        assertEquals(material, actual.getType());
        assertEquals(amount, actual.getAmount());
    }
}
