package dev.burgeria.ui;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Burgerias;
import dev.burgeria.game.Licenses;

/**
 * The Licence Book's tabs: Licences (LicencePage), Ranking (RankingPage), Reviews (ReviewsPage) and Multiplayer
 * (TeamPage). Every page has the same tab bar (tools/make_book_ui.py); a click opens the other page.
 */
public final class Book {
    private Book() {}

    public static final String LICENCES = "Licences", RANKING = "Ranking", REVIEWS = "Reviews", TEAM = "Team";

    static Licenses licenses;
    static Burgerias burgerias;
    static BurgeriaData data;

    public static void bind(Licenses l, Burgerias b, BurgeriaData d) {
        licenses = l;
        burgerias = b;
        data = d;
    }

    /** Binds the tab buttons; a click sends Action=Tab and the tab name under `key`. */
    static void bindTabs(UIEventBuilder events, String key) {
        for (String tab : new String[]{LICENCES, RANKING, REVIEWS, TEAM}) {
            events.addEventBinding(CustomUIEventBindingType.Activating, "#Tab" + tab,
                    new EventData().append("Action", "Tab").append(key, tab), false);
        }
    }

    /** Opens a tab of the book. */
    public static void open(String tab, PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null || data == null) return;
        InteractiveCustomUIPage<?> page = switch (tab == null ? LICENCES : tab) {
            case RANKING -> new RankingPage(playerRef);
            case REVIEWS -> new ReviewsPage(playerRef);
            case TEAM -> new TeamPage(playerRef);
            default -> new LicencePage(playerRef, licenses, data);
        };
        player.getPageManager().openCustomPage(ref, store, page);
    }

    /** The event of the Ranking / Reviews / Multiplayer pages: an action and one value. */
    public static final class Event {
        String action;
        String value;

        public static final BuilderCodec<Event> CODEC = BuilderCodec.builder(Event.class, Event::new)
                .append(new KeyedCodec<>("Action", Codec.STRING), (e, v) -> e.action = v, e -> e.action).add()
                .append(new KeyedCodec<>("Value", Codec.STRING), (e, v) -> e.value = v, e -> e.value).add()
                .build();
    }

    /** "5 min ago", "3 h ago", "2 days ago". */
    static String ago(long time) {
        long s = Math.max(0, (System.currentTimeMillis() - time) / 1000);
        if (s < 60) return "just now";
        if (s < 3600) return (s / 60) + " min ago";
        if (s < 86400) return (s / 3600) + " h ago";
        long d = s / 86400;
        return d + (d == 1 ? " day ago" : " days ago");
    }

    /** One line in a PlayerRow list (name on the left, info on the right). */
    static void row(UICommandBuilder cmd, String list, int i, String name, String info) {
        cmd.append(list, "Burgeria/PlayerRow.ui");
        cmd.set(list + "[" + i + "] #Name.Text", name);
        cmd.set(list + "[" + i + "] #Info.Text", info);
    }
}
