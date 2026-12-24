package dev.burgeria.station;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.orbitechmod.plugin.components.ItemTransportComponent;
import org.orbitechmod.plugin.components.ProcessingContainer;

import java.util.function.UnaryOperator;

/**
 * Items riding an Orbitech conveyor belt, seen from Burgeria's Deployer (Orbitech's public components only).
 * Each item on a belt is an item entity tied to a slot of the belt block's input container; a deployer changes
 * both, so the belt keeps carrying the changed item.
 */
final class Belts {
    private Belts() {}

    /** Is there an Orbitech belt (or other item transporter) at x y z? */
    static boolean isBelt(World world, int x, int y, int z) {
        try {
            return BlockModule.getComponent(ItemTransportComponent.getComponentType(), world, x, y, z) != null;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /**
     * The item on the belt at x y z whose centre is within reach (blocks) of the column cx, cz: change it with f
     * (null = leave it). Returns true when an item was changed.
     */
    static boolean changeItemUnder(World world, Store<EntityStore> store, int x, int y, int z, double cx, double cz,
                                   double reach, UnaryOperator<ItemStack> f) {
        try {
            ItemTransportComponent t = BlockModule.getComponent(ItemTransportComponent.getComponentType(), world, x, y, z);
            if (t == null || t.getItemControllers() == null) return false;
            for (ItemTransportComponent.ItemController c : t.getItemControllers()) {
                if (c == null || !c.isActive()) continue;
                Ref<EntityStore> e = c.getEntityRef(world);
                if (e == null || !e.isValid()) continue;
                ItemComponent ic = store.getComponent(e, ItemComponent.getComponentType());
                TransformComponent tf = store.getComponent(e, TransformComponent.getComponentType());
                if (ic == null || tf == null) continue;
                if (Math.abs(tf.getPosition().x() - cx) > reach || Math.abs(tf.getPosition().z() - cz) > reach) continue;
                ItemStack now = ic.getItemStack();
                ItemStack next = f.apply(now);
                if (next == null) continue;
                ic.setItemStack(next);
                ProcessingContainer pc = BlockModule.getComponent(ProcessingContainer.getComponentType(), world, x, y, z);
                if (pc != null && pc.getInputContainer() != null) pc.getInputContainer().setItemStackForSlot(c.getSlot(), next);
                return true;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Orbitech changed: the deployer just does nothing on belts
        }
        return false;
    }
}
