package dev.burgeria.ui;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Ads;
import dev.burgeria.game.Bank;
import dev.burgeria.game.Burgerias;
import dev.burgeria.game.Coins;

import java.util.List;
import java.util.UUID;

/**
 * Manager PC app "BunBank Online" (Burgeria/BunBankOnline.ui, 0.8.3): order bank cards (for yourself or your team)
 * and buy ads on Facebun, BunBun, Instabun, YouBun or in the Bunpapers. Moving coins on or off a card is only done at
 * a BunBank ATM block (BankPage). Everything is paid from the BunBank balance; the owner places ads.
 */
public class BunBankOnlinePage extends InteractiveCustomUIPage<Book.Event> {

    public static final String LAYOUT = "Burgeria/BunBankOnline.ui";
    public static final long CARD_PRICE = 25;

    private final BurgeriaData data;
    private Ads.Channel channel = Ads.Channel.FACEBUN;
    private int days = 3;
    private Ads.Offer offer = Ads.Offer.NONE;
    private String notice = "";

    public BunBankOnlinePage(PlayerRef player, BurgeriaData data) {
        super(player, CustomPageLifetime.CanDismiss, Book.Event.CODEC);
        this.data = data;
    }

    public static void open(PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store, BurgeriaData data) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null || Bank.get() == null || Ads.get() == null) return;
        player.getPageManager().openCustomPage(ref, store, new BunBankOnlinePage(playerRef, data));
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        for (String id : List.of("CardMe", "CardTeam", "Buy", "Refresh", "D1", "D3", "D7"))
            events.addEventBinding(CustomUIEventBindingType.Activating, "#" + id, EventData.of("Action", id), false);
        for (int i = 0; i < Ads.Channel.values().length; i++)
            events.addEventBinding(CustomUIEventBindingType.Activating, "#Ch" + i, EventData.of("Action", "Ch" + i), false);
        for (int i = 0; i < Ads.Offer.values().length; i++)
            events.addEventBinding(CustomUIEventBindingType.Activating, "#O" + i, EventData.of("Action", "O" + i), false);
        PcLink.decorate(playerRef, ref, store, cmd, events);
        fill(ref, cmd, store);
    }

    private Burgerias.Team team() {
        return Book.burgerias == null ? null : Book.burgerias.teamOf(playerRef.getUuid(), playerRef.getUsername());
    }

    private int hour(Store<EntityStore> store) {
        try {
            return store.getResource(WorldTimeResource.getResourceType()).getCurrentHour();
        } catch (RuntimeException e) {
            return 12;
        }
    }

    private void fill(Ref<EntityStore> ref, UICommandBuilder cmd, Store<EntityStore> store) {
        Bank bank = Bank.get();
        Ads ads = Ads.get();
        UUID me = playerRef.getUuid();
        Burgerias.Team team = team();
        int hour = hour(store);

        cmd.set("#Account.Text", playerRef.getUsername() + "  |  BunBank balance: " + Coins.format(bank.balance(me))
                + "  |  " + (Bank.hasCard(ref, store) ? "card: yes" : "card: none"));
        cmd.set("#Notice.Text", notice);
        cmd.set("#CardInfo.Text", "A BunBank card costs " + Coins.format(CARD_PRICE) + ", paid from your balance (or your"
                + " coins). Customers and staff with a card pay by card.");

        cmd.set("#Market.Text", String.format("Market now: %02d:00, %s (x%.2f). Prices change with demand and the time of day.",
                hour, Ads.timeWord(hour), Ads.timeFactor(hour)));
        double d = ads.demand(channel);
        cmd.set("#ChannelInfo.Text", channel.label + ": " + channel.about + ". " + Coins.format(channel.basePerDay)
                + " a day base, " + Ads.demandWord(d) + String.format(" (x%.2f), +%d%% customers.", d, Math.round(channel.boost * 100)));
        cmd.set("#Choice.Text", channel.label + ", " + days + (days == 1 ? " day" : " days") + ", " + offer.label);
        long price = ads.price(channel, days, offer, hour);
        String who = team == null ? "You need a Burgeria first (place a Burgeria Counter)."
                : !me.equals(team.owner()) ? "Only the owner of " + team.name() + " can place ads." : "";
        cmd.set("#Quote.Text", "Price: " + Coins.format(price) + (offer == Ads.Offer.NONE ? ""
                : "  (the offer draws " + Math.round(offer.extraBoost * 100) + "% more customers)") + (who.isEmpty() ? "" : "\n" + who));

        StringBuilder run = new StringBuilder();
        if (team != null) {
            for (Ads.Ad a : ads.active(team.id()))
                run.append(a.channel().label).append(" - ").append(a.offer().label).append(", ")
                        .append(a.daysLeft()).append(a.daysLeft() == 1 ? " day left\n" : " days left\n");
            if (run.length() > 0) run.append("Customers: +").append(Math.round(ads.boost(team.id()) * 100)).append("%");
        }
        cmd.set("#Running.Text", run.length() == 0 ? "No ads running." : run.toString());
    }

    /** Pays from the BunBank balance, else from carried coins. */
    private boolean pay(Ref<EntityStore> ref, Store<EntityStore> store, long amount) {
        if (Bank.get().add(playerRef.getUuid(), -amount)) return true;
        return Coins.take(data, amount, ref, store);
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Book.Event e) {
        if (e == null || e.action == null) return;
        if (PcLink.back(e.action, playerRef, ref, store)) return;
        String a = e.action;
        Ads ads = Ads.get();
        if (a.startsWith("Ch")) channel = Ads.Channel.values()[Integer.parseInt(a.substring(2))];
        else if (a.startsWith("O")) offer = Ads.Offer.values()[Integer.parseInt(a.substring(1))];
        else if (a.matches("D\\d")) days = Integer.parseInt(a.substring(1));
        else if ("Refresh".equals(a)) notice = "Prices refreshed.";
        else if ("CardMe".equals(a)) {
            if (Bank.hasCard(ref, store)) notice = "You already have a BunBank card.";
            else if (pay(ref, store, CARD_PRICE)) {
                Bank.giveCard(ref, store);
                notice = "Card ordered: it is in your inventory.";
                dev.burgeria.station.Sounds.preview(playerRef, store, Bank.SFX_CARD);
            } else notice = "Not enough on your balance or in your pockets (" + Coins.format(CARD_PRICE) + ").";
        } else if ("CardTeam".equals(a)) notice = cardsForTeam(ref, store);
        else if ("Buy".equals(a)) {
            Burgerias.Team team = team();
            if (team == null) notice = "You need a Burgeria first.";
            else if (!playerRef.getUuid().equals(team.owner())) notice = "Only the owner can place ads.";
            else {
                long price = ads.price(channel, days, offer, hour(store));
                if (Bank.get().add(playerRef.getUuid(), -price)) {
                    ads.start(team.id(), channel, offer, days);
                    notice = "Your ad runs on " + channel.label + " for " + days + (days == 1 ? " day" : " days")
                            + " (" + Coins.format(price) + "). More customers are on the way!";
                    dev.burgeria.station.Sounds.preview(playerRef, store, Bank.SFX_CASH);
                } else notice = "Your BunBank balance is too low (" + Coins.format(price)
                        + "). Put coins on your card at a BunBank ATM.";
            }
        }
        UICommandBuilder cmd = new UICommandBuilder();
        fill(ref, cmd, store);
        sendUpdate(cmd, false);
    }

    /** A card for every teammate in this world who has none, paid by you. */
    private String cardsForTeam(Ref<EntityStore> ref, Store<EntityStore> store) {
        if (Book.burgerias == null) return "No team.";
        java.util.Set<UUID> mates = Book.burgerias.teammates(playerRef.getUuid());
        World world = store.getExternalData().getWorld();
        int given = 0;
        for (PlayerRef p : world.getPlayerRefs()) {
            if (p.getUuid().equals(playerRef.getUuid()) || !mates.contains(p.getUuid())) continue;
            Ref<EntityStore> r = p.getReference();
            if (r == null || !r.isValid() || Bank.hasCard(r, store)) continue;
            if (!pay(ref, store, CARD_PRICE)) return given == 0 ? "Not enough coins for a card (" + Coins.format(CARD_PRICE) + ")."
                    : given + " card(s) sent; then the coins ran out.";
            Bank.giveCard(r, store);
            given++;
        }
        return given == 0 ? "Every teammate here already has a card (only players in this world get one)."
                : given + " card(s) sent to your team (" + Coins.format(CARD_PRICE * given) + ").";
    }
}
