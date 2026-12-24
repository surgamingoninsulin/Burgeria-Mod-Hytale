package dev.burgeria.station;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import dev.burgeria.game.Names;

import java.util.Set;

/**
 * Burgeria's kitchen tools (Spatula, Knife, Tongs, the books, the Ponder Lens) are off-hand tools: they work from the
 * off-hand (utility) slot, so the main hand stays free for the food. Used from the main hand they only tell you to move
 * them. Their item JSON has "Utility": {"Usable": true} (content/items.json "offhand").
 */
public final class Hands {
    private Hands() {}

    public static final Set<String> TOOLS = Set.of("Burgeria_Spatula", "Burgeria_Knife", "Burgeria_Tongs",
            "Burgeria_Licence_Book");

    public static boolean isTool(String id) {
        return id != null && TOOLS.contains(id);
    }

    /** The item in the off-hand (utility) slot, or null. */
    public static String offhand(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity) {
        try {
            InventoryComponent.Utility u = accessor.getComponent(entity, InventoryComponent.Utility.getComponentType());
            ItemStack st = u == null ? null : u.getActiveItem();
            return st == null || st.isEmpty() ? null : st.getItemId();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The item in the main hand, or null. */
    public static String mainhand(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity) {
        try {
            ItemStack st = InventoryComponent.getItemInHand(accessor, entity);
            return st == null || st.isEmpty() ? null : st.getItemId();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * What a Use (E) works with: the main-hand item when it is not a tool (food to put down), else the tool in the
     * off-hand, else nothing. A tool in the main hand is not used (see mainHandTool).
     */
    public static String effective(String main, String off) {
        if (main != null && !isTool(main)) return main;
        return isTool(off) ? off : null;
    }

    /** The message for a tool used from the main hand, or null when the main hand holds no tool. */
    public static String mainHandTool(String main) {
        if (!isTool(main)) return null;
        return "Put the " + Names.plain(main) + " in your utility slot (select it with Z): Burgeria tools only work from there.";
    }

    /**
     * For a tool's own interaction (Secondary, Primary): true when it was used from the main hand (and so must not
     * work); the off-hand holding the same tool counts as the off-hand.
     */
    public static boolean fromMainHand(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, String tool) {
        return tool.equals(mainhand(accessor, entity)) && !tool.equals(offhand(accessor, entity));
    }
}
