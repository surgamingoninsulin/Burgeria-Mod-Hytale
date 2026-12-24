package dev.burgeria.ponder;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * A Ponder scene: a little animated diorama that shows how a block works (idea from Create's Ponder; our own code).
 * Scenes are written as a script on a timeline, like PonderJS. Time is in ticks (20 a second); the script's cursor
 * moves on with idle(), and everything else happens at the cursor:
 * <pre>
 *   Ponder.scene("burgeria:press", "Mechanical Press")
 *       .forBlocks("Orbitech_Bench_Mechanical_Press")
 *       .script(s -> {
 *           s.floor();
 *           int press = s.show(1, 1, 1, "Orbitech_Bench_Mechanical_Press");
 *           s.text(1, 2.5, 1, "It presses what lies under it", 60);
 *           s.idle(60);
 *           s.bob(press, -0.3, 10);
 *       });
 * </pre>
 * Positions are in diorama blocks on a 3 x 3 floor (x and z 0..2, y 0 = on the floor; fractions are fine). The
 * diorama is drawn at half size above the block that was pondered, turned to face the player.
 */
public final class PonderScene {

    /** One prop in the scene and everything that happens to it. */
    static final class Element {
        String item;
        double x, y, z;
        float yaw;
        int appear, hide = -1;
        String label;
        final List<int[]> swapsAt = new ArrayList<>();
        final List<String> swapsTo = new ArrayList<>();
        /** moves: start tick, ticks, dx, dy, dz */
        final List<double[]> moves = new ArrayList<>();
        /** bobs (a stamp down and back): start tick, ticks, depth */
        final List<double[]> bobs = new ArrayList<>();
        int spinStart = -1;
        double spinRate;   // radians a second
    }

    final String id, title;
    final List<String> blocks = new ArrayList<>();
    final List<Element> elements = new ArrayList<>();
    /** sounds: tick, id, pitch */
    final List<Object[]> sounds = new ArrayList<>();
    int length;
    int floorSize = 3;
    private Consumer<PonderScene> script;
    private int t;

    PonderScene(String id, String title) {
        this.id = id;
        this.title = title;
    }

    // ---- setting the scene up ---------------------------------------------------------------

    /** The blocks (by id, or part of one) a Ponder Lens opens this scene for. */
    public PonderScene forBlocks(String... ids) {
        blocks.addAll(List.of(ids));
        return this;
    }

    /** The scene's script; it runs once, when the scene is registered. */
    public PonderScene script(Consumer<PonderScene> s) {
        this.script = s;
        elements.clear();
        sounds.clear();
        t = 0;
        s.accept(this);
        length = t + 40;   // a short rest before it starts again
        return this;
    }

    // ---- the script's commands ------------------------------------------------------------

    /** Waits: what comes next happens this many ticks later. */
    public PonderScene idle(int ticks) {
        t += Math.max(0, ticks);
        return this;
    }

    /** The checkered floor the diorama stands on. */
    public PonderScene floor() {
        Element e = add(PonderManager.FLOOR, 1, -0.06, 1);
        e.appear = 0;
        return this;
    }

    /** Shows an item or block (its id) at x y z from now on; returns its handle for later commands. */
    public int show(double x, double y, double z, String item) {
        add(item, x, y, z);
        return elements.size() - 1;
    }

    /** Shows it turned (yaw in degrees). */
    public int show(double x, double y, double z, String item, float yawDeg) {
        int h = show(x, y, z, item);
        elements.get(h).yaw = (float) Math.toRadians(yawDeg);
        return h;
    }

    /** A text floating over x y z for this many ticks (does not wait: follow it with idle). */
    public PonderScene text(double x, double y, double z, String text, int ticks) {
        Element e = add(PonderManager.MARKER, x, y, z);
        e.label = text;
        e.hide = t + ticks;
        return this;
    }

    /** Takes a prop away from now on. */
    public PonderScene hide(int handle) {
        elements.get(handle).hide = t;
        return this;
    }

    /** From now on the prop is drawn as another item (a seed pressed into oil, a raw patty cooked). */
    public PonderScene swap(int handle, String item) {
        Element e = elements.get(handle);
        e.swapsAt.add(new int[]{t});
        e.swapsTo.add(item);
        return this;
    }

    /** Slides a prop by dx dy dz over this many ticks, starting now. */
    public PonderScene move(int handle, double dx, double dy, double dz, int ticks) {
        elements.get(handle).moves.add(new double[]{t, Math.max(1, ticks), dx, dy, dz});
        return this;
    }

    /** Pushes a prop down by depth and back up over this many ticks (a press stamping). */
    public PonderScene bob(int handle, double depth, int ticks) {
        elements.get(handle).bobs.add(new double[]{t, Math.max(1, ticks), depth});
        return this;
    }

    /** Turns a prop round and round from now on (a cog, a whisk); turns a second (negative = the other way). */
    public PonderScene spin(int handle, double turnsPerSecond) {
        Element e = elements.get(handle);
        e.spinStart = t;
        e.spinRate = turnsPerSecond * Math.PI * 2;
        return this;
    }

    /** Plays a sound (a sound event id) at the diorama now. */
    public PonderScene sound(String id, float pitch) {
        sounds.add(new Object[]{t, id, pitch});
        return this;
    }

    private Element add(String item, double x, double y, double z) {
        Element e = new Element();
        e.item = item;
        e.x = x;
        e.y = y;
        e.z = z;
        e.appear = t;
        elements.add(e);
        return e;
    }

    // ---- reading the scene at a time -------------------------------------------------------

    /** What a prop looks like at tick now: null when it is not there. Returns {item, x, y, z, yaw, label}. */
    Object[] at(Element e, int now) {
        if (now < e.appear || (e.hide >= 0 && now >= e.hide)) return null;
        String item = e.item;
        for (int i = 0; i < e.swapsAt.size(); i++) if (now >= e.swapsAt.get(i)[0]) item = e.swapsTo.get(i);
        double x = e.x, y = e.y, z = e.z;
        for (double[] m : e.moves) {
            double f = Math.max(0, Math.min(1, (now - m[0]) / m[1]));
            x += m[2] * f;
            y += m[3] * f;
            z += m[4] * f;
        }
        for (double[] b : e.bobs) {
            double f = (now - b[0]) / b[1];
            if (f >= 0 && f <= 1) y += b[2] * Math.sin(Math.PI * f);
        }
        float yaw = e.yaw;
        if (e.spinStart >= 0 && now >= e.spinStart) yaw += (float) ((e.spinRate * (now - e.spinStart) / 20.0) % (Math.PI * 2));
        return new Object[]{item, x, y, z, yaw, e.label};
    }
}
