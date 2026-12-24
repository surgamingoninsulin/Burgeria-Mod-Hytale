package dev.burgeria.counter;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import org.joml.Vector3i;

/**
 * Runs every world tick for each loaded Burger Counter block and reports its position to the
 * CounterManager. Counters that stop reporting (broken or unloaded) are cleaned up there.
 */
public class CounterTrackerSystem extends EntityTickingSystem<ChunkStore> {

    private final ComponentType<ChunkStore, CounterBlock> counterType;
    private final CounterManager manager;
    private final Query<ChunkStore> query;

    public CounterTrackerSystem(ComponentType<ChunkStore, CounterBlock> counterType, CounterManager manager) {
        this.counterType = counterType;
        this.manager = manager;
        this.query = Query.and(counterType, BlockModule.BlockStateInfo.getComponentType());
    }

    @Override
    public Query<ChunkStore> getQuery() {
        return query;
    }

    @Override
    public boolean isParallel(int archetypeChunkSize, int taskCount) {
        return false;
    }

    @Override
    public void tick(float dt, int index, ArchetypeChunk<ChunkStore> chunk, Store<ChunkStore> store,
                     CommandBuffer<ChunkStore> commandBuffer) {
        BlockModule.BlockStateInfo info = chunk.getComponent(index, BlockModule.BlockStateInfo.getComponentType());
        if (info == null) return;
        Vector3i pos = new Vector3i();
        if (!info.fillWorldPos(commandBuffer, pos)) return;
        manager.reportCounter(store.getExternalData().getWorld(), pos.x, pos.y, pos.z);
    }
}
