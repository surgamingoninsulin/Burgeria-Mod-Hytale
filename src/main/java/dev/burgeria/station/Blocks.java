package dev.burgeria.station;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.StateData;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

/** Reading the block at a position (world thread, loaded chunks only). */
public final class Blocks {
    private Blocks() {}

    private static BlockSection section(World world, int x, int y, int z) {
        ChunkStore cs = world.getChunkStore();
        Ref<ChunkStore> ref = cs.getChunkSectionReferenceAtBlock(x, y, z);
        if (ref == null || !ref.isValid()) return null;
        return cs.getStore().getComponent(ref, BlockSection.getComponentType());
    }

    /** The block type at a position, or null (air, unloaded). */
    static BlockType typeAt(World world, int x, int y, int z) {
        try {
            BlockSection s = section(world, x, y, z);
            if (s == null) return null;
            int id = s.get(x, y, z);
            return id == 0 ? null : BlockType.getAssetMap().getAsset(id);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static String idAt(World world, int x, int y, int z) {
        BlockType t = typeAt(world, x, y, z);
        return t == null ? null : t.getId();
    }

    /** The state name of a block type ("Processing" for a burning campfire), or null. */
    static String stateOf(BlockType t) {
        try {
            StateData sd = t.getState();
            return sd == null ? null : sd.getStateForBlock(t.getId());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The block type at a position, or null (air, unloaded). */
    public static BlockType type(World world, int x, int y, int z) {
        return typeAt(world, x, y, z);
    }

    /** True when the position is one of the extra cells a big block (a two-block bench) fills, not its own cell. */
    public static boolean isFiller(World world, int x, int y, int z) {
        try {
            BlockSection s = section(world, x, y, z);
            return s != null && s.getFiller(x, y, z) != 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The block's rotation index (for turning its seats), 0 if unknown. */
    public static int rotationIndex(World world, int x, int y, int z) {
        try {
            BlockSection s = section(world, x, y, z);
            return s == null ? 0 : s.getRotationIndex(x, y, z);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** How the block was turned when placed (NONE if unknown). */
    static RotationTuple rotationAt(World world, int x, int y, int z) {
        try {
            BlockSection s = section(world, x, y, z);
            RotationTuple r = s == null ? null : s.getRotation(x, y, z);
            return r == null ? RotationTuple.NONE : r;
        } catch (RuntimeException e) {
            return RotationTuple.NONE;
        }
    }
}
