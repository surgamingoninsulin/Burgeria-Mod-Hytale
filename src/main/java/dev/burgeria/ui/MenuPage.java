package dev.burgeria.ui;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.counter.CounterManager;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Names;
import dev.burgeria.game.OrderLogic;

import java.util.ArrayList;
import java.util.List;

/**
 * Menu editor: ingredients you may sell on the left, what the shop sells on the right.
 * Click an ingredient to select it, then press "Add >" (left side) or "< Remove" (right side).
 * Layout: Common/UI/Custom/Burgeria/MenuPage.ui, rows: MenuRow.ui.
 */
public class MenuPage extends InteractiveCustomUIPage<MenuPage.Event> {

    public static final String LAYOUT = "Burgeria/MenuPage.ui";
    public static final String ROW = "Burgeria/MenuRow.ui";

    public static final class Event {
        String action;
        String item;

        public static final BuilderCodec<Event> CODEC = BuilderCodec.builder(Event.class, Event::new)
                .append(new KeyedCodec<>("Action", Codec.STRING), (e, v) -> e.action = v, e -> e.action).add()
                .append(new KeyedCodec<>("Item", Codec.STRING), (e, v) -> e.item = v, e -> e.item).add()
                .build();
    }

    private final CounterManager manager;
    private final BurgeriaData data;
    private final World world;
    private final int[] pos;
    private String notice = "";
    /** The selected ingredient and the side it is on (true = on sale, right). */
    private String selected;
    private boolean selectedOnSale;

    public MenuPage(PlayerRef player, CounterManager manager, BurgeriaData data, World world, int[] pos) {
        super(player, CustomPageLifetime.CanDismiss, Event.CODEC);
        this.manager = manager;
        this.data = data;
        this.world = world;
        this.pos = pos;
    }

    public static void open(CounterManager manager, BurgeriaData data, World world, int[] pos,
                            PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return;
        player.getPageManager().openCustomPage(ref, store, new MenuPage(playerRef, manager, data, world, pos));
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#AddButton", EventData.of("Action", "Add"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#RemoveButton", EventData.of("Action", "Remove"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#CounterButton", EventData.of("Action", "Back"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#PriceDown", EventData.of("Action", "PriceDown"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#PriceUp", EventData.of("Action", "PriceUp"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#PriceReset", EventData.of("Action", "PriceReset"));
        fill(cmd, events);
        PcLink.decorate(playerRef, ref, store, cmd, events);
    }

    private void fill(UICommandBuilder cmd, UIEventBuilder events) {
        CounterManager.CounterView v = manager.view(world, pos[0], pos[1], pos[2]);
        if (v == null) {
            cmd.set("#Notice.Text", "This counter no longer exists.");
            return;
        }
        List<String> all = new ArrayList<>(), sale = new ArrayList<>(v.menu());
        int locked = 0;
        for (BurgeriaData.Ingredient ing : data.ingredients().values()) {
            if (sale.contains(ing.item())) continue;
            if (manager.licenses() != null && !manager.licenses().maySell(playerRef.getUuid(), ing.item())) locked++;
            else all.add(ing.item());
        }
        // forget a selection that moved or vanished
        if (selected != null && !(selectedOnSale ? sale : all).contains(selected)) selected = null;

        list(cmd, events, "#AllList", all, false);
        list(cmd, events, "#SaleList", sale, true);
        cmd.set("#AllTitle.Text", locked == 0 ? "Ingredients" : "Ingredients (" + locked + " locked: Licences app)");
        cmd.set("#SaleTitle.Text", "On sale (" + sale.size() + ")");
        String problem = OrderLogic.validateMenu(sale, data);
        cmd.set("#SaleInfo.Text", problem == null ? "Ready to open the shop." : problem);
        // 0.8.4: the selected item's price; customers who find the menu too dear walk out
        if (selected != null && selectedOnSale) {
            int pct = manager.markup(world, pos[0], pos[1], pos[2], selected);
            BurgeriaData.Ingredient ing = data.ingredient(selected);
            double base = ing == null ? 0 : ing.price();
            cmd.set("#PriceInfo.Text", Names.plain(selected) + ": " + pct + "%  (" + String.format(java.util.Locale.ROOT, "%.1f", base * pct / 100.0)
                    + " coins, base " + String.format(java.util.Locale.ROOT, "%.1f", base) + ")");
        } else cmd.set("#PriceInfo.Text", "Select an item on sale to set its price.");
        String help = selected == null ? "Click an ingredient to select it."
                : selectedOnSale ? Names.plain(selected) + " selected: press  < Remove  to stop selling it."
                : Names.plain(selected) + " selected: press  Add >  to sell it.";
        cmd.set("#Notice.Text", v.open() ? "The shop is open: close it on the counter screen to change the menu."
                : notice.isEmpty() ? help : notice + "  " + help);
    }

    private void list(UICommandBuilder cmd, UIEventBuilder events, String list, List<String> items, boolean onSale) {
        cmd.clear(list);
        for (int i = 0; i < items.size(); i++) {
            String item = items.get(i);
            String sel = list + "[" + i + "]";
            boolean picked = item.equals(selected) && selectedOnSale == onSale;
            cmd.append(list, ROW);
            cmd.set(sel + " #Icon.ItemId", item);
            cmd.set(sel + " #Name.Text", Names.item(item));
            int pct = onSale ? manager.markup(world, pos[0], pos[1], pos[2], item) : 100;
            String price = onSale && pct != 100 ? pct + "%  " : "";
            cmd.set(sel + " #Info.Text", price + (picked ? (onSale ? "< selected" : "selected >") : ""));
            cmd.set(sel + " #Mark.Visible", picked);
            events.addEventBinding(CustomUIEventBindingType.Activating, sel,
                    new EventData().append("Action", onSale ? "PickSale" : "PickAll").append("Item", item), false);
        }
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Event e) {
        if (e != null && PcLink.back(e.action, playerRef, ref, store)) return;
        if (e == null || e.action == null) return;
        int x = pos[0], y = pos[1], z = pos[2];
        switch (e.action) {
            case "Back" -> {
                CounterPage.open(manager, data, world, pos, playerRef, ref, store);
                return;
            }
            case "PickAll", "PickSale" -> {
                selected = e.item;
                selectedOnSale = e.action.equals("PickSale");
                notice = "";
            }
            case "Add" -> {
                if (selected == null || selectedOnSale) notice = "Select an ingredient on the left first.";
                else {
                    notice = manager.setOnMenu(world, x, y, z, selected, true, playerRef.getUuid());
                    selected = null;
                }
            }
            case "Remove" -> {
                if (selected == null || !selectedOnSale) notice = "Select an ingredient on the right first.";
                else {
                    notice = manager.setOnMenu(world, x, y, z, selected, false, playerRef.getUuid());
                    selected = null;
                }
            }
            case "PriceDown", "PriceUp", "PriceReset" -> {
                if (selected == null || !selectedOnSale) notice = "Select an item on sale (right) first.";
                else {
                    int now = manager.markup(world, x, y, z, selected);
                    int to = e.action.equals("PriceReset") ? 100 : now + (e.action.equals("PriceUp") ? 10 : -10);
                    String r = manager.setMarkup(world, x, y, z, selected, to, playerRef.getUuid());
                    notice = r != null ? r : "";
                }
            }
            default -> { }
        }
        UICommandBuilder cmd = new UICommandBuilder();
        UIEventBuilder events = new UIEventBuilder();
        fill(cmd, events);
        sendUpdate(cmd, events, false);
    }
}
