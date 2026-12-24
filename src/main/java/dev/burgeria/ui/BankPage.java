package dev.burgeria.ui;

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
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Bank;
import dev.burgeria.game.Coins;
import dev.burgeria.station.Sounds;

/** The BunBank ATM screen (Burgeria/Bank.ui): put coins on the bank card or take them off. */
public class BankPage extends InteractiveCustomUIPage<Book.Event> {

    public static final String LAYOUT = "Burgeria/Bank.ui";
    private static final String[] BUTTONS = {"D10", "D100", "D1000", "DAll", "W10", "W100", "W1000", "WAll"};

    private final BurgeriaData data;
    private final double x, y, z;
    private String status = "WELCOME";

    public BankPage(PlayerRef player, BurgeriaData data, double x, double y, double z) {
        super(player, CustomPageLifetime.CanDismiss, Book.Event.CODEC);
        this.data = data;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public static void open(PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store, BurgeriaData data,
                            int x, int y, int z) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null || Bank.get() == null) return;
        Sounds.at(store, Bank.SFX_CARD, x + 0.5, y + 1, z + 0.5, 1f);
        player.getPageManager().openCustomPage(ref, store, new BankPage(playerRef, data, x + 0.5, y + 1, z + 0.5));
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        for (String b : BUTTONS)
            events.addEventBinding(CustomUIEventBindingType.Activating, "#" + b, EventData.of("Action", b), false);
        fill(ref, cmd, store);
    }

    private void fill(Ref<EntityStore> ref, UICommandBuilder cmd, Store<EntityStore> store) {
        boolean card = Bank.hasCard(ref, store);
        cmd.set("#Status.Text", card ? status : "NO CARD");
        cmd.set("#Balance.Text", DayTicketPage.coins(Bank.get().balance(playerRef.getUuid())));
        cmd.set("#Carried.Text", DayTicketPage.coins(Coins.count(data, ref, store)));
        cmd.set("#NoCard.Visible", !card);
        cmd.set("#Moves.Visible", card);
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Book.Event e) {
        if (e == null || e.action == null) return;
        Bank bank = Bank.get();
        Sounds.at(store, Bank.SFX_BEEP, x, y, z, 1f);
        // 24-12-2026: no free card at the ATM any more: it is bought on the Manager PC (BunBank Online)
        if (Bank.hasCard(ref, store)) {
            boolean deposit = e.action.startsWith("D");
            String n = e.action.substring(1);
            long carried = Coins.count(data, ref, store), balance = bank.balance(playerRef.getUuid());
            long amount = "All".equals(n) ? (deposit ? carried : balance) : Long.parseLong(n);
            if (amount <= 0) status = "NOTHING TO MOVE";
            else if (deposit) {
                if (Coins.take(data, amount, ref, store)) {
                    bank.add(playerRef.getUuid(), amount);
                    status = "DEPOSITED " + DayTicketPage.coins(amount).toUpperCase();
                    Sounds.at(store, Bank.SFX_CASH, x, y, z, 1.1f);
                } else status = "NOT ENOUGH COINS";
            } else if (bank.add(playerRef.getUuid(), -amount)) {
                Coins.pay(data, amount, ref, store);
                status = "TAKE YOUR " + DayTicketPage.coins(amount).toUpperCase();
                Sounds.at(store, Bank.SFX_CASH, x, y, z, 1f);
            } else status = "BALANCE TOO LOW";
        }
        UICommandBuilder cmd = new UICommandBuilder();
        fill(ref, cmd, store);
        sendUpdate(cmd, false);
    }
}
