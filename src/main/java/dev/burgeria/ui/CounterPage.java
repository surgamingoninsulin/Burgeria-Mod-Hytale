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

import java.util.List;

/**
 * The Burger Counter screen: edit the menu, open/close the shop, take orders and serve the burger carried
 * from the prep station. Layout: Common/UI/Custom/Burgeria/CounterPage.ui.
 */
public class CounterPage extends InteractiveCustomUIPage<CounterPage.Event> implements CounterManager.Watcher {

    public static final String LAYOUT = "Burgeria/CounterPage.ui";
    public static final String ROW = "Burgeria/IngredientRow.ui";

    /** What a click sends back: an action and, for list rows, the item id. */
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
    private final int x, y, z;
    private int seenVersion = -2;
    private String notice = "";

    public CounterPage(PlayerRef player, CounterManager manager, BurgeriaData data, World world, int[] pos) {
        super(player, CustomPageLifetime.CanDismiss, Event.CODEC);
        this.manager = manager;
        this.data = data;
        this.world = world;
        this.x = pos[0];
        this.y = pos[1];
        this.z = pos[2];
    }

    /** Opens the page for a player (world thread). */
    public static void open(CounterManager manager, BurgeriaData data, World world, int[] pos,
                            PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return;
        player.getPageManager().openCustomPage(ref, store, new CounterPage(playerRef, manager, data, world, pos));
    }

