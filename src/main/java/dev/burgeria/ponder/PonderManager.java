package dev.burgeria.ponder;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import org.joml.Vector3d;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.station.ItemDisplay;
import dev.burgeria.station.Sounds;
import dev.burgeria.station.StationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Plays Ponder scenes: a half-size diorama of display props floating over the pondered block, turned to face the
 * player who opened it, looping. It closes when that player walks away, opens another, uses the lens on it again, or
 * after a few loops. Ticked every 50 ms (BurgeriaPlugin); all entity work runs on the world thread.
 */
public final class PonderManager {
    private PonderManager() {}

    static final String FLOOR = "Burgeria_Ponder_Floor", MARKER = "Burgeria_Ponder_Marker";
    /** Diorama blocks are half a world block. */
    static final double SCALE = 0.5;
    /** How high over the pondered block the diorama's floor floats. */
    static final double LIFT = 1.15;
    static final int LOOPS = 4;
    static final double LEAVE_RANGE = 18;

    private static final class Session {
        final PonderScene scene;
        final String world;
        final PlayerRef player;
        final int bx, by, bz;
        final double yaw, cos, sin, sign;
        final long start = System.currentTimeMillis();
        final ItemDisplay display = new ItemDisplay();
        final AtomicBoolean queued = new AtomicBoolean();
        int lastTick = -1;
        boolean closed;

        Session(PonderScene scene, String world, PlayerRef player, int bx, int by, int bz, double yaw) {
            this.scene = scene;
            this.world = world;
            this.player = player;
            this.bx = bx;
            this.by = by;
            this.bz = bz;
            this.yaw = yaw;
            this.cos = Math.cos(yaw);
            this.sin = Math.sin(yaw);
            this.sign = StationManager.yawSignValue();
        }
    }

    private static final List<Session> SESSIONS = new CopyOnWriteArrayList<>();

    /**
     * The lens used on a block (world thread): opens its scene, or closes the one open there. Returns a message for
     * the player.
     */
    public static String open(World world, Store<EntityStore> store, PlayerRef player, String blockId, int x, int y, int z) {
        for (Session s : SESSIONS) {
            if (s.world.equals(world.getName()) && s.bx == x && s.by == y && s.bz == z) {
                close(world, store, s);
                return "Ponder closed.";
            }
        }
        // the lens used anywhere while a scene of yours is open closes it (18-12-2026: the scene did not go away)
        boolean closed = false;
        for (Session s : SESSIONS) {
            if (s.player.equals(player)) {
                close(world, store, s);
                closed = true;
            }
        }
        if (closed) return "Ponder closed.";
        PonderScene scene = Ponder.forBlock(blockId);
        if (scene == null) return null;
        double yaw = 0;
        Vector3d p = position(store, player);
        if (p != null) {
            double dx = p.x - (x + 0.5), dz = p.z - (z + 0.5);
            // the diorama's front (+z) faces the player: front = (sign * sin a, cos a)
            yaw = Math.atan2(StationManager.yawSignValue() * dx, dz);
        }
        SESSIONS.add(new Session(scene, world.getName(), player, x, y, z, yaw));
        return "Ponder: " + scene.title + " (use the lens on it again to close)";
    }

    /** Every 50 ms (scheduler thread): queues each open scene's next frame on its world. */
    public static void tick() {
        for (Session s : SESSIONS) {
            World world = Universe.get().getWorld(s.world);
            if (world == null || !world.isAlive()) {
                SESSIONS.remove(s);
                continue;
            }
            if (!s.queued.compareAndSet(false, true)) continue;
            world.execute(() -> {
                try {
                    frame(world, s);
                } finally {
                    s.queued.set(false);
                }
            });
        }
    }

    private static void frame(World world, Session s) {
        if (s.closed) return;
        Store<EntityStore> store = world.getEntityStore().getStore();
        long ms = System.currentTimeMillis() - s.start;
        int total = (int) (ms / 50);
        Vector3d p = position(store, s.player);
        if (total / s.scene.length >= LOOPS || p == null
                || sq(p.x - s.bx - 0.5) + sq(p.y - s.by) + sq(p.z - s.bz - 0.5) > LEAVE_RANGE * LEAVE_RANGE) {
            close(world, store, s);
            return;
        }
        int now = total % s.scene.length;
        List<ItemDisplay.Placed> want = new ArrayList<>();
        double cx = s.bx + 0.5, cy = s.by + LIFT, cz = s.bz + 0.5;
        for (PonderScene.Element e : s.scene.elements) {
            Object[] at = s.scene.at(e, now);
            if (at == null) continue;
            // diorama blocks -> world: the 3 x 3 floor is centred on the block, half size, turned by the session yaw
            double lx = ((double) at[1] + 0.5 - 1.5) * SCALE, lz = ((double) at[3] + 0.5 - 1.5) * SCALE;
            double wx = lx * s.cos + s.sign * lz * s.sin;
            double wz = -s.sign * lx * s.sin + lz * s.cos;
            float yaw = (float) (s.yaw + (float) at[4]);
            ItemDisplay.Placed pl = new ItemDisplay.Placed((String) at[0], cx + wx, cy + (double) at[2] * SCALE, cz + wz, yaw, 1f);
            if (at[5] != null) pl = pl.withLabel((String) at[5]);
            want.add(pl);
        }
        try {
            s.display.sync(store, want);
        } catch (RuntimeException ex) {
            close(world, store, s);
            return;
        }
        // sounds on the ticks passed since the last frame (also across the loop's end)
        if (s.lastTick != now) {
            for (Object[] snd : s.scene.sounds) {
                int t = (int) snd[0];
                boolean passed = s.lastTick < now ? t > s.lastTick && t <= now : t > s.lastTick || t <= now;
                if (passed) Sounds.at(store, (String) snd[1], cx, cy + 0.5, cz, (float) snd[2]);
            }
            s.lastTick = now;
        }
    }

    private static void close(World world, Store<EntityStore> store, Session s) {
        s.closed = true;
        SESSIONS.remove(s);
        s.display.clear(store);
    }

    private static double sq(double v) { return v * v; }

    private static Vector3d position(Store<EntityStore> store, PlayerRef player) {
        Ref<EntityStore> r = player.getReference();
        if (r == null || !r.isValid()) return null;
        TransformComponent tf = store.getComponent(r, TransformComponent.getComponentType());
        return tf == null ? null : tf.getPosition();
    }
}
