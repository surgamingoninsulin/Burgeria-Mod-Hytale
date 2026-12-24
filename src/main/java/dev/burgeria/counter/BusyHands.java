package dev.burgeria.counter;

/**
 * 0.8.5 an employee's busy-hands loop, server side. The arms themselves move in the client: the looping animation
 * set "BusyHands" (Characters/Animations/Burgeria/Busy_Hands.blockyanim, made by tools/make_work_anim.py from the same
 * LOOP / BEAT), started and stopped by Workers. This class keeps the beat in step with it: every BEAT one hand taps,
 * and Workers puffs a little dust cloud (Burgeria_Dust_Puff: 6-10 soft puffs, slow upward drift, drag, a quick
 * squash-and-stretch and a 0.5-0.9 s fade) between the palms at waist height.
 *
 * No allocations per update; java.lang.Math only.
 */
final class BusyHands {

    /** One loop of the animation (s); keep in step with tools/make_work_anim.py. */
    static final float LOOP = 1.5f;
    /** A hand hits every BEAT (s): left and right take turns. */
    static final float BEAT = 0.25f;
    /** The palms' midpoint: WAIST_Y blocks up, FORWARD blocks in front of the body. */
    static final double WAIST_Y = 0.95, FORWARD = 0.35;

    private boolean active;
    private float time;

    /** Starts the loop (no-op while it runs). True when it just started (play the animation then). */
    boolean start() {
        if (active) return false;
        active = true;
        time = 0;
        return true;
    }

    /** Stops the loop; puffs already in the air fade out by themselves. True when it was running (stop the animation). */
    boolean cancel() {
        boolean was = active;
        active = false;
        return was;
    }

    boolean active() {
        return active;
    }

    /** Advances the loop; the number of beats passed in this step (each one = a dust puff). */
    int update(float deltaSeconds) {
        if (!active || deltaSeconds <= 0) return 0;
        float before = time;
        time += deltaSeconds;
        int beats = (int) Math.floor(time / BEAT) - (int) Math.floor(before / BEAT);
        if (time >= LOOP) time -= LOOP * (float) Math.floor(time / LOOP);
        return Math.max(0, Math.min(beats, 2));
    }

    /** Seconds into the current loop (0 .. LOOP). */
    float time() {
        return time;
    }
}
