package dev.burgeria.station;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.counter.Stock;

/**
 * Right-click with an Empty Trork Burner (content/items.json, its "Secondary" sweep): the Trork it hits goes into the
 * burner. The Trork is removed from the world and the Empty Trork Burner in the player's hands becomes a Trork Burner
 * (a block to place under a Sauce Basin). Anything that isn't a Trork (by its model, e.g. Trork_Warrior) is left alone.
 */
public class TrorkCaptureInteraction extends SimpleInstantInteraction {

    public static final String ID = "Burgeria_Trork_Capture";
    public static final String EMPTY = "Burgeria_Trork_Burner_Empty", FULL = "Burgeria_Trork_Burner";

    public static final BuilderCodec<TrorkCaptureInteraction> CODEC = BuilderCodec.builder(
            TrorkCaptureInteraction.class, TrorkCaptureInteraction::new, SimpleInstantInteraction.CODEC).build();

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldown) {
        CommandBuffer<EntityStore> cb = context.getCommandBuffer();
        Ref<EntityStore> entity = context.getEntity();
        Ref<EntityStore> target = context.getTargetEntity();
        if (cb == null || entity == null || target == null) return;
        PlayerRef player = cb.getComponent(entity, PlayerRef.getComponentType());
        if (player == null) return;
        World world = cb.getExternalData().getWorld();
        // entities are removed and inventories changed on the world thread, outside the interaction tick
        world.execute(() -> {
            Store<EntityStore> store = world.getEntityStore().getStore();
            if (!target.isValid() || !entity.isValid()) return;
            if (!isTrork(store, target)) {
                player.sendMessage(Message.raw("Only a Trork fits in the Trork Burner."));
                return;
            }
            if (!Stock.take(entity, store, EMPTY)) return;
            store.removeEntity(target, RemoveReason.REMOVE);
            Player.giveItem(new ItemStack(FULL, 1), entity, store);
            player.sendMessage(Message.raw("The Trork goes into the burner! Place the Trork Burner under a Sauce Basin."));
        });
    }

    static boolean isTrork(Store<EntityStore> store, Ref<EntityStore> e) {
        try {
            ModelComponent m = store.getComponent(e, ModelComponent.getComponentType());
            String id = m == null || m.getModel() == null ? null : m.getModel().getModelAssetId();
            return id != null && id.contains("Trork");
        } catch (RuntimeException ex) {
            return false;
        }
    }
}
