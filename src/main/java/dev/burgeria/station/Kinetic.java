package dev.burgeria.station;

import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.universe.world.World;
import org.orbitechmod.plugin.components.KineticComponent;

/**
 * Orbitech's kinetic network seen from Burgeria (Orbitech is required since 0.5.1): our machines carry Orbitech's
 * KineticComponent (tools/generate_assets.kinetic_component), Orbitech connects them to its shafts and keeps their
 * speed up to date; we only read it.
 */
final class Kinetic {
    private Kinetic() {}

    /** The rotation speed of the machine block at x y z (Orbitech's units, signed by direction); 0 when it is not turning. */
    static float speedAt(World world, int x, int y, int z) {
        try {
            KineticComponent k = BlockModule.getComponent(KineticComponent.getComponentType(), world, x, y, z);
            return k == null ? 0f : k.getSpeed();
        } catch (RuntimeException | LinkageError e) {
            return 0f;   // Orbitech missing or changed: the machine stands still
        }
    }

    /** A machine's step time for a speed: 24000 / |speed| ms, between min and 3000 ms; -1 when it is not turning. */
    static long stepMs(float speed, long min) {
        float s = Math.abs(speed);
        if (s < 0.5f) return -1;
        return Math.max(min, Math.min(3000, Math.round(24000 / s)));
    }
}
