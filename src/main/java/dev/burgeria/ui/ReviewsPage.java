package dev.burgeria.ui;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.game.Burgerias;

import java.util.List;

/**
 * Licence Book, Reviews tab (Burgeria/ReviewsPage.ui): what customers wrote after being served at your Burgeria,
 * newest first. Each review is Good, Meh or Bad; the Burgeria's rating is their average.
 */
public class ReviewsPage extends InteractiveCustomUIPage<Book.Event> {

    public static final String LAYOUT = "Burgeria/ReviewsPage.ui";

    /** 0.8.4 filters: All, S1..S5 (that many stars) or a mood. */
    static final String[] FILTERS = {"All", "S5", "S4", "S3", "S2", "S1", "Good", "Meh", "Bad"};
    private String filter = "All";

    public ReviewsPage(PlayerRef player) {
        super(player, CustomPageLifetime.CanDismiss, Book.Event.CODEC);
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        Book.bindTabs(events, "Value");
        for (String f : FILTERS)
            events.addEventBinding(com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType.Activating, "#F" + f,
                    new com.hypixel.hytale.server.core.ui.builder.EventData().append("Action", "Filter").append("Value", f), false);
        fill(cmd);
        PcLink.decorate(playerRef, ref, store, cmd, events);
    }

    private void fill(UICommandBuilder cmd) {
        Burgerias.Team t = Book.burgerias.teamOf(playerRef.getUuid(), playerRef.getUsername());
        List<Burgerias.Review> reviews = t.reviews();
        cmd.set("#Summary.Text", t.name() + "   " + (reviews.isEmpty() ? "no rating yet"
                : Burgerias.stars(t.rating()) + "  " + String.format("%.1f", t.rating()) + " / 5"));
        cmd.set("#Counts.Text", t.count(Burgerias.Mood.GOOD) + " good  -  " + t.count(Burgerias.Mood.MEH) + " meh  -  "
                + t.count(Burgerias.Mood.BAD) + " bad      (the last " + Burgerias.KEEP_REVIEWS + " reviews count; "
                + t.served() + " burgers served in total)");
        cmd.clear("#Reviews");
        List<Burgerias.Review> shown = new java.util.ArrayList<>();
        for (Burgerias.Review r : reviews) if (matches(r)) shown.add(r);
        // three cards to a row
        for (int row = 0; row * 3 < shown.size(); row++) {
            cmd.append("#Reviews", "Burgeria/ReviewCards.ui");
            for (int c = 0; c < 3; c++) {
                String sel = "#Reviews[" + row + "] #C" + c;
                int i = row * 3 + c;
                if (i >= shown.size()) {
                    cmd.set(sel + ".Visible", false);
                    continue;
                }
                Burgerias.Review r = shown.get(i);
                int stars = stars(r);
                cmd.set(sel + " #Name.Text", r.customer());
                cmd.set(sel + " #Good.Visible", r.mood() == Burgerias.Mood.GOOD);
                cmd.set(sel + " #Meh.Visible", r.mood() == Burgerias.Mood.MEH);
                cmd.set(sel + " #Bad.Visible", r.mood() == Burgerias.Mood.BAD);
                for (int k = 1; k <= 5; k++) cmd.set(sel + " #S" + k + " #On.Visible", k <= stars);
                cmd.set(sel + " #Pct.Text", r.score() + "%");
                cmd.set(sel + " #Text.Text", "\"" + r.text() + "\"");
                cmd.set(sel + " #Foot.Text", "served by " + r.servedBy() + "  -  " + Book.ago(r.time()));
            }
        }
        cmd.set("#Counts.Text", t.count(Burgerias.Mood.GOOD) + " good  -  " + t.count(Burgerias.Mood.MEH) + " meh  -  "
                + t.count(Burgerias.Mood.BAD) + " bad      Showing: " + label(filter) + " (" + shown.size() + ")");
        cmd.set("#Notice.Text", reviews.isEmpty() ? "No reviews yet. Serve customers and they will tell you what they think."
                : "Good = 75% or better, Meh = 50-74%, Bad = below 50%. Cut and grill your ingredients for better reviews.");
    }

    /** 1..5 stars from the customer's score (a walk-out scores 0: one star). */
    static int stars(Burgerias.Review r) {
        return Math.max(1, Math.min(5, (int) Math.round(r.score() / 20.0)));
    }

    private boolean matches(Burgerias.Review r) {
        if (filter.startsWith("S")) return stars(r) == filter.charAt(1) - '0';
        if ("All".equals(filter)) return true;
        return r.mood().label.equalsIgnoreCase(filter);
    }

    private static String label(String f) {
        return f.startsWith("S") ? f.substring(1) + (f.equals("S1") ? " star" : " stars") : f.equals("All") ? "all reviews" : f;
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Book.Event e) {
        if (e != null && PcLink.back(e.action, playerRef, ref, store)) return;
        if (e == null || e.action == null) return;
        if ("Filter".equals(e.action) && e.value != null) filter = e.value;
        if ("Tab".equals(e.action)) {
            Book.open(e.value, playerRef, ref, store);
            return;
        }
        UICommandBuilder cmd = new UICommandBuilder();
        fill(cmd);
        sendUpdate(cmd, new UIEventBuilder(), false);
    }
}
