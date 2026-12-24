package dev.burgeria.station;

import com.hypixel.hytale.component.Ref;
import org.joml.Vector3d;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0.8.4: customers open doors. Hytale's NPC walking does not open a closed door, so a customer walking into the
 * dining room or the restrooms would be stuck. Every tick the walking customers' positions come in; a closed door
 * (any block whose id has "Door", not a trapdoor) right next to one is swung open, and closed again a moment after
 * the last customer has gone through. Doors a player opened are never closed by this. World thread only.
 */
public final class DoorKeeper {
    private DoorKeeper() {}

    /** Doors we opened: world name -> "x,y,z" -> when a customer was last next to it (ms). */
    private static final Map<String, Map<String, Long>> OPENED = new ConcurrentHashMap<>();
    private static final long CLOSE_AFTER_MS = 2500;

    public static void tick(World world, List<Vector3d> walkers) {
        long now = System.currentTimeMillis();
        Map<String, Long> mine = OPENED.computeIfAbsent(world.getName(), k -> new ConcurrentHashMap<>());
        for (Vector3d p : walkers) {
            int fx = (int) Math.floor(p.x), fy = (int) Math.floor(p.y + 0.1), fz = (int) Math.floor(p.z);
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    for (int dy = 0; dy <= 1; dy++) {
                        int x = fx + dx, y = fy + dy, z = fz + dz;
                        BlockType t = Blocks.typeAt(world, x, y, z);
                        if (t == null || !isDoor(t)) continue;
                        if (Blocks.isFiller(world, x, y, z)) {   // the door's upper half: use its own (bottom) cell
                            y--;
                            t = Blocks.typeAt(world, x, y, z);
                            if (t == null || !isDoor(t) || Blocks.isFiller(world, x, y, z)) continue;
                        }
                        String key = x + "," + y + "," + z;
                        String state = Blocks.stateOf(t);
                        if (state == null || !state.startsWith("OpenDoor")) {
                            if (setState(world, x, y, z, t, "OpenDoorIn")) mine.put(key, now);
                        } else if (mine.containsKey(key)) {
                            mine.put(key, now);   // still someone next to it: keep it open
                        }
                    }
        }
        for (Iterator<Map.Entry<String, Long>> it = mine.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Long> e = it.next();
            if (now - e.getValue() < CLOSE_AFTER_MS) continue;
            it.remove();
            String[] c = e.getKey().split(",");
            int x = Integer.parseInt(c[0]), y = Integer.parseInt(c[1]), z = Integer.parseInt(c[2]);
            BlockType t = Blocks.typeAt(world, x, y, z);
            String state = t == null ? null : Blocks.stateOf(t);
            if (t != null && isDoor(t) && state != null && state.startsWith("OpenDoor")) setState(world, x, y, z, t, "CloseDoorIn");
        }
    }

    public static boolean isDoor(BlockType t) {
        String id = t.getId();
        if (id == null || id.startsWith("Burgeria_")) return false;   // our toilet stall door has its own logic
        // "Door" as its own word of the id (Furniture_Village_Door): not Lantern_Outdoor, Indoor..., Trapdoor
        return id.toLowerCase().matches("(.*_)?door(_.*)?");
    }

    private static boolean setState(World world, int x, int y, int z, BlockType t, String state) {
        try {
            ChunkStore cs = world.getChunkStore();
            Ref<ChunkStore> section = cs.getChunkSectionReferenceAtBlock(x, y, z);
            if (section == null || !section.isValid()) return false;
            BlockType base = t;
            String parent = t.getDefaultStateKey();
            if (parent != null && !parent.equals(t.getId())) {
                BlockType b = BlockType.getAssetMap().getAsset(parent);
                if (b != null) base = b;
            }
            BlockOperations.setBlockInteractionState(cs, section, x, y, z, base, state, true);
            return true;
        } catch (RuntimeException e) {
            return false;   // not a real door (no such state): leave it
        }
    }
}
