package dev.burgeria.game;

import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.inventory.ItemStack;

import java.util.List;

/** Display helpers: chat uses the game's translated item names, nameplates use a readable id. */
public final class Names {
    private Names() {}

    private static final String[] PREFIXES = {"Burgeria_", "Food_", "Plant_Crop_", "Plant_Fruit_", "Ingredient_"};

    /** "Plant_Crop_Onion_Item" -> "Onion", "Burgeria_Cheese_Slice" -> "Cheese Slice". */
    public static String plain(String itemId) {
        String s = itemId;
        for (String p : PREFIXES) if (s.startsWith(p)) { s = s.substring(p.length()); break; }
        if (s.endsWith("_Item")) s = s.substring(0, s.length() - 5);
        return s.replace('_', ' ');
    }

    public static Message item(String itemId) {
        try {
            Message m = new ItemStack(itemId, 1).getDisplayName();
            if (m != null) return m;
        } catch (RuntimeException ignored) {
            // unknown item id in a data file: fall back to the id
        }
        return Message.raw(plain(itemId));
    }

    /** Multi-line chat listing, top layer first (how you read a burger). */
    public static Message burger(String title, List<String> layers) {
        Message m = Message.raw(title);
        for (int i = layers.size() - 1; i >= 0; i--) {
            m.insert(Message.raw("\n  " + (layers.size() - i) + ". ")).insert(item(layers.get(i)));
        }
        return m;
    }

    /** One-line nameplate text, bottom to top. */
    public static String burgerLine(List<String> layers) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < layers.size(); i++) {
            if (i > 0) b.append(" > ");
            b.append(plain(layers.get(i)));
        }
        return b.toString();
    }
}
