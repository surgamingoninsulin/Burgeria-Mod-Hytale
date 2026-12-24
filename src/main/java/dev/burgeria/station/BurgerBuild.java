package dev.burgeria.station;

import com.hypixel.hytale.server.core.inventory.ItemStack;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonString;
import org.bson.BsonValue;

import java.util.ArrayList;
import java.util.List;

/**
 * A burger that leaves a station as an item (picked off a Depot, built on a belt by Deployers): the item
 * Burgeria_Burger_Build carries its layers, bottom first, in its metadata, so a Food Warmer, Prep Station or Depot
 * takes it back as the same burger and the counter scores it like one built by hand.
 */
final class BurgerBuild {
    private BurgerBuild() {}

    static final String ITEM = "Burgeria_Burger_Build";
    private static final String KEY = "BurgeriaLayers";

    /** The item for a burger with these layers. */
    static ItemStack stack(List<String> layers) {
        BsonArray a = new BsonArray();
        for (String l : layers) a.add(new BsonString(l));
        return new ItemStack(ITEM, 1).withMetadata(KEY, a);
    }

    /** The layers of a Burger in the Making (empty when it is not one or has none). */
    static List<String> layers(ItemStack s) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty() || !ITEM.equals(s.getItemId())) return out;
        BsonDocument m = s.getMetadata();
        BsonValue v = m == null ? null : m.get(KEY);
        if (v != null && v.isArray()) for (BsonValue e : v.asArray()) if (e.isString()) out.add(e.asString().getValue());
        return out;
    }

    /** A finished burger has a top bun on it: nothing more goes on. */
    static boolean finished(List<String> layers) {
        return !layers.isEmpty() && layers.get(layers.size() - 1).contains("Bun_Top");
    }
}
