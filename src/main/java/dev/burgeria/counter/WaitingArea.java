package dev.burgeria.counter;

import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.mountpoints.BlockMountPoint;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.mountpoints.RotatedMountPointsArray;
import com.hypixel.hytale.server.core.universe.world.World;
import dev.burgeria.station.Blocks;
import org.joml.Vector3d;
import org.joml.Vector3i;

import java.util.ArrayList;
import java.util.List;

/**
 * A counter's waiting area: the Waiting Area Floor tiles and Waiting Bench seats around it. Customers who have
 * ordered leave the counter for a free spot here (sitting down on a bench seat by chance, else standing on a tile),
 * so the next customer can step up and order while their burger is made.
 */
final class WaitingArea {
    private WaitingArea() {}

    static final String BENCH = "Burgeria_Waiting_Bench", FLOOR = "Burgeria_Waiting_Floor";
    /** 0.8.4: eat-in seats (customers sit here to eat their tray after collecting it) and the table they eat at. */
    static final String BOOTH = "Burgeria_Booth", CHAIR = "Burgeria_Diner_Chair", TABLE = "Burgeria_Diner_Table";

    /**
     * A place to wait. (x, y, z) is where the customer walks to (feet level); for a seat, (bx, by, bz) is the bench
     * block the seat belongs to.
     */
    record Spot(double x, double y, double z, boolean seat, int bx, int by, int bz, boolean eat) {
        Spot(double x, double y, double z, boolean seat, int bx, int by, int bz) {
            this(x, y, z, seat, bx, by, bz, false);
        }

        String key() {
            return (seat ? "s" : "f") + Math.round(x * 10) + "," + Math.round(y) + "," + Math.round(z * 10);
        }
    }

    /** Every waiting spot within range (blocks, round the counter) and a few blocks up or down. World thread. */
    static List<Spot> scan(World world, int cx, int cy, int cz, int range) {
        List<Spot> out = new ArrayList<>();
        for (int dx = -range; dx <= range; dx++) {
            for (int dz = -range; dz <= range; dz++) {
                if (dx * dx + dz * dz > range * range) continue;
                for (int dy = -3; dy <= 1; dy++) {
                    int x = cx + dx, y = cy + dy, z = cz + dz;
                    BlockType t = Blocks.type(world, x, y, z);
                    if (t == null) continue;
                    String id = t.getId();
                    if (FLOOR.equals(id)) {
                        // room to stand: nothing on the tile and above it
                        if (Blocks.type(world, x, y + 1, z) == null && Blocks.type(world, x, y + 2, z) == null)
                            out.add(new Spot(x + 0.5, y + 1, z + 0.5, false, x, y, z));
                    } else if ((BENCH.equals(id) || BOOTH.equals(id) || CHAIR.equals(id)) && !Blocks.isFiller(world, x, y, z)) {
                        RotatedMountPointsArray seats = t.getSeats();
                        if (seats == null) continue;
                        boolean eat = !BENCH.equals(id);
                        for (BlockMountPoint p : seats.getRotated(Blocks.rotationIndex(world, x, y, z))) {
                            Vector3d w = p.computeWorldSpacePosition(new Vector3i(x, y, z));
                            out.add(new Spot(w.x, y, w.z, true, x, y, z, eat));
                        }
                    }
                }
            }
        }
        return out;
    }

    /**
     * 0.8.4: the eat-in seats (booth and diner chair seats) within range round the counter, from 4 blocks down to 8
     * up (a dining room further off, a balcony upstairs). World thread; the caller keeps the result a few seconds.
     */
    static List<Spot> scanEat(World world, int cx, int cy, int cz, int range) {
        List<Spot> out = new ArrayList<>();
        for (int dx = -range; dx <= range; dx++)
            for (int dz = -range; dz <= range; dz++) {
                if (dx * dx + dz * dz > range * range) continue;
                for (int dy = -4; dy <= 8; dy++) {
                    int x = cx + dx, y = cy + dy, z = cz + dz;
                    BlockType t = Blocks.type(world, x, y, z);
                    if (t == null) continue;
                    String id = t.getId();
                    if (!(BOOTH.equals(id) || CHAIR.equals(id)) || Blocks.isFiller(world, x, y, z)) continue;
                    RotatedMountPointsArray seats = t.getSeats();
                    if (seats == null) continue;
                    for (BlockMountPoint p : seats.getRotated(Blocks.rotationIndex(world, x, y, z))) {
                        Vector3d w = p.computeWorldSpacePosition(new Vector3i(x, y, z));
                        out.add(new Spot(w.x, y, w.z, true, x, y, z, true));
                    }
                }
            }
        return out;
    }

    /** The top of a Diner Table next to an eat-in seat (x, y, z of its top centre), or null. */
    static double[] tableNear(World world, int bx, int by, int bz) {
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                BlockType t = Blocks.type(world, bx + dx, by, bz + dz);
                if (t != null && TABLE.equals(t.getId())) return new double[]{bx + dx + 0.5, by + 28 / 32.0, bz + dz + 0.5};
            }
        return null;
    }
}
