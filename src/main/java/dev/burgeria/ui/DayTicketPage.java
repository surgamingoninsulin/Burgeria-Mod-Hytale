package dev.burgeria.ui;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.protocol.packets.interface_.NotificationStyle;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.NotificationUtil;
import dev.burgeria.counter.CounterManager;

/**
 * The end-of-day ticket (Burgeria/DayTicket.ui): a till receipt of what the shop earned, lost and paid during its
 * opening hours. Shown to the Burgeria's players near the counter when the opening hours end (or the shop is closed).
 * Continue keeps the shop open for the next day; Close shop closes it.
 */
public class DayTicketPage extends InteractiveCustomUIPage<Book.Event> {

    public static final String LAYOUT = "Burgeria/DayTicket.ui";

    /** One day's takings, copied off the counter before it starts the next day. */
    public record Ticket(int day, int firstOrder, int lastOrder, int arrived, int served, int perfect, int missed,
                         long missedValue, long earned, long underpaid, long paid, int licences, int repChange,
                         double rating, boolean shopOpen) {
        public long lost() { return missedValue + underpaid; }
        public long total() { return earned - lost() - paid; }
    }

    private final CounterManager manager;
    private final World world;
    private final int x, y, z;
    private final Ticket t;

    public DayTicketPage(PlayerRef player, CounterManager manager, World world, int x, int y, int z, Ticket ticket) {
        super(player, CustomPageLifetime.CanDismiss, Book.Event.CODEC);
        this.manager = manager;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.t = ticket;
    }

    public static void open(PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store, CounterManager manager,
                            World world, int x, int y, int z, Ticket ticket) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return;
        player.getPageManager().openCustomPage(ref, store, new DayTicketPage(playerRef, manager, world, x, y, z, ticket));
    }

    static String coins(long n) {
        return String.format("%,d coins", n);
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Continue", EventData.of("Action", "Continue"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#CloseShop", EventData.of("Action", "CloseShop"), false);

        cmd.set("#Sub.Text", t.arrived() == 0 ? "Day " + t.day() + "   ·   No orders"
                : String.format("Day %d   ·   Orders #%05d – #%05d", t.day(), t.firstOrder(), t.lastOrder()));
        cmd.set("#Sold #Qty.Text", t.served() + "x");
        cmd.set("#Sold #Amount.Text", "+" + coins(t.earned()));
        cmd.set("#Perfect #Qty.Text", t.perfect() + "x");
        cmd.set("#Missed #Qty.Text", t.missed() + "x");
        cmd.set("#Missed #Amount.Text", "-" + coins(t.missedValue()));
        cmd.set("#Mistakes #Amount.Text", "-" + coins(t.underpaid()));
        cmd.set("#Licences #Qty.Text", t.licences() + "x");
        cmd.set("#Licences #Amount.Text", "-" + coins(t.paid()));
        cmd.set("#Earned #Amount.Text", "+" + coins(t.earned()));
        cmd.set("#Lost #Amount.Text", "-" + coins(t.lost()));
        cmd.set("#Paid #Amount.Text", "-" + coins(t.paid()));
        long total = t.total();
        cmd.set("#Total #Plus.Visible", total >= 0);
        cmd.set("#Total #Minus.Visible", total < 0);
        cmd.set("#Total #Plus.Text", "+" + coins(total));
        cmd.set("#Total #Minus.Text", "-" + coins(-total));
        cmd.set("#Served #Value.Text", t.served() + " / " + t.arrived());
        double stars = Math.round(t.rating() * 2) / 2.0;
        for (int i = 0; i < 5; i++) {
            String s = "#Stars #S" + i;
            cmd.set(s + " #Full.Visible", stars >= i + 1);
            cmd.set(s + " #Half.Visible", stars >= i + 0.5 && stars < i + 1);
            cmd.set(s + " #Empty.Visible", stars < i + 0.5);
        }
        cmd.set("#Rating #Value.Text", t.served() == 0 ? "- / 5" : String.format("%.1f / 5", stars));
        cmd.set("#Reputation #Plus.Visible", t.repChange() >= 0);
        cmd.set("#Reputation #Minus.Visible", t.repChange() < 0);
        cmd.set("#Reputation #Plus.Text", "+" + t.repChange());
        cmd.set("#Reputation #Minus.Text", String.valueOf(t.repChange()));
        cmd.set("#TicketNo.Text", String.format("TICKET #%05d", t.day()));
        cmd.set("#CloseShop.Visible", t.shopOpen());
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Book.Event e) {
        if (e == null || e.action == null) return;
        if ("CloseShop".equals(e.action)) {
            String msg = manager.setOpen(world, x, y, z, false);
            try {
                NotificationUtil.sendNotification(playerRef.getPacketHandler(), Message.raw(msg), NotificationStyle.Default);
            } catch (RuntimeException ignored) {
                // went offline
            }
        }
        close();
    }
}
