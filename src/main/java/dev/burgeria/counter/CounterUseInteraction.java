package dev.burgeria.counter;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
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
 * "Use" (F) on a Burger Counter: with the Burgeria Spatula it takes the order and serves the burger. The counter's
 * screens (open/close, menu, settings) are on the Manager PC since 0.8.2; anything else here just explains that. Wired in the block's JSON:
 * "Interactions": { "Use": { "Interactions": [ { "Type": "Burgeria_Counter_Use" } ] } }
 */
public class CounterUseInteraction extends SimpleBlockInteraction {

    public static final String ID = "Burgeria_Counter_Use";
    /** The cash register sound (content/sounds/sound_events_extra.json). */
    public static final String KACHING = "Burgeria_SFX_Kaching";

    public static final BuilderCodec<CounterUseInteraction> CODEC = BuilderCodec.builder(
            CounterUseInteraction.class, CounterUseInteraction::new, SimpleBlockInteraction.CODEC).build();

    @Override
    protected void interactWithBlock(World world, CommandBuffer<EntityStore> commandBuffer, InteractionType type,
                                     InteractionContext context, ItemStack heldItem, ChunkGrid grid, Vector3i target,
                                     CooldownHandler cooldown) {
        CounterManager manager = SpatulaInteraction.manager;
        if (manager == null) return;
        Ref<EntityStore> entity = context.getEntity();
        PlayerRef player = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (player == null) return;
        if (dev.burgeria.station.Carry.carrying(player.getUuid())) {
            toast(player, dev.burgeria.station.Carry.BUSY);
            return;
        }
        String main = heldItem == null || heldItem.isEmpty() ? null : heldItem.getItemId();
        String toolMsg = dev.burgeria.station.Hands.mainHandTool(main);
        if (toolMsg != null) {   // Burgeria tools work from the off-hand only
            toast(player, toolMsg);
            return;
        }
        // at the counter only the tool matters: the off-hand tool even with food in the main hand
        String off = dev.burgeria.station.Hands.offhand(commandBuffer, entity);
        String held = dev.burgeria.station.Hands.isTool(off) ? off : main;
        if (SpatulaInteraction.ITEM.equals(held)) {
            // the Spatula on the counter: take the order, then serve the burger from the nearest prep station
            int x = target.x, y = target.y, z = target.z;
            world.execute(() -> {
                Ref<EntityStore> ref = player.getReference();
                if (ref == null || !ref.isValid()) return;
                var store = world.getEntityStore().getStore();
                CounterManager.Action result = manager.customerAction(world, x, y, z, player, ref, store);
                if (result.served()) dev.burgeria.station.Sounds.at(store, result.card() ? dev.burgeria.game.Bank.SFX_CARD : KACHING, x + 0.5, y + 1, z + 0.5, 1f);
                else toast(player, result.message());
            });
        } else {
            // 0.8.2: the counter screens (open/close, menu, settings) moved to the Manager PC
            toast(player, "Run the shop from the Manager PC (Shop Counter app). At the counter, hold the Spatula"
                    + " in your utility slot (Z) to take the order and serve the burger, then Use (E) the counter.");
        }
    }

    public static void toast(PlayerRef player, String text) {
        try {
            com.hypixel.hytale.server.core.util.NotificationUtil.sendNotification(player.getPacketHandler(), Message.raw(text),
                    com.hypixel.hytale.protocol.packets.interface_.NotificationStyle.Default);
        } catch (RuntimeException e) {
            player.sendMessage(Message.raw(text));
        }
    }

    @Override
    protected void simulateInteractWithBlock(InteractionType type, InteractionContext context, ItemStack heldItem,
                                             World world, ChunkGrid grid, Vector3i target) {
        // server-side only
    }
}
