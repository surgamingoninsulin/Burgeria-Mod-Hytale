package dev.burgeria.counter;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3i;

/**
 * 0.8.5 "Use" (E) on a Cash Register: takes the order of the customer waiting at the register and charges it right
 * away (like a Register employee does). Customers queue in front of the register when it is within
 * Workers.REGISTER_RANGE of a Burger Counter. Wired in content/items.json ("use").
 */
public class RegisterUseInteraction extends SimpleBlockInteraction {

    public static final String ID = "Burgeria_Cash_Register_Use";

    public static final BuilderCodec<RegisterUseInteraction> CODEC = BuilderCodec.builder(
            RegisterUseInteraction.class, RegisterUseInteraction::new, SimpleBlockInteraction.CODEC).build();

    @Override
    protected void interactWithBlock(World world, CommandBuffer<EntityStore> commandBuffer, InteractionType type,
                                     InteractionContext context, ItemStack heldItem, ChunkGrid grid, Vector3i target,
                                     CooldownHandler cooldown) {
        CounterManager manager = SpatulaInteraction.manager;
        if (manager == null) return;
        Ref<EntityStore> entity = context.getEntity();
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player == null) return;
        int x = target.x, y = target.y, z = target.z;
        world.execute(() -> {
            int[] c = manager.counterForRegister(world, x, y, z);
            if (c == null) {
                CounterUseInteraction.toast(player, "Put the Cash Register within " + (int) Workers.REGISTER_RANGE
                        + " blocks of a Burger Counter: customers then queue here to order.");
                return;
            }
            CounterManager.Action r = manager.registerAction(world, c[0], c[1], c[2], player, new int[]{x, y, z});
            if (r.served())
                dev.burgeria.station.Sounds.at(world.getEntityStore().getStore(), CounterUseInteraction.KACHING, x + 0.5, y + 1, z + 0.5, 1f);
            CounterUseInteraction.toast(player, r.message());
        });
    }

    @Override
    protected void simulateInteractWithBlock(InteractionType type, InteractionContext context, ItemStack heldItem,
                                             World world, ChunkGrid grid, Vector3i target) {
        // server-side only
    }
}
