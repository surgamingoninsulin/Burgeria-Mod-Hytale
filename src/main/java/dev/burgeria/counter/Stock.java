package dev.burgeria.counter;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Reads and takes ingredients from a player's inventory sections (hotbar first, then storage, backpack). */
public final class Stock {
    private Stock() {}

    /** How many of each of the given item ids the player carries (only ids with at least one). */
    public static Map<String, Integer> count(Ref<EntityStore> player, ComponentAccessor<EntityStore> accessor, Set<String> items) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (ComponentType<EntityStore, ? extends InventoryComponent> type : InventoryComponent.HOTBAR_FIRST) {
            InventoryComponent inv = accessor.getComponent(player, type);
            ItemContainer c = inv == null ? null : inv.getInventory();
            if (c == null) continue;
            for (short slot = 0; slot < c.getCapacity(); slot++) {
                ItemStack st = c.getItemStack(slot);
                if (st == null || st.isEmpty() || !items.contains(st.getItemId())) continue;
                out.merge(st.getItemId(), st.getQuantity(), Integer::sum);
            }
        }
        return out;
    }

    /** Removes up to n of the item (hotbar first); returns how many were taken. */
    public static int take(Ref<EntityStore> player, ComponentAccessor<EntityStore> accessor, String item, int n) {
        int taken = 0;
        for (ComponentType<EntityStore, ? extends InventoryComponent> type : InventoryComponent.HOTBAR_FIRST) {
            InventoryComponent inv = accessor.getComponent(player, type);
            ItemContainer c = inv == null ? null : inv.getInventory();
            if (c == null) continue;
            for (short slot = 0; slot < c.getCapacity() && taken < n; slot++) {
                ItemStack st = c.getItemStack(slot);
                if (st == null || st.isEmpty() || !item.equals(st.getItemId())) continue;
                int k = Math.min(n - taken, st.getQuantity());
                c.removeItemStackFromSlot(slot, k);
                taken += k;
                inv.markDirty();
            }
            if (taken >= n) break;
        }
        return taken;
    }

    /** Removes one of the item; false when the player has none. */
    public static boolean take(Ref<EntityStore> player, ComponentAccessor<EntityStore> accessor, String item) {
        for (ComponentType<EntityStore, ? extends InventoryComponent> type : InventoryComponent.HOTBAR_FIRST) {
            InventoryComponent inv = accessor.getComponent(player, type);
            ItemContainer c = inv == null ? null : inv.getInventory();
            if (c == null) continue;
            for (short slot = 0; slot < c.getCapacity(); slot++) {
                ItemStack st = c.getItemStack(slot);
                if (st != null && !st.isEmpty() && item.equals(st.getItemId())) {
                    c.removeItemStackFromSlot(slot, 1);
                    inv.markDirty();
                    return true;
                }
            }
        }
        return false;
    }
}
