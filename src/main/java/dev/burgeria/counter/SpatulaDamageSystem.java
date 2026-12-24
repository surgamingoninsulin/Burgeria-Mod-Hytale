package dev.burgeria.counter;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.station.Hands;

/**
 * A player with the Burgeria Spatula in the utility (off-hand) slot hits a customer with anything (19-12-2026: with an
 * item in the main hand, its own attack won and the customer was only hurt): the hit does no damage and the customer
 * is shooed, nearest-only like the Spatula's own swing (SpatulaShooInteraction.hit).
 */
public class SpatulaDamageSystem extends DamageEventSystem {

    @Override
    public SystemGroup<EntityStore> getGroup() {
        return DamageModule.get().getFilterDamageGroup();
    }

    @Override
    public Query<EntityStore> getQuery() {
        return Query.any();
    }

    @Override
    public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store,
                       CommandBuffer<EntityStore> cb, Damage damage) {
        if (!(damage.getSource() instanceof Damage.EntitySource src)) return;
        Ref<EntityStore> attacker = src.getRef();
        if (attacker == null || !attacker.isValid()) return;
        PlayerRef player = store.getComponent(attacker, PlayerRef.getComponentType());
        if (player == null || !"Burgeria_Spatula".equals(Hands.offhand(store, attacker))) return;
        CounterManager manager = SpatulaInteraction.manager();
        World world = store.getExternalData().getWorld();
        Ref<EntityStore> target = chunk.getReferenceTo(index);
        if (manager == null || world == null || !manager.isCustomer(world, target)) return;
        damage.setCancelled(true);   // a customer is sent away, never hurt
        TransformComponent atf = store.getComponent(attacker, TransformComponent.getComponentType());
        if (atf == null) return;
        SpatulaShooInteraction.hit(world, player, atf.getPosition().x, atf.getPosition().y, atf.getPosition().z,
                store.getComponent(target, TransformComponent.getComponentType()), target);
    }
}
