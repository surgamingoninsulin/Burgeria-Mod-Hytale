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
import dev.burgeria.counter.Stock;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Names;
import dev.burgeria.station.StationManager;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Burger Prep Station screen: the burger on the station (top first) with Undo / Clear, the order of the customer
 * at the nearest counter, and the ingredients you carry (click one to stack it). Layout: Burgeria/PrepStationPage.ui.
 */
public class PrepStationPage extends InteractiveCustomUIPage<PrepStationPage.Event> {

    public static final String LAYOUT = "Burgeria/PrepStationPage.ui";
    public static final String ROW = "Burgeria/IngredientRow.ui";

    public static final class Event {
        String action;
        String item;

        public static final BuilderCodec<Event> CODEC = BuilderCodec.builder(Event.class, Event::new)
                .append(new KeyedCodec<>("Action", Codec.STRING), (e, v) -> e.action = v, e -> e.action).add()
                .append(new KeyedCodec<>("Item", Codec.STRING), (e, v) -> e.item = v, e -> e.item).add()
                .build();
    }

    private final StationManager stations;
    private final CounterManager counters;
    private final BurgeriaData data;
    private final World world;
    private final int x, y, z;
    private String notice = "";

    public PrepStationPage(PlayerRef player, StationManager stations, CounterManager counters, BurgeriaData data, World world, int[] pos) {
        super(player, CustomPageLifetime.CanDismiss, Event.CODEC);
        this.stations = stations;
        this.counters = counters;
        this.data = data;
        this.world = world;
        this.x = pos[0];
        this.y = pos[1];
        this.z = pos[2];
    }

    /** Opens the page for a player (world thread). */
    public static void open(StationManager stations, CounterManager counters, BurgeriaData data, World world, int[] pos,
                            PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return;
        player.getPageManager().openCustomPage(ref, store, new PrepStationPage(playerRef, stations, counters, data, world, pos));
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#UndoButton", EventData.of("Action", "Undo"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#ClearButton", EventData.of("Action", "Clear"));
        fill(ref, store, cmd, events);
        PcLink.decorate(playerRef, ref, store, cmd, events);   // the PC window's X closes it
    }

    private void fill(Ref<EntityStore> ref, Store<EntityStore> store, UICommandBuilder cmd, UIEventBuilder events) {
        cmd.clear("#StackList").clear("#OrderList").clear("#StockList");
        cmd.set("#Notice.Text", notice);

        // the burger on the station
        List<String> stack = stations.prepLayers(world, x, y, z);
        cmd.set("#StackTitle.Text", "On the station (" + stack.size() + "/" + data.stations().prepMaxLayers + ", top first)");
        layers(cmd, "#StackList", stack);
        if (stack.isEmpty()) hint(cmd, "#StackList", "Empty - click your ingredients to stack, bottom bun first.");

        // the customer at the nearest counter
        CounterManager.NearOrder near = counters == null ? null
                : counters.orderNear(world, x + 0.5, y + 0.5, z + 0.5, data.stations().serveRange);
        if (near == null) {
            cmd.set("#OrderTitle.Text", "No counter nearby. Without a customer the Spatula packs the burger for yourself.");
        } else if (near.customer() == null) {
            cmd.set("#OrderTitle.Text", "Nobody at the counter right now.");
        } else if (!near.taken()) {
            cmd.set("#OrderTitle.Text", near.customer() + " is waiting: take the order at the counter first.");
        } else {
            cmd.set("#OrderTitle.Text", near.customer() + " wants (top first)");
            layers(cmd, "#OrderList", near.order());
        }

        // what the player carries that can go on a burger (the counter's menu first, else every layer item)
        Set<String> wanted = new HashSet<>();
        if (near != null) wanted.addAll(near.menu());
        if (near != null && near.taken()) wanted.addAll(near.order());
        if (wanted.isEmpty()) wanted.addAll(data.ingredients().keySet());
        Map<String, Integer> stock = Stock.count(ref, store, wanted);
        if (stock.isEmpty()) hint(cmd, "#StockList", "You carry no burger ingredients.");
        int k = 0;
        for (Map.Entry<String, Integer> e : stock.entrySet()) {
            row(cmd, "#StockList", k, e.getKey(), "x" + e.getValue());
            events.addEventBinding(CustomUIEventBindingType.Activating, "#StockList[" + k + "]",
                    new EventData().append("Action", "Stack").append("Item", e.getKey()), false);
            k++;
        }
    }

    private static void hint(UICommandBuilder cmd, String list, String text) {
        cmd.appendInline(list, "Label { Text: \"" + text + "\"; Style: (FontSize: 13, TextColor: #5a5040, Wrap: true); }");
    }

    /** Top layer first, numbered from the bottom. */
    private static void layers(UICommandBuilder cmd, String list, List<String> layers) {
        int row = 0;
        for (int i = layers.size() - 1; i >= 0; i--) row(cmd, list, row++, layers.get(i), "#" + (i + 1));
    }

    private static void row(UICommandBuilder cmd, String list, int index, String item, String info) {
        String sel = list + "[" + index + "]";
        cmd.append(list, ROW);
        cmd.set(sel + " #Icon.ItemId", item);
        cmd.set(sel + " #Name.Text", Names.item(item));
        cmd.set(sel + " #Info.Text", info);
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Event e) {
        if (e == null || e.action == null) return;
        if (PcLink.back(e.action, playerRef, ref, store)) return;
        notice = switch (e.action) {
            case "Undo" -> stations.prepUndo(world, x, y, z, ref, store);
            case "Clear" -> stations.prepClear(world, x, y, z, ref, store);
            case "Stack" -> e.item == null ? "" : stations.prepAdd(world, x, y, z, e.item, ref, store);
            default -> "";
        };
        UICommandBuilder cmd = new UICommandBuilder();
        UIEventBuilder events = new UIEventBuilder();
        fill(ref, store, cmd, events);
        sendUpdate(cmd, events, false);
    }
}
