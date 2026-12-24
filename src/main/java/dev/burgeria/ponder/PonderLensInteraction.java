package dev.burgeria.ponder;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.station.Blocks;

/** Right-click a block with the Ponder Lens: its Ponder scene plays over it (PonderManager). */
public class PonderLensInteraction extends SimpleInstantInteraction {

    public static final String ID = "Burgeria_Ponder";

    public static final BuilderCodec<PonderLensInteraction> CODEC = BuilderCodec.builder(
            PonderLensInteraction.class, PonderLensInteraction::new, SimpleInstantInteraction.CODEC).build();

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldown) {
        CommandBuffer<EntityStore> cb = context.getCommandBuffer();
        Ref<EntityStore> entity = context.getEntity();
        var target = context.getTargetBlock();
        if (cb == null || entity == null || target == null) return;
        PlayerRef player = cb.getComponent(entity, PlayerRef.getComponentType());
        if (player == null) return;
        World world = cb.getExternalData().getWorld();
        int x = target.x, y = target.y, z = target.z;
        world.execute(() -> {
            String id = Blocks.idAt(world, x, y, z);
            String msg = PonderManager.open(world, world.getEntityStore().getStore(), player, id, x, y, z);
            player.sendMessage(Message.raw(msg != null ? msg : "Nothing to ponder about " + (id == null ? "here" : id) + " yet."));
        });
    }
}
