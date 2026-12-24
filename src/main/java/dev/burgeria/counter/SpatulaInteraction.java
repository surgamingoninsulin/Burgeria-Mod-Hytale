package dev.burgeria.counter;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.BlockPosition;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.ui.CounterPage;

/**
 * Right-click (Secondary) with the Burgeria Spatula: opens the counter UI for the counter you look at,
 * or the nearest one within reach. Wired in Burgeria_Spatula's item JSON:
 * "Interactions": { "Secondary": { "Interactions": [ { "Type": "Burgeria_Spatula_Use" } ] } }
 */
public class SpatulaInteraction extends SimpleInstantInteraction {

    public static final String ID = "Burgeria_Spatula_Use";
    public static final String ITEM = "Burgeria_Spatula";
    private static final double REACH = 6;

    public static final BuilderCodec<SpatulaInteraction> CODEC = BuilderCodec.builder(
            SpatulaInteraction.class, SpatulaInteraction::new, SimpleInstantInteraction.CODEC).build();

    static CounterManager manager;
    static BurgeriaData data;

    public static void bind(CounterManager m, BurgeriaData d) {
        manager = m;
        data = d;
    }

    /** The counter manager (for other interactions that open the counter). */
    public static CounterManager manager() { return manager; }

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldown) {
        CommandBuffer<EntityStore> cb = context.getCommandBuffer();
        Ref<EntityStore> entity = context.getEntity();
        if (cb == null || entity == null) return;
        PlayerRef player = cb.getComponent(entity, PlayerRef.getComponentType());
        if (player == null) return;
        if (dev.burgeria.station.Hands.fromMainHand(cb, entity, "Burgeria_Spatula")) {
            player.sendMessage(com.hypixel.hytale.server.core.Message.raw(dev.burgeria.station.Hands.mainHandTool("Burgeria_Spatula")));
            return;
        }
        CounterUseInteraction.toast(player, "Use (E) the Spatula on the Burger Counter: first to take the order, then to serve"
                + " the burger built on the prep station. Open or close the shop on the Manager PC (Shop Counter app).");
    }

    /** Pages are opened outside the interaction tick, on the world thread. */
    public static void openLater(World world, int[] pos, PlayerRef player, Ref<EntityStore> entity) {
        world.execute(() -> {
            if (!entity.isValid()) return;
            Store<EntityStore> store = world.getEntityStore().getStore();
            CounterPage.open(manager, data, world, pos, player, entity, store);
        });
    }
}
