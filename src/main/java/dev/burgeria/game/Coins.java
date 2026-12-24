package dev.burgeria.game;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;

import java.util.HashMap;
import java.util.Map;

/** Burgeria money: ore coins whose tiers and values come from settings.json "coins". */
public final class Coins {
    private Coins() {}

    /** Gives an amount as the fewest coins. */
    public static void pay(BurgeriaData data, long amount, Ref<EntityStore> player, ComponentAccessor<EntityStore> accessor) {
        for (BurgeriaData.Coin coin : data.settings().coins) {
            if (amount < coin.value()) continue;
            long n = amount / coin.value();
            amount %= coin.value();
            while (n > 0) {
                int stack = (int) Math.min(n, 100);
                Player.giveItem(new ItemStack(coin.item(), stack), player, accessor);
                n -= stack;
            }
        }
    }

    private static Map<String, Integer> values(BurgeriaData data) {
        Map<String, Integer> v = new HashMap<>();
        for (BurgeriaData.Coin c : data.settings().coins) v.put(c.item(), c.value());
        return v;
    }

    /** Total coin value the player carries. */
    public static long count(BurgeriaData data, Ref<EntityStore> player, ComponentAccessor<EntityStore> accessor) {
        Map<String, Integer> values = values(data);
        long total = 0;
        for (ComponentType<EntityStore, ? extends InventoryComponent> type : InventoryComponent.HOTBAR_FIRST) {
            InventoryComponent inv = accessor.getComponent(player, type);
            ItemContainer c = inv == null ? null : inv.getInventory();
            if (c == null) continue;
            for (short slot = 0; slot < c.getCapacity(); slot++) {
                ItemStack st = c.getItemStack(slot);
                if (st == null || st.isEmpty()) continue;
                Integer v = values.get(st.getItemId());
                if (v != null) total += (long) v * st.getQuantity();
            }
        }
        return total;
    }

    /**
     * Takes an amount: removes coins, cheapest first, until it is covered, then gives the change back as the
     * fewest coins. False (and nothing taken) when the player carries too little.
     */
    public static boolean take(BurgeriaData data, long amount, Ref<EntityStore> player, ComponentAccessor<EntityStore> accessor) {
        if (amount <= 0) return true;
        if (count(data, player, accessor) < amount) return false;
        long taken = 0;
        // settings coins are sorted most valuable first: walk them backwards
        var coins = data.settings().coins;
        for (int i = coins.size() - 1; i >= 0 && taken < amount; i--) {
            BurgeriaData.Coin coin = coins.get(i);
            for (ComponentType<EntityStore, ? extends InventoryComponent> type : InventoryComponent.HOTBAR_FIRST) {
                if (taken >= amount) break;
                InventoryComponent inv = accessor.getComponent(player, type);
                ItemContainer c = inv == null ? null : inv.getInventory();
                if (c == null) continue;
                boolean dirty = false;
                for (short slot = 0; slot < c.getCapacity() && taken < amount; slot++) {
                    ItemStack st = c.getItemStack(slot);
                    if (st == null || st.isEmpty() || !coin.item().equals(st.getItemId())) continue;
                    long need = (amount - taken + coin.value() - 1) / coin.value();
                    int n = (int) Math.min(need, st.getQuantity());
                    c.removeItemStackFromSlot(slot, n);
                    taken += (long) n * coin.value();
                    dirty = true;
                }
                if (dirty) inv.markDirty();
            }
        }
        if (taken > amount) pay(data, taken - amount, player, accessor);
        return taken >= amount;
    }

    /** How many of one item the player carries. */
    public static int countItem(String item, Ref<EntityStore> player, ComponentAccessor<EntityStore> accessor) {
        int n = 0;
        for (ComponentType<EntityStore, ? extends InventoryComponent> type : InventoryComponent.HOTBAR_FIRST) {
            InventoryComponent inv = accessor.getComponent(player, type);
            ItemContainer c = inv == null ? null : inv.getInventory();
            if (c == null) continue;
            for (short slot = 0; slot < c.getCapacity(); slot++) {
                ItemStack st = c.getItemStack(slot);
                if (st != null && !st.isEmpty() && item.equals(st.getItemId())) n += st.getQuantity();
            }
        }
        return n;
    }

    public static String format(long amount) {
        return amount + " coins";
    }
}
