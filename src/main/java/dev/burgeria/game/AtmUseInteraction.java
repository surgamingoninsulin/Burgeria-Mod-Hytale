package dev.burgeria.game;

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
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.ui.BankPage;
import org.joml.Vector3i;

/** "Use" (F) on a BunBank ATM: opens the banking screen. Wired in content/items.json ("use"). */
public class AtmUseInteraction extends SimpleBlockInteraction {

    public static final String ID = "Burgeria_ATM_Use";
    /** Set by BurgeriaPlugin. */
    public static volatile BurgeriaData data;

    public static final BuilderCodec<AtmUseInteraction> CODEC = BuilderCodec.builder(
            AtmUseInteraction.class, AtmUseInteraction::new, SimpleBlockInteraction.CODEC).build();

    @Override
    protected void interactWithBlock(World world, CommandBuffer<EntityStore> commandBuffer, InteractionType type,
                                     InteractionContext context, ItemStack heldItem, ChunkGrid grid, Vector3i target,
                                     CooldownHandler cooldown) {
        if (data == null) return;
        Ref<EntityStore> entity = context.getEntity();
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player == null) return;
        int x = target.x, y = target.y, z = target.z;
        world.execute(() -> {
            if (!entity.isValid()) return;
            BankPage.open(player, entity, world.getEntityStore().getStore(), data, x, y, z);
        });
    }

    @Override
    protected void simulateInteractWithBlock(InteractionType type, InteractionContext context, ItemStack heldItem,
                                             World world, ChunkGrid grid, Vector3i target) {
        // server-side only
    }
}
