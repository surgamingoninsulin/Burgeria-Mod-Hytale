package dev.burgeria.licence;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Licenses;
import dev.burgeria.ui.LicencePage;

/**
 * Right-click (Secondary) with the Burgeria Licence Book: opens the licence skill tree, or the Burger Counter it
 * is used on.
 * Wired in Burgeria_Licence_Book's item JSON (content/items.json "interactions").
 */
public class LicenceBookInteraction extends SimpleInstantInteraction {

    public static final String ID = "Burgeria_Licence_Book_Use";

    public static final BuilderCodec<LicenceBookInteraction> CODEC = BuilderCodec.builder(
            LicenceBookInteraction.class, LicenceBookInteraction::new, SimpleInstantInteraction.CODEC).build();

    static Licenses licenses;
    static BurgeriaData data;

    public static void bind(Licenses l, BurgeriaData d) {
        licenses = l;
        data = d;
    }

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldown) {
        if (licenses == null) return;
        CommandBuffer<EntityStore> cb = context.getCommandBuffer();
        Ref<EntityStore> entity = context.getEntity();
        if (cb == null || entity == null) return;
        PlayerRef player = cb.getComponent(entity, PlayerRef.getComponentType());
        if (player == null) return;
        // 0.8.2: the books are replaced by the Manager PC (the items stay so old saves keep them)
        dev.burgeria.counter.CounterUseInteraction.toast(player, "This book is retired: everything it did is on the Manager PC now (craft one at the Burgeria Workbench and Use it with F).");
    }
}
