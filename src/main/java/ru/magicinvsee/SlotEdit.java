package ru.magicinvsee;

import java.util.Objects;
import org.bukkit.inventory.ItemStack;

// Never transfer an item from the preview itself.
record SlotEdit(ItemStack slot, ItemStack cursor) {
    static int playerSlot(int raw) {
        if (raw < 0 || raw > 40) throw new IllegalArgumentException("Invalid inventory slot");
        if (raw < 27) return raw + 9;
        if (raw < 36) return raw - 27;
        return raw == 40 ? 40 : 75 - raw;
    }

    static ItemStack copy(ItemStack stack) {
        return stack == null || stack.isEmpty() ? null : stack.clone();
    }

    static SlotEdit plan(ItemStack preview, ItemStack live, ItemStack held, boolean right, int capacity) {
        ItemStack slot = copy(live);
        if (!Objects.equals(copy(preview), slot)) return null;
        ItemStack cursor = copy(held);
        if (cursor == null) {
            if (slot == null) return new SlotEdit(null, null);
            int take = right ? (slot.getAmount() + 1) / 2 : slot.getAmount();
            if (slot.getAmount() - take > Math.min(capacity, slot.getMaxStackSize())) return null;
            return new SlotEdit(amount(slot, slot.getAmount() - take), amount(slot, take));
        }
        int limit = Math.min(capacity, cursor.getMaxStackSize());
        if (slot != null && !slot.isSimilar(cursor)) {
            return cursor.getAmount() <= limit ? new SlotEdit(cursor, slot) : null;
        }
        int count = slot == null ? 0 : slot.getAmount();
        if (count >= limit) return null;
        int move = Math.min(right ? 1 : cursor.getAmount(), limit - count);
        return new SlotEdit(amount(cursor, count + move), amount(cursor, cursor.getAmount() - move));
    }

    private static ItemStack amount(ItemStack item, int count) {
        if (count == 0) return null;
        ItemStack result = item.clone();
        result.setAmount(count);
        return result;
    }
}
