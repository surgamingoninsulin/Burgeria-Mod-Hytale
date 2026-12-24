package dev.burgeria.station;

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
 * Runs every world tick for each loaded station block (cutting table, grill, prep station) and reports it to the
 * StationManager, which shows its items and cooks on grills.
 */
public class StationTrackerSystem extends EntityTickingSystem<ChunkStore> {

    private final ComponentType<ChunkStore, StationBlock> stationType;
    private final StationManager manager;
    private final Query<ChunkStore> query;

    public StationTrackerSystem(ComponentType<ChunkStore, StationBlock> stationType, StationManager manager) {
        this.stationType = stationType;
        this.manager = manager;
        this.query = Query.and(stationType, BlockModule.BlockStateInfo.getComponentType());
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
        manager.report(store.getExternalData().getWorld(), pos.x, pos.y, pos.z);
    }
}
