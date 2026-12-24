package dev.burgeria.ui;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Licenses;
import dev.burgeria.game.Names;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The Soup Recipe Book (Burgeria/SoupBookPage.ui): every Cooking Pot recipe from stations.json "pot".
 * A soup is unlocked when, for every ingredient it needs, you (or your team) own the licence of at least one of
 * the items that may go in. Unlocked soups come first; locked ones say which licence opens them.
 */
public class SoupBookPage extends InteractiveCustomUIPage<Book.Event> {

    public static final String LAYOUT = "Burgeria/SoupBookPage.ui";
    private static final int MAX_INPUTS = 4;

    private final Licenses licenses;
    private final BurgeriaData data;

    public SoupBookPage(PlayerRef player, Licenses licenses, BurgeriaData data) {
        super(player, CustomPageLifetime.CanDismiss, Book.Event.CODEC);
        this.licenses = licenses;
        this.data = data;
    }

    public static void open(Licenses licenses, BurgeriaData data, PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return;
        player.getPageManager().openCustomPage(ref, store, new SoupBookPage(playerRef, licenses, data));
    }

    /** {unlocked soups, all soups} for this player (the Manager PC's status window). */
    static int[] counts(Licenses licenses, BurgeriaData data, PlayerRef player) {
        SoupBookPage page = new SoupBookPage(player, licenses, data);
        int open = 0, all = 0;
        for (BurgeriaData.Pot pot : data.stations().pot) {
            all++;
            if (page.missing(player.getUuid(), pot).isEmpty()) open++;
        }
        return new int[]{open, all};
    }

    /** One recipe as shown: whether it is unlocked and, if not, the licences still missing. */
    private record Entry(BurgeriaData.Pot pot, List<String> missing) {
        boolean unlocked() { return missing.isEmpty(); }
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        BurgeriaData.Stations st = data.stations();
        cmd.set("#HowTo.Text", "Place a Cooking Pot on a Kitchen Stove. Use (E) the pot with each ingredient (raw or cut "
                + "both work), up to " + st.potSlots + ". As soon as the pot holds a recipe it starts to cook. When it is done, "
                + "Use (E) it with a Bowl to fill the bowl. An empty hand takes the last ingredient back out.");

        UUID me = playerRef.getUuid();
        List<Entry> entries = new ArrayList<>();
        for (BurgeriaData.Pot pot : st.pot) entries.add(new Entry(pot, missing(me, pot)));
        long open = entries.stream().filter(Entry::unlocked).count();
        cmd.set("#Summary.Text", open + " of " + entries.size() + " soups unlocked");
        cmd.set("#LeftFoot.Text", open == entries.size() ? "You know every soup. Bon appetit!"
                : "Buy licences in the Licences app to discover more soups.");

        // left page: the recipes you can cook; right page: the locked ones (stations.json order)
        cmd.clear("#Soups").clear("#LockedSoups");
        int left = 0, right = 0;
        for (Entry e : entries) {
            String list = e.unlocked() ? "#Soups" : "#LockedSoups";
            String sel = list + "[" + (e.unlocked() ? left++ : right++) + "]";
            cmd.append(list, "Burgeria/SoupRow.ui");
            BurgeriaData.Pot pot = e.pot();
            cmd.set(sel + " #Icon.ItemId", pot.output());
            cmd.set(sel + " #Name.Text", Names.plain(pot.output()));
            if (e.unlocked()) {
                cmd.set(sel + " #Recipe.Text", recipeText(pot));
                List<List<String>> in = pot.input();
                for (int k = 0; k < MAX_INPUTS; k++) {
                    boolean has = k < in.size() && !in.get(k).isEmpty();
                    if (has) cmd.set(sel + " #In" + k + ".ItemId", in.get(k).get(0));
                    else {
                        cmd.set(sel + " #Slot" + k + ".Visible", false);
                        if (k > 0) cmd.set(sel + " #Plus" + k + ".Visible", false);
                    }
                }
            } else {
                // locked: no recipe, only what unlocks it
                cmd.set(sel + " #Unlocked.Visible", false);
                cmd.set(sel + " #Locked.Visible", true);
                cmd.set(sel + " #RibbonOn.Visible", false);
                cmd.set(sel + " #RibbonOff.Visible", true);
                cmd.set(sel + " #Inputs.Visible", false);
                cmd.set(sel + " #Recipe.Text", "Unlock with the licence" + (e.missing().size() > 1 ? "s " : " ")
                        + String.join(" + ", e.missing()) + " to read this recipe.");
            }
        }
        if (left == 0) cmd.appendInline("#Soups", "Label { Text: \"No soups yet - see the right page.\"; Style: (FontSize: 13, TextColor: #7a5a3a, Wrap: true); }");
        if (right == 0) cmd.appendInline("#LockedSoups", "Label { Text: \"Nothing left to discover!\"; Style: (FontSize: 13, TextColor: #7a5a3a, Wrap: true); }");
        PcLink.decorate(playerRef, ref, store, cmd, events);
    }

    private static String recipeText(BurgeriaData.Pot pot) {
        StringBuilder sb = new StringBuilder();
        // identical ingredients are counted: "2x Tomato + Onion"
        List<List<String>> in = pot.input();
        Set<Integer> done = new java.util.HashSet<>();
        for (int k = 0; k < in.size(); k++) {
            if (done.contains(k)) continue;
            int n = 0;
            for (int j = k; j < in.size(); j++) {
                if (in.get(j).equals(in.get(k))) {
                    n++;
                    done.add(j);
                }
            }
            if (sb.length() > 0) sb.append(" + ");
            if (n > 1) sb.append(n).append("x ");
            sb.append(Names.plain(in.get(k).get(0)));
            if (in.get(k).size() > 1) sb.append(" (or ").append(Names.plain(in.get(k).get(1))).append(')');
        }
        sb.append("  =  ").append(pot.qty()).append("x ").append(Names.plain(pot.output()))
                .append("   |   cooks in ").append((int) pot.seconds()).append("s");
        return sb.toString();
    }

    /** Names of the licences still needed for this recipe (empty = unlocked). */
    private List<String> missing(UUID player, BurgeriaData.Pot pot) {
        Set<String> need = new LinkedHashSet<>();
        for (List<String> slot : pot.input()) {
            String firstLocked = null;
            boolean ok = false;
            for (String item : slot) {
                String lic = licenceOf(item);
                if (lic == null || licenses.owns(player, lic)) {
                    ok = true;
                    break;
                }
                if (firstLocked == null) firstLocked = lic;
            }
            if (!ok && firstLocked != null) {
                BurgeriaData.License l = data.license(firstLocked);
                need.add(l == null ? firstLocked : l.name());
            }
        }
        return new ArrayList<>(need);
    }

    /** The licence covering an item (BurgeriaData.licenceOf: ingredient, raw form, or the licences' keywords). */
    private String licenceOf(String item) {
        return data.licenceOf(item);
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Book.Event e) {
        if (e != null && PcLink.back(e.action, playerRef, ref, store)) return;
        // nothing to click
    }
}
