package dev.burgeria.station;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.NonSerialized;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.modules.entity.DespawnComponent;
import com.hypixel.hytale.server.core.modules.physics.component.PhysicsValues;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.component.EntityScaleComponent;
import com.hypixel.hytale.server.core.modules.entity.component.Intangible;
import com.hypixel.hytale.server.core.modules.entity.component.PropComponent;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.modules.entity.item.PreventItemMerging;
import com.hypixel.hytale.server.core.modules.entity.item.PreventPickup;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/**
 * Items lying on a station, shown in the world as still props (like Minecraft's Some Assembly Required and Farmer's
 * Delight draw them): dropped-item models with the spin/bob animation turned off, frozen, can't be picked up, never
 * saved. Rebuilt whenever what should be shown changes.
 */
public final class ItemDisplay {

    /** One item at a world position (the bottom of its model), turned by yaw (radians), scaled. */
    public record Placed(String item, double x, double y, double z, float yaw, float scale, String label) {
        public Placed(String item, double x, double y, double z, float yaw, float scale) {
            this(item, x, y, z, yaw, scale, null);
        }

        /** The same prop with a floating label (e.g. "x12" on a pile), or none for null. */
        /** The same, drawn with no yaw (for props whose model is already turned like their block). */
        public Placed unturned() {
            return new Placed(item, x, y, z, 0f, scale, label);
        }

        public Placed withLabel(String text) {
            return new Placed(item, x, y, z, yaw, scale, text);
        }
    }

    private final List<Ref<EntityStore>> refs = new ArrayList<>();
    private List<Placed> shown = List.of();

    /**
     * Call every tick; cheap when nothing changed. Only what differs is respawned: adding a layer to a burger adds one
     * prop on top and leaves the layers below alone (no flicker, no reshuffling).
     */
    public void sync(Store<EntityStore> store, List<Placed> want) {
        if (moveOnly(store, want)) return;
        int keep = 0;
        while (keep < shown.size() && keep < want.size() && keep < refs.size()
                && shown.get(keep).equals(want.get(keep)) && refs.get(keep).isValid()) keep++;
        if (keep == want.size() && keep == shown.size() && keep == refs.size()) return;
        // drop everything from the first difference up
        for (int i = refs.size() - 1; i >= keep; i--) {
            Ref<EntityStore> r = refs.remove(i);
            if (r.isValid()) store.removeEntity(r, RemoveReason.REMOVE);
        }
        List<Placed> now = new ArrayList<>(shown.subList(0, keep));
        for (int i = keep; i < want.size(); i++) {
            Placed p = want.get(i);
            try {
                Ref<EntityStore> ref = store.addEntity(prop(store, p), AddReason.SPAWN);
                if (ref == null) break;
                refs.add(ref);
                now.add(p);
            } catch (RuntimeException e) {
                if (!warned) { // an item that can't be shown: stop here (logged once)
                    warned = true;
                    com.hypixel.hytale.logger.HytaleLogger.getLogger().atWarning().withCause(e)
                            .log("Burgeria: can't show %s on a station", p.item());
                }
                break;
            }
        }
        shown = now.size() == want.size() ? List.copyOf(want) : List.copyOf(now);
    }

    /**
     * Same props in the same order, only some moved or turned (the Deep Fryer's baskets going down into the oil, the
     * Mechanical Arm's boom): slide or turn them there instead of respawning, so the movement is smooth. False when anything else changed.
     */
    private boolean moveOnly(Store<EntityStore> store, List<Placed> want) {
        if (want.size() != shown.size() || want.size() != refs.size() || want.equals(shown)) return false;
        for (int i = 0; i < want.size(); i++) {
            Placed a = shown.get(i), b = want.get(i);
            if (!a.item().equals(b.item()) || a.scale() != b.scale()
                    || !java.util.Objects.equals(a.label(), b.label()) || !refs.get(i).isValid()) return false;
        }
        for (int i = 0; i < want.size(); i++) {
            Placed a = shown.get(i), b = want.get(i);
            if (a.x() == b.x() && a.y() == b.y() && a.z() == b.z() && a.yaw() == b.yaw()) continue;
            com.hypixel.hytale.server.core.modules.entity.component.TransformComponent tf = store.getComponent(refs.get(i),
                    com.hypixel.hytale.server.core.modules.entity.component.TransformComponent.getComponentType());
            if (tf == null) return false;
            if (a.x() != b.x() || a.y() != b.y() || a.z() != b.z()) tf.teleportPosition(new Vector3d(b.x(), b.y(), b.z()));
            // turned in place (the Mechanical Arm's boom swinging round), no respawn
            if (a.yaw() != b.yaw()) tf.teleportRotation(new Rotation3f(0f, b.yaw(), 0f));
        }
        shown = List.copyOf(want);
        return true;
    }

    private static boolean warned;

    private static final java.util.Map<String, String> SHOW = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The item drawn for this item: its display copy Burgeria_Show_<id> (tools/generate_assets.py), scaled to fit a
     * station, because item drops ignore EntityScaleComponent; the item itself when it has none.
     */
    static String showId(String item) {
        return SHOW.computeIfAbsent(item, i -> {
            String show = "Burgeria_Show_" + i;
            return com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset(show) != null ? show : i;
        });
    }

    private static Holder<EntityStore> prop(Store<EntityStore> store, Placed p) {
        ItemStack stack = new ItemStack(showId(p.item()), 1);
        stack.setOverrideDroppedItemAnimation(true); // no spinning / bobbing
        Holder<EntityStore> h = ItemComponent.generateItemDrop(store, stack, new Vector3d(p.x(), p.y(), p.z()),
                new Rotation3f(0f, p.yaw(), 0f), 0f, 0f, 0f);
        if (h == null) throw new IllegalStateException("no drop for " + p.item());
        ItemComponent item = h.getComponent(ItemComponent.getComponentType());
        if (item != null) {
            item.setMergeRadius(0f);
            item.setPickupDelay(Float.MAX_VALUE);
        }
        h.putComponent(EntityScaleComponent.getComponentType(), new EntityScaleComponent(p.scale()));
        if (p.label() != null && !p.label().isEmpty()) {
            h.putComponent(com.hypixel.hytale.server.core.entity.nameplate.Nameplate.getComponentType(),
                    new com.hypixel.hytale.server.core.entity.nameplate.Nameplate(p.label()));
        }
        h.putComponent(PreventPickup.getComponentType(), PreventPickup.INSTANCE);
        h.putComponent(PreventItemMerging.getComponentType(), PreventItemMerging.INSTANCE);
        h.tryRemoveComponent(DespawnComponent.getComponentType()); // a dropped item vanishes after a while; a prop must not
        // no item physics: ItemPrePhysicsSystem / ItemPhysicsSystem need Velocity (+ PhysicsValues) and push an item that
        // lies inside a block's hitbox (food in the grill pan, the pot) out of the block, next to it
        h.tryRemoveComponent(Velocity.getComponentType());
        h.tryRemoveComponent(PhysicsValues.getComponentType());
        h.putComponent(PropComponent.getComponentType(), PropComponent.get());
        h.putComponent(Frozen.getComponentType(), Frozen.get());
        h.putComponent(Intangible.getComponentType(), Intangible.INSTANCE);
        h.putComponent(EntityStore.REGISTRY.getNonSerializedComponentType(), NonSerialized.get());
        return h;
    }

    public void clear(Store<EntityStore> store) {
        for (Ref<EntityStore> r : refs) if (r.isValid()) store.removeEntity(r, RemoveReason.REMOVE);
        refs.clear();
        shown = List.of();
    }
}
