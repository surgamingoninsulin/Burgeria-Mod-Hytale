package dev.burgeria.station;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.function.Consumer;

/**
 * Borrows a CommandBuffer from the entity store (24-12-2026).
 *
 * Store.forEachChunk(ref, query, ..) does NOT mean "the chunk of this entity": the ref names a parent store group, which
 * is 0 for players and NPCs, so the callback never ran (toilet: "could not sit down ... null"; customers never sat).
 * forEachChunk(query, ..) runs once per archetype chunk with the store's buffer; we run the action on the first one only.
 * Call on the world thread, outside a system tick or interaction (defer with world.execute).
 */
public final class Ecs {
    private Ecs() {
    }

    /** Runs the action once with a CommandBuffer of the store; false when it could not run (no entity chunk at all). */
    public static boolean withBuffer(Store<EntityStore> store, Consumer<CommandBuffer<EntityStore>> action) {
        boolean[] done = {false};
        store.forEachChunk(TransformComponent.getComponentType(), (chunk, cb) -> {
            if (done[0]) return;
            done[0] = true;
            action.accept(cb);
        });
        return done[0];
    }
}
