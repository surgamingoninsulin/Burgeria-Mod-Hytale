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
import dev.burgeria.game.Coins;

import java.util.List;

/**
 * Licence Book, Ranking tab (Burgeria/RankingPage.ui): the richest players on the server (coins earned by serving)
 * and the best rated Burgerias (average of their customers' reviews).
 */
public class RankingPage extends InteractiveCustomUIPage<Book.Event> {

    public static final String LAYOUT = "Burgeria/RankingPage.ui";
    private static final int SHOW = 25;

    public RankingPage(PlayerRef player) {
        super(player, CustomPageLifetime.CanDismiss, Book.Event.CODEC);
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        Book.bindTabs(events, "Value");
        fill(cmd);
        PcLink.decorate(playerRef, ref, store, cmd, events);
    }

    private void fill(UICommandBuilder cmd) {
        Burgerias b = Book.burgerias;
        Burgerias.Team mine = b.teamOf(playerRef.getUuid(), playerRef.getUsername());

        cmd.clear("#Richest");
        List<Burgerias.Player> rich = b.richest(SHOW);
        int i = 0;
        for (Burgerias.Player p : rich) {
            boolean me = p.id().equals(playerRef.getUuid());
            Book.row(cmd, "#Richest", i, (i + 1) + ". " + p.name() + (me ? "  (you)" : ""),
                    Coins.format(p.earned()) + "  -  " + p.served() + " served");
            i++;
        }
        if (rich.isEmpty()) Book.row(cmd, "#Richest", 0, "Nobody has served a burger yet.", "");

        cmd.clear("#Rated");
        List<Burgerias.Team> rated = b.bestRated(SHOW);
        int myRank = 0;
        i = 0;
        for (Burgerias.Team t : rated) {
            boolean me = t.id().equals(mine.id());
            if (me) myRank = i + 1;
            Book.row(cmd, "#Rated", i, (i + 1) + ". " + t.name() + (me ? "  (yours)" : ""),
                    Burgerias.stars(t.rating()) + "  " + String.format("%.1f", t.rating()) + "  (" + t.reviews().size() + " reviews)");
            i++;
        }
        if (rated.isEmpty()) Book.row(cmd, "#Rated", 0, "No reviews yet - serve some customers!", "");

        String rank = myRank > 0 ? "rated #" + myRank : mine.reviews().isEmpty() ? "no reviews yet" : "not in the top " + SHOW;
        cmd.set("#Mine.Text", mine.name() + "  -  " + rank + "  -  earned " + Coins.format(mine.earned())
                + "  -  " + mine.served() + " burgers served");
        cmd.set("#Notice.Text", "Ranking of everyone running a Burgeria on this server.");
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Book.Event e) {
        if (e != null && PcLink.back(e.action, playerRef, ref, store)) return;
        if (e == null || e.action == null) return;
        if ("Tab".equals(e.action)) {
            Book.open(e.value, playerRef, ref, store);
            return;
        }
        UICommandBuilder cmd = new UICommandBuilder();
        fill(cmd);
        sendUpdate(cmd, new UIEventBuilder(), false);
    }
}
