package dev.burgeria.counter;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

/**
 * Hit (Primary) with the Burgeria Spatula: the player swings (Hytale's shovel Dig swing) and the customer the swing
 * really hits walks out of the line without ordering, like the broom of the Minecraft Burgeria pack. It runs in the
 * swing's HitEntity list next to a 0-damage hit (content/items.json, Burgeria_Spatula "Primary"), so only the entity
 * that was hit counts; hitting anything else does nothing.
 */
public class SpatulaShooInteraction extends SimpleInstantInteraction {

    public static final String ID = "Burgeria_Spatula_Shoo";

    public static final BuilderCodec<SpatulaShooInteraction> CODEC = BuilderCodec.builder(
            SpatulaShooInteraction.class, SpatulaShooInteraction::new, SimpleInstantInteraction.CODEC).build();

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldown) {
        CommandBuffer<EntityStore> cb = context.getCommandBuffer();
        Ref<EntityStore> entity = context.getEntity();
        CounterManager manager = SpatulaInteraction.manager();
        if (cb == null || entity == null || manager == null) return;
        PlayerRef player = cb.getComponent(entity, PlayerRef.getComponentType());
        TransformComponent tf = cb.getComponent(entity, TransformComponent.getComponentType());
        if (player == null || tf == null) return;
        if (dev.burgeria.station.Hands.fromMainHand(cb, entity, "Burgeria_Spatula")) {
            player.sendMessage(com.hypixel.hytale.server.core.Message.raw(dev.burgeria.station.Hands.mainHandTool("Burgeria_Spatula")));
            return;
        }

        Ref<EntityStore> target = context.getTargetEntity();
        if (target == null) return;
        Vector3d p = tf.getPosition();
        hit(cb.getExternalData().getWorld(), player, p.x, p.y, p.z, cb.getComponent(target, TransformComponent.getComponentType()), target);
    }

    /**
     * One hit of a swing on target (from this interaction, or from SpatulaDamageSystem when the player hits with
     * whatever is in the main hand while the Spatula is in the utility slot). One swing sweeps over every customer in
     * the line: its hits are collected and only the nearest one, the customer you face, is shooed (18-12-2026).
     */
    static void hit(World world, PlayerRef player, double px, double py, double pz, TransformComponent ttf, Ref<EntityStore> target) {
        CounterManager manager = SpatulaInteraction.manager();
        if (manager == null || world == null || target == null) return;
        double d2 = ttf == null ? 1e9 : sq(ttf.getPosition().x - px) + sq(ttf.getPosition().y - py) + sq(ttf.getPosition().z - pz);
        java.util.UUID id = player.getUuid();
        Swing sw;
        synchronized (SWINGS) {
            sw = SWINGS.get(id);
            long now = System.currentTimeMillis();
            boolean fresh = sw == null || now - sw.start > 300;
            if (fresh) {
                sw = new Swing(now);
                SWINGS.put(id, sw);
            }
            if (d2 < sw.bestD2) {
                sw.bestD2 = d2;
                sw.best = target;
            }
            if (!fresh) return;   // the first hit of the swing decides, a moment later
        }
        Swing swing = sw;
        // customers are changed on the world thread, outside the interaction / damage tick
        java.util.concurrent.CompletableFuture.delayedExecutor(150, java.util.concurrent.TimeUnit.MILLISECONDS).execute(() ->
                world.execute(() -> {
                    Ref<EntityStore> pick;
                    synchronized (SWINGS) {
                        pick = swing.best;
                    }
                    if (pick == null || !pick.isValid()) return;
                    String name = manager.shoo(world, pick, px, py, pz, 0.0);
                    if (name != null) player.sendMessage(Message.raw("Shoo! " + name + " walks off without ordering."));
                }));
    }

    private static final class Swing {
        final long start;
        double bestD2 = Double.MAX_VALUE;
        Ref<EntityStore> best;

        Swing(long start) {
            this.start = start;
        }
    }

    private static final java.util.Map<java.util.UUID, Swing> SWINGS = new java.util.HashMap<>();

    private static double sq(double v) {
        return v * v;
    }
}
