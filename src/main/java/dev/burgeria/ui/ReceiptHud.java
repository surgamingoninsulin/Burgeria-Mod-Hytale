package dev.burgeria.ui;

import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.entities.player.hud.CustomUIHud;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import dev.burgeria.game.Names;

import java.util.List;

/**
 * The order receipt in the top-left corner (layout Burgeria/ReceiptHud.ui), shown by CounterManager to players
 * near an open counter. It reads like the burger itself: top bun first, bottom bun last, and every layer says how
 * the burger on your prep station matches it (OK, RAW = counts half, WRONG, NEXT).
 */
public class ReceiptHud extends CustomUIHud {

    public static final String KEY = "burgeria_receipt";

    /**
     * What to show. customer is null when nobody is at the counter (then waiting says why).
     * order and built are bottom layer first; keys[i] is what built[i] counts as, raw[i] whether it is raw.
     */
    public record Content(String customer, boolean orderTaken, List<String> order, List<String> built,
                          List<String> keys, List<Boolean> raw, String waiting) {}

    private Content content;

    public ReceiptHud(PlayerRef player, Content content) {
        super(player, KEY);
        this.content = content;
    }

    /** Replaces the receipt (sent as a full rebuild). */
    public void show(Content c) {
        this.content = c;
        UICommandBuilder cmd = new UICommandBuilder();
        build(cmd);
        update(true, cmd);
    }

    @Override
    protected void build(UICommandBuilder cmd) {
        cmd.append("Burgeria/ReceiptHud.ui");
        Content c = content;
        if (c.customer() == null) {
            cmd.set("#Title.Text", "Shop open");
            cmd.set("#Customer.Text", c.waiting());
            builtRows(cmd, c);
            cmd.set("#Footer.Text", c.built().isEmpty() ? "Prep station: Use (E) with ingredients" : "On your prep station");
            return;
        }
        if (!c.orderTaken()) {
            cmd.set("#Title.Text", "Customer waiting");
            cmd.set("#Customer.Text", c.customer() + " is ready to order");
            builtRows(cmd, c);
            cmd.set("#Footer.Text", "Spatula: Use (E) on the prep station");
            return;
        }
        cmd.set("#Title.Text", "Order receipt");
        cmd.set("#Customer.Text", "for " + c.customer());
        List<String> order = c.order(), keys = c.keys();
        int row = 0, done = 0, raw = 0;
        for (int i = order.size() - 1; i >= 0; i--) {   // top layer first: reads like the burger
            String state;
            String icon = order.get(i);
            if (i < keys.size()) {
                if (keys.get(i).equals(order.get(i))) {
                    state = c.raw().get(i) ? "RAW" : "OK";
                    icon = c.built().get(i);
                } else state = "WRONG";
            } else state = i == keys.size() ? "NEXT" : "";
            row(cmd, row++, "#" + (i + 1), icon, Names.item(order.get(i)), state);
        }
        for (int i = 0; i < Math.min(order.size(), keys.size()); i++) {
            if (keys.get(i).equals(order.get(i))) {
                done++;
                if (c.raw().get(i)) raw++;
            }
        }
        String foot;
        if (keys.size() > order.size()) foot = "Too many layers! Use (E) empty-handed to take one off.";
        else if (done == order.size() && keys.size() == order.size())
            foot = raw > 0 ? "Done - " + raw + " raw layer(s) pay half. Serve!" : "Perfect! Spatula on the prep station";
        else foot = done + " / " + order.size() + " layers - build from #1 up";
        cmd.set("#Footer.Text", foot);
    }

    /** No order yet: show what is on the prep station, top first. */
    private static void builtRows(UICommandBuilder cmd, Content c) {
        int row = 0;
        for (int i = c.built().size() - 1; i >= 0; i--) {
            row(cmd, row++, "#" + (i + 1), c.built().get(i), Names.item(c.built().get(i)), c.raw().get(i) ? "RAW" : "");
        }
    }

    private static void row(UICommandBuilder cmd, int row, String num, String icon, Message name, String state) {
        String sel = "#Lines[" + row + "]";
        cmd.append("#Lines", "Burgeria/ReceiptRow.ui");
        cmd.set(sel + " #Num.Text", num);
        cmd.set(sel + " #Icon.ItemId", icon);
        cmd.set(sel + " #Name.Text", name);
        cmd.set(sel + " #State.Text", state);
    }
}
