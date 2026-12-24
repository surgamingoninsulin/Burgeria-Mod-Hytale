package dev.burgeria.counter;

import com.hypixel.hytale.server.core.universe.world.World;
import dev.burgeria.station.Blocks;

/**
 * 0.8.5: free places to stand. NPCs (customers, employees, the inspector) were sent to, spawned at or teleported to
 * points inside the counter row and suffocated there. {@link #safe} moves such a point to the nearest spot where the
 * feet and head are in the air and there is something to stand on.
 */
final class Spots {
    private Spots() {}

    /** How far (blocks, sideways) a point may move to find a free spot. */
    static final int RADIUS = 3;

    static boolean standable(World world, int x, int y, int z) {
        return Blocks.idAt(world, x, y, z) == null && Blocks.idAt(world, x, y + 1, z) == null
                && Blocks.idAt(world, x, y - 1, z) != null;
    }

    /** p when it is free, else the centre of the nearest free spot (same floor first, then one up / down); p if none. */
    static double[] safe(World world, double[] p) {
        if (p == null) return null;
        int bx = (int) Math.floor(p[0]), by = (int) Math.floor(p[1] + 0.01), bz = (int) Math.floor(p[2]);
        if (standable(world, bx, by, bz)) return p;
        double[] best = null;
        double bd = Double.MAX_VALUE;
        for (int dy : new int[]{0, 1, -1}) {
            for (int dx = -RADIUS; dx <= RADIUS; dx++)
                for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                    if (!standable(world, bx + dx, by + dy, bz + dz)) continue;
                    double ox = bx + dx + 0.5 - p[0], oz = bz + dz + 0.5 - p[2];
                    double d = ox * ox + oz * oz;
                    if (d < bd) {
                        bd = d;
                        best = new double[]{bx + dx + 0.5, by + dy, bz + dz + 0.5};
                    }
                }
            if (best != null) return best;   // a spot on this floor beats one a floor up / down
        }
        return p;
    }

    static double[] safe(World world, double x, double y, double z) {
        return safe(world, new double[]{x, y, z});
    }
}
