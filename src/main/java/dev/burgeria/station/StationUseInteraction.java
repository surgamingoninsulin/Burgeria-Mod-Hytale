package dev.burgeria.station;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;
import org.joml.Vector3i;

/**
 * "Use" (E) on a Cutting Table, Campfire Grill or Burger Prep Station, with whatever the player holds.
 * Wired in the blocks' JSON: "Interactions": { "Use": { "Interactions": [ { "Type": "Burgeria_Station_Use" } ] } }
 * (Use, not right-click: right-clicking with food in hand would eat it.)
 */
public class StationUseInteraction extends SimpleBlockInteraction {

    public static final String ID = "Burgeria_Station_Use";

    public static final BuilderCodec<StationUseInteraction> CODEC = BuilderCodec.builder(
            StationUseInteraction.class, StationUseInteraction::new, SimpleBlockInteraction.CODEC).build();

    static StationManager manager;

    public static void bind(StationManager m) {
        manager = m;
    }

    @Override
    protected void interactWithBlock(World world, CommandBuffer<EntityStore> commandBuffer, InteractionType type,
                                     InteractionContext context, ItemStack heldItem, ChunkGrid grid, Vector3i target,
                                     CooldownHandler cooldown) {
        if (manager == null) return;
        Ref<EntityStore> entity = context.getEntity();
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player == null) return;
        String main = heldItem == null || heldItem.isEmpty() ? null : heldItem.getItemId();
        String toolMsg = Hands.mainHandTool(main);
        if (toolMsg != null) {   // Burgeria tools work from the off-hand only
            player.sendMessage(com.hypixel.hytale.server.core.Message.raw(toolMsg));
            return;
        }
        String off = Hands.offhand(commandBuffer, entity);
        // the off-hand tool goes first whenever it has work here (tongs on a burger, the knife on a full board), even
        // with food in the main hand; else the main-hand item is put down as before
        String held = Hands.isTool(off) && manager.toolHasWork(world, target.x, target.y, target.z, off) ? off
                : Hands.effective(main, off);
        int heldCount = held == null ? 0 : held.equals(main) ? heldItem.getQuantity() : 1;
        int x = target.x, y = target.y, z = target.z;
        // inventory changes happen outside the interaction tick, on the world thread
        world.execute(() -> {
            if (!entity.isValid()) return;
            Store<EntityStore> store = world.getEntityStore().getStore();
            TransformComponent tf = store.getComponent(entity, TransformComponent.getComponentType());
            Vector3d pos = tf == null ? new Vector3d(x + 0.5, y, z + 0.5) : new Vector3d(tf.getPosition());
            // no chat: chopping, grilling and stacking are shown in the world (items, sounds); the result of serving
            // a burger comes as a notification from CounterManager
            manager.use(world, x, y, z, held, heldCount, player, entity, store, pos);
        });
    }

    @Override
    protected void simulateInteractWithBlock(InteractionType type, InteractionContext context, ItemStack heldItem,
                                             World world, ChunkGrid grid, Vector3i target) {
        // server-side only
    }
}