    // ---- building -------------------------------------------------------------------------

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#ShopButton", EventData.of("Action", "Shop"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#CustomerButton", EventData.of("Action", "Customer"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#MenuButton", EventData.of("Action", "EditMenu"));
        events.addEventBinding(CustomUIEventBindingType.Activating, "#TabSettings", EventData.of("Action", "TabSettings"));
        fill(ref, store, cmd, events);
        PcLink.decorate(playerRef, ref, store, cmd, events);
        manager.watch(this);
    }

    private void fill(Ref<EntityStore> ref, Store<EntityStore> store, UICommandBuilder cmd, UIEventBuilder events) {
        cmd.clear("#MenuList").clear("#OrderList");
        CounterManager.CounterView v = manager.view(world, x, y, z);
        seenVersion = manager.version(world, x, y, z);
        if (v == null) {
            cmd.set("#Status.Text", "This counter no longer exists.");
            cmd.set("#Notice.Text", "");
            return;
        }
        BurgeriaData.Settings s = data.settings();
        boolean hours = v.hour() >= s.openHour && v.hour() < s.lastSpawnHour;
        cmd.set("#Status.Text", (v.open() ? "OPEN" : "CLOSED") + "   |   Hour " + v.hour() + " (customers " + s.openHour + "-"
                + s.lastSpawnHour + ", closes " + s.closeHour + ")" + (v.open() && !hours ? " - outside opening hours" : "")
                + "   |   " + OrderLogic.reputationText(v.reputation()) + "   |   " + OrderLogic.trendText());
        cmd.set("#Notice.Text", notice);
        cmd.set("#ShopButton.Text", v.open() ? "Close shop" : "Open shop");

        // menu: what the shop sells (edited in the separate menu window)
        cmd.set("#MenuTitle.Text", "On the menu (" + v.menu().size() + ")");
        cmd.set("#MenuButton.Text", v.open() ? "Close the shop to edit" : "Edit menu");
        int i = 0;
        for (String item : v.menu()) {
            BurgeriaData.Ingredient ing = data.ingredient(item);
            row(cmd, "#MenuList", i++, item, ing == null ? "?" : ing.type().name().toLowerCase() + " - ch." + ing.chapter());
        }
        if (v.menu().isEmpty()) {
            cmd.appendInline("#MenuList", "Label { Text: \"Nothing yet - press Edit menu.\"; Style: (FontSize: 13, TextColor: #5a5040); }");
        }

        // customer + order
        List<String> burger = manager.burgerForCounter(world, x, y, z);
        boolean ready = burger.size() >= 2;
        if (v.customer() == null) {
            String why = v.problem() != null ? v.problem() : v.queue() > 0 ? v.queue() + " on the way..." : "Waiting for the next customer...";
            cmd.set("#CustomerTitle.Text", why);
            cmd.set("#CustomerButton.Visible", false);
        } else if (!v.orderTaken()) {
            cmd.set("#CustomerTitle.Text", v.customer() + " is ready to order");
            cmd.set("#CustomerButton.Text", "Take order");
            cmd.set("#CustomerButton.Visible", true);
        } else {
            cmd.set("#CustomerTitle.Text", v.customer() + " wants (top first)");
            cmd.set("#CustomerButton.Text", ready ? "Serve burger" : "Build the burger on the prep station first");
            cmd.set("#CustomerButton.Visible", true);
            layers(cmd, "#OrderList", v.order());
        }

        // the burger being built on the nearest prep station
        cmd.clear("#StackList");
        layers(cmd, "#StackList", burger);
        cmd.set("#StackInfo.Text", burger.isEmpty() ? "Nothing on the prep station yet."
                : burger.size() + " layer" + (burger.size() == 1 ? "" : "s") + (ready ? " - ready to serve." : " - add more."));
    }

    /** Top layer first, numbered from the bottom like the original pack's order slips. */
    private void layers(UICommandBuilder cmd, String list, List<String> layers) {
        int row = 0;
        for (int i = layers.size() - 1; i >= 0; i--) {
            row(cmd, list, row++, layers.get(i), "#" + (i + 1));
        }
    }

    private static void row(UICommandBuilder cmd, String list, int index, String item, String info) {
        String sel = list + "[" + index + "]";
        cmd.append(list, ROW);
        cmd.set(sel + " #Icon.ItemId", item);
        cmd.set(sel + " #Name.Text", Names.item(item));
        cmd.set(sel + " #Info.Text", info);
    }

    // ---- events ---------------------------------------------------------------------------

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Event e) {
        if (e == null || e.action == null) return;
        if (PcLink.ACTION.equals(e.action)) manager.unwatch(this);
        if (PcLink.back(e.action, playerRef, ref, store)) return;
        CounterManager.CounterView v = manager.view(world, x, y, z);
        if (v == null) {
            close();
            return;
        }
        // only the Burgeria that runs this counter (its team) may work it
        String denied = switch (e.action) {
            case "Shop", "EditMenu" -> manager.access(world, x, y, z, playerRef.getUuid(), playerRef.getUsername());
            default -> null;
        };
        if (denied != null) {
            notice = denied;
            refresh(ref, store);
            return;
        }
        notice = switch (e.action) {
            case "Shop" -> {
                boolean closing = v.open();
                CounterManager.OpenResult result = manager.setOpenDetailed(world, x, y, z, !closing);
                if (closing && result.ticketShown()) {
                    // endDay() already opened the ticket page for the Burgeria's players: don't redraw this page over it.
                    manager.unwatch(this);
                    yield null;
                }
                yield result.message();
            }
            case "Customer" -> {
                CounterManager.Action r = manager.customerAction(world, x, y, z, playerRef, ref, store);
                if (r.served())
                    dev.burgeria.station.Sounds.at(store, r.card() ? dev.burgeria.game.Bank.SFX_CARD : dev.burgeria.counter.CounterUseInteraction.KACHING, x + 0.5, y + 1, z + 0.5, 1f);
                yield r.message();
            }
            case "TabSettings" -> {
                manager.unwatch(this);
                SettingsPage.open(manager, data, world, new int[]{x, y, z}, playerRef, ref, store);
                yield null;
            }
            case "EditMenu" -> {
                if (v.open()) yield "Close the shop before changing the menu.";
                manager.unwatch(this);
                MenuPage.open(manager, data, world, new int[]{x, y, z}, playerRef, ref, store);
                yield null;
            }
            default -> "";
        };
        if (notice == null) return; // another page took over
        refresh(ref, store);
    }

    private void refresh(Ref<EntityStore> ref, Store<EntityStore> store) {
        UICommandBuilder cmd = new UICommandBuilder();
        UIEventBuilder events = new UIEventBuilder();
        fill(ref, store, cmd, events);
        sendUpdate(cmd, events, false);
    }

    @Override
    public void onDismiss(Ref<EntityStore> ref, Store<EntityStore> store) {
        manager.unwatch(this);
    }

    // ---- CounterManager.Watcher (redraw when customers move, etc.) ---------------------------

    @Override
    public String worldName() { return world.getName(); }

    @Override
    public int[] counterPos() { return new int[]{x, y, z}; }

    @Override
    public int seenVersion() { return seenVersion; }

    @Override
    public void redraw() {
        Ref<EntityStore> ref = playerRef.getReference();
        if (ref == null || !ref.isValid()) {
            manager.unwatch(this);
            return;
        }
        refresh(ref, world.getEntityStore().getStore());
    }
}
