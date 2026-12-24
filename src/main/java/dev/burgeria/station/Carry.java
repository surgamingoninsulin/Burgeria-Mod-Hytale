package dev.burgeria.station;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0.8.3: an order carried in both hands, from the Prep Station (Spatula) to a Pickup Counter, or into the Bin. While a
 * player carries one, the Burgeria stations and the order counter refuse everything else. The order floats in front of
 * the player (the burger's layers, like on the prep station). Not saved: leaving the server drops it.
 */
public final class Carry {

    private Carry() {}

    public record Order(List<String> burger, String world) {}

    public static final String BUSY = "You are carrying an order in both hands: put it on a Pickup Counter, or throw it in the Bin.";

    private static final Map<UUID, Order> CARRIED = new ConcurrentHashMap<>();
    private static final Map<UUID, ItemDisplay> SHOWN = new ConcurrentHashMap<>();

    public static boolean carrying(UUID player) {
        return player != null && CARRIED.containsKey(player);
    }

    public static Order of(UUID player) {
        return player == null ? null : CARRIED.get(player);
    }

    public static void start(UUID player, String world, List<String> burger) {
        CARRIED.put(player, new Order(List.copyOf(burger), world));
    }

    /** Takes the order out of the player's hands (placed or thrown away); null when they carried none. */
    public static Order drop(UUID player) {
        return player == null ? null : CARRIED.remove(player);
    }

    static final String TRAY = "Burgeria_Tray";
    /** 0.8.5: the tray the player holds in their hand while carrying an order (instead of one floating in front). */
    public static final String HELD = "Burgeria_Order_Tray";
    /** Players who were handed the tray for their current order (so a tray they put away isn't handed again). */
    private static final java.util.Set<UUID> GIVEN = ConcurrentHashMap.newKeySet();

    /** Puts the tray in the active hotbar slot (or the first free one, then selects it). False: no free slot. */
    private static boolean giveTray(Ref<EntityStore> ref, Store<EntityStore> store) {
        try {
            var type = com.hypixel.hytale.server.core.inventory.InventoryComponent.HOTBAR_FIRST[0];
            var inv = store.getComponent(ref, type);
            var c = inv == null ? null : inv.getInventory();
            if (c == null) return false;
            int hotbar = com.hypixel.hytale.server.core.inventory.InventoryComponent.HOTBAR_SECTION_ID;
            byte active = com.hypixel.hytale.server.core.inventory.Inventory.getActiveSlot(ref, hotbar, store);
            short slot = -1;
            if (active >= 0 && active < c.getCapacity() && empty(c.getItemStack(active))) slot = active;
            for (short i = 0; slot < 0 && i < c.getCapacity(); i++) if (empty(c.getItemStack(i))) slot = i;
            if (slot < 0) return false;
            c.setItemStackForSlot(slot, new com.hypixel.hytale.server.core.inventory.ItemStack(HELD, 1));
            inv.markDirty();
            if (slot != active) com.hypixel.hytale.server.core.inventory.Inventory.setActiveSlot(ref, hotbar, (byte) slot, store);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean empty(com.hypixel.hytale.server.core.inventory.ItemStack st) {
        return st == null || st.isEmpty();
    }

    /** True when the tray is the item in the player's hand right now. */
    private static boolean holdingTray(Ref<EntityStore> ref, Store<EntityStore> store) {
        try {
            var inv = store.getComponent(ref, com.hypixel.hytale.server.core.inventory.InventoryComponent.HOTBAR_FIRST[0]);
            var c = inv == null ? null : inv.getInventory();
            byte active = com.hypixel.hytale.server.core.inventory.Inventory.getActiveSlot(ref,
                    com.hypixel.hytale.server.core.inventory.InventoryComponent.HOTBAR_SECTION_ID, store);
            if (c == null || active < 0 || active >= c.getCapacity()) return false;
            var st = c.getItemStack(active);
            return st != null && !st.isEmpty() && HELD.equals(st.getItemId());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** World thread, every tick: draws each carried order in front of its player; clears the dropped ones. */
    public static void tick(World world, Store<EntityStore> store, BurgeriaData.Stations st) {
        String name = world.getName();
        for (Map.Entry<UUID, ItemDisplay> e : SHOWN.entrySet()) {
            Order o = CARRIED.get(e.getKey());
            if (o == null || !o.world().equals(name)) {
                e.getValue().clear(store);
                SHOWN.remove(e.getKey());
            }
        }
        // 0.8.5: the order was put down / thrown away: take the tray out of their hands again
        for (PlayerRef p : world.getPlayerRefs()) {
            if (!GIVEN.contains(p.getUuid()) || CARRIED.containsKey(p.getUuid())) continue;
            Ref<EntityStore> ref = p.getReference();
            if (ref != null && ref.isValid()) dev.burgeria.counter.Stock.take(ref, store, HELD, 64);
            GIVEN.remove(p.getUuid());
        }
        if (CARRIED.isEmpty()) return;
        for (PlayerRef p : world.getPlayerRefs()) {
            Order o = CARRIED.get(p.getUuid());
            if (o == null || !o.world().equals(name)) continue;
            Ref<EntityStore> ref = p.getReference();
            if (ref == null || !ref.isValid()) continue;
            if (!GIVEN.contains(p.getUuid()) && giveTray(ref, store)) GIVEN.add(p.getUuid());
            if (holdingTray(ref, store)) {   // held in the hand: nothing floats in front of them
                ItemDisplay shown = SHOWN.remove(p.getUuid());
                if (shown != null) shown.clear(store);
                continue;
            }
            TransformComponent tf = store.getComponent(ref, TransformComponent.getComponentType());
            if (tf == null) continue;
            Vector3d pos = tf.getPosition();
            float yaw = tf.getRotation().yaw();
            // Hytale heading: yaw = atan2(-dx, -dz), so forward is (-sin, -cos)
            double fx = -Math.sin(yaw), fz = -Math.cos(yaw);
            // 0.8.4: a Burgeria tray held in both hands at belly height, the burger small on it
            double x = pos.x + fx * 0.5, z = pos.z + fz * 0.5, h = pos.y + 0.85;
            List<ItemDisplay.Placed> want = new ArrayList<>();
            want.add(new ItemDisplay.Placed(TRAY, x, h, z, yaw, 1f));
            h += 1.2 / 32;
            for (int i = 0; i < o.burger().size(); i++) {
                String item = StationManager.underLayer(o.burger().get(i), i < o.burger().size() - 1);
                float sc = st.fit(item, 0.24);
                want.add(new ItemDisplay.Placed(item, x, h + st.layerLift(item) * sc, z, yaw, sc));
                h += st.layerHeight(item) * st.layerHeightScale * sc + StationManager.LAYER_GAP / 32;
            }
            SHOWN.computeIfAbsent(p.getUuid(), k -> new ItemDisplay()).sync(store, want);
        }
    }

    /** Plugin shutdown: remove every shown order. */
    public static void clearAll(Store<EntityStore> store) {
        for (ItemDisplay d : SHOWN.values()) d.clear(store);
        SHOWN.clear();
    }
}
