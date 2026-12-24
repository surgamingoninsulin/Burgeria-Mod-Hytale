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
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.counter.CounterManager;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Bank;
import dev.burgeria.game.Coins;
import dev.burgeria.game.Names;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 0.8.5 Manager PC "Shop": the Burgeria supplier. Lists the raw ingredients behind every ingredient your licences let
 * you sell (bread for buns, tomatoes for tomato slices, ...) and sells them in stacks of 16 or 64 at a steep price
 * (MARKUP times the ingredient's base price an item), paid from your BunBank balance only. Harvesting and growing
 * them yourself stays free, so buying eats into the day's profit. (0.8.5: no "Counter screen" button any more; Open / Close
 * shop is in My Burgeria on the PC desktop). Layout: Burgeria/SupplierPage.ui, rows: MenuRow.ui.
 */
public class SupplierPage extends InteractiveCustomUIPage<SupplierPage.Event> {

    public static final String LAYOUT = "Burgeria/SupplierPage.ui";
    public static final String ROW = "Burgeria/MenuRow.ui";
    /** Price an item = base ingredient price x this (steep on purpose: farming is the cheap way). */
    public static final double MARKUP = 3.0;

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
    private final int[] counter;
    private String notice = "";
    private String selected;

    public SupplierPage(PlayerRef player, CounterManager manager, BurgeriaData data, World world, int[] counter) {
        super(player, CustomPageLifetime.CanDismiss, Event.CODEC);
        this.manager = manager;
        this.data = data;
        this.world = world;
        this.counter = counter;
    }

    public static void open(CounterManager manager, BurgeriaData data, World world, int[] counter,
                            PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return;
        player.getPageManager().openCustomPage(ref, store, new SupplierPage(playerRef, manager, data, world, counter));
    }

    /** Raw item -> price an item, for everything the player's licences cover. */
    private Map<String, Double> stock() {
        Map<String, Double> out = new LinkedHashMap<>();
        for (BurgeriaData.Ingredient ing : data.ingredients().values()) {
            if (manager != null && manager.licenses() != null && !manager.licenses().maySell(playerRef.getUuid(), ing.item())) continue;
            double each = Math.max(0.5, ing.price()) * MARKUP;
            List<String> raw = ing.raw() == null || ing.raw().isEmpty()
                    ? (ing.item().startsWith("Burgeria_") ? List.of() : List.of(ing.item())) : ing.raw();
            for (String r : raw) if (unprocessed(r)) out.merge(r, each, Math::min);
        }
        return out;
    }

    /**
     * 0.8.5: the supplier sells only raw, unprocessed goods: nothing a Cutting Table makes (patties, fillets, slices,
     * rings) and nothing cooked or grilled. You process them in your own kitchen.
     */
    private boolean unprocessed(String item) {
        if (item.contains("Grilled") || item.contains("Cooked") || item.contains("Fried")) return false;
        for (BurgeriaData.Cut cut : data.stations().cutting.values())
            for (Map.Entry<String, Integer> o : cut.output()) if (o.getKey().equals(item)) return false;
        return true;
    }

    private static long priceFor(double each, int qty) {
        return (long) Math.ceil(each * qty);
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Buy16", EventData.of("Action", "Buy16"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Buy64", EventData.of("Action", "Buy64"));
        fill(cmd, events);
        PcLink.decorate(playerRef, ref, store, cmd, events);
    }

    private void fill(UICommandBuilder cmd, UIEventBuilder events) {
        Map<String, Double> stock = stock();
        if (selected != null && !stock.containsKey(selected)) selected = null;
        cmd.clear("#ItemList");
        List<String> items = new ArrayList<>(stock.keySet());
        for (int i = 0; i < items.size(); i++) {
            String item = items.get(i);
            String sel = "#ItemList[" + i + "]";
            boolean picked = item.equals(selected);
            cmd.append("#ItemList", ROW);
            cmd.set(sel + " #Icon.ItemId", item);
            cmd.set(sel + " #Name.Text", Names.item(item));
            double each = stock.get(item);
            cmd.set(sel + " #Info.Text", "16 for " + Coins.format(priceFor(each, 16)) + "   64 for "
                    + Coins.format(priceFor(each, 64)) + (picked ? "   < selected" : ""));
            cmd.set(sel + " #Mark.Visible", picked);
            events.addEventBinding(CustomUIEventBindingType.Activating, sel,
                    new EventData().append("Action", "Pick").append("Item", item), false);
        }
        cmd.set("#ListTitle.Text", "Raw ingredients (" + items.size() + ")  -  growing and harvesting them yourself is free");
        cmd.set("#Balance.Text", "BunBank balance: " + Coins.format(Bank.get().balance(playerRef.getUuid())));
        String help = selected == null ? "Click an ingredient, then Buy 16 or Buy 64. Paid from your BunBank balance."
                : Names.plain(selected) + " selected.";
        cmd.set("#Notice.Text", notice.isEmpty() ? help : notice);
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Event e) {
        if (e != null && PcLink.back(e.action, playerRef, ref, store)) return;
        if (e == null || e.action == null) return;
        switch (e.action) {
            case "Pick" -> {
                selected = e.item;
                notice = "";
            }
            case "Buy16", "Buy64" -> {
                Double each = selected == null ? null : stock().get(selected);
                if (each == null) notice = "Click an ingredient first.";
                else {
                    int qty = e.action.equals("Buy16") ? 16 : 64;
                    long price = priceFor(each, qty);
                    if (Bank.get().add(playerRef.getUuid(), -price)) {
                        Player.giveItem(new ItemStack(selected, qty), ref, store);
                        notice = "Bought " + qty + " " + Names.plain(selected) + " for " + Coins.format(price) + ".";
                        dev.burgeria.station.Sounds.preview(playerRef, store, Bank.SFX_CASH);
                    } else notice = "Your BunBank balance is too low (" + Coins.format(price)
                            + "). Put coins on your card at a BunBank ATM.";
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
