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
import com.hypixel.hytale.server.core.permissions.PermissionsModule;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.counter.CounterManager;
import dev.burgeria.counter.CounterUseInteraction;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Burgerias;
import dev.burgeria.station.Sounds;

import java.util.HashMap;
import java.util.Map;

/**
 * The Burger Counter's Settings tab (Burgeria/SettingsPage.ui): every Burgeria setting in one place.
 * Sound sliders are per player (saved in burgerias.json under the player's "sound"); the shop settings are the same
 * server-wide numbers as /burgeriaadmin (settings.json) and only Burgeria admins can save them.
 */
public class SettingsPage extends InteractiveCustomUIPage<SettingsPage.Event> {

    public static final String LAYOUT = "Burgeria/SettingsPage.ui";

    /** Slider element id per channel, and the sound a slider plays as a preview. */
    private static final Map<String, String> SLIDER = Map.of(
            Sounds.MASTER, "#VolMaster", Sounds.TIMER, "#VolTimer", Sounds.COOKING, "#VolCooking", Sounds.OTHER, "#VolOther");
    private static final Map<String, String> PREVIEW = Map.of(
            Sounds.MASTER, Sounds.TIMER_DONE, Sounds.TIMER, Sounds.TIMER_TICK, Sounds.COOKING, Sounds.SIZZLE,
            Sounds.OTHER, CounterUseInteraction.KACHING);

    private static Burgerias burgerias;

    public static void bind(Burgerias b) { burgerias = b; }

    public static final class Event {
        String action;
        String channel;
        Integer volume;
        final Map<Integer, Double> values = new HashMap<>();

        public static final BuilderCodec<Event> CODEC;

        static {
            BuilderCodec.Builder<Event> b = BuilderCodec.builder(Event.class, Event::new);
            b.append(new KeyedCodec<>("Action", Codec.STRING), (e, v) -> e.action = v, e -> e.action).add();
            b.append(new KeyedCodec<>("Channel", Codec.STRING), (e, v) -> e.channel = v, e -> e.channel).add();
            b.append(new KeyedCodec<>("@Volume", Codec.INTEGER), (e, v) -> e.volume = v, e -> e.volume).add();
            for (int i = 0; i < AdminPage.FIELDS.size(); i++) {
                final int idx = i;
                b.append(new KeyedCodec<>("@F" + i, Codec.DOUBLE), (e, v) -> e.values.put(idx, v), e -> e.values.get(idx)).add();
            }
            CODEC = b.build();
        }
    }

    private final CounterManager manager;
    private final BurgeriaData data;
    private final World world;
    private final int[] pos;
    private boolean dirty;
    private long lastPreview;

    public SettingsPage(PlayerRef player, CounterManager manager, BurgeriaData data, World world, int[] pos) {
        super(player, CustomPageLifetime.CanDismiss, Event.CODEC);
        this.manager = manager;
        this.data = data;
        this.world = world;
        this.pos = pos;
    }

    public static void open(CounterManager manager, BurgeriaData data, World world, int[] pos,
                            PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return;
        player.getPageManager().openCustomPage(ref, store, new SettingsPage(playerRef, manager, data, world, pos));
    }

    private boolean isAdmin() {
        return PermissionsModule.get().hasPermission(playerRef.getUuid(), BurgeriaData.PERM_ADMIN);
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#TabCounter", EventData.of("Action", "TabCounter"));
        for (String ch : Sounds.CHANNELS) {
            String id = SLIDER.get(ch);
            cmd.set(id + ".Value", burgerias == null ? 100 : burgerias.volume(playerRef.getUuid(), ch));
            events.addEventBinding(CustomUIEventBindingType.ValueChanged, id,
                    new EventData().append("Action", "Volume").append("Channel", ch).append("@Volume", id + ".Value"), false);
        }
        boolean admin = isAdmin();
        EventData save = new EventData().append("Action", "Save");
        for (int i = 0; i < AdminPage.FIELDS.size(); i++) save.append("@F" + i, "#Fields[" + i + "] #Input.Value");
        events.addEventBinding(CustomUIEventBindingType.Activating, "#SaveButton", save);
        cmd.set("#SaveButton.Visible", admin);
        cmd.set("#ShopHelp.Text", admin
                ? "Server-wide: these apply to every Burger Counter (same as /burgeriaadmin)."
                : "Server-wide, set by a Burgeria admin. You can look, but only admins can change them.");
        fillFields(cmd);
        cmd.set("#Notice.Text", "");
        PcLink.decorate(playerRef, ref, store, cmd, events);
    }

    private void fillFields(UICommandBuilder cmd) {
        cmd.clear("#Fields");
        BurgeriaData.Settings s = data.settings();
        for (int i = 0; i < AdminPage.FIELDS.size(); i++) {
            cmd.append("#Fields", "Burgeria/SettingRow.ui");
            cmd.set("#Fields[" + i + "] #Label.Text", AdminPage.FIELDS.get(i).label());
            cmd.set("#Fields[" + i + "] #Input.Value", (float) AdminPage.FIELDS.get(i).get().applyAsDouble(s));
        }
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Event e) {
        if (e != null && PcLink.back(e.action, playerRef, ref, store)) return;
        if (e == null || e.action == null) return;
        switch (e.action) {
            case "TabCounter" -> {
                saveSounds();
                if (pos != null) CounterPage.open(manager, data, world, pos, playerRef, ref, store);
            }
            case "Volume" -> {
                if (burgerias == null || e.channel == null || e.volume == null || !SLIDER.containsKey(e.channel)) return;
                burgerias.setVolume(playerRef.getUuid(), playerRef.getUsername(), e.channel, e.volume);
                dirty = true;
                long now = System.currentTimeMillis();
                if (now - lastPreview > 350) { // a dragged slider sends many changes: a short preview now and then
                    lastPreview = now;
                    Sounds.preview(playerRef, store, PREVIEW.get(e.channel));
                }
            }
            case "Save" -> {
                UICommandBuilder cmd = new UICommandBuilder();
                String notice = isAdmin() ? AdminPage.save(data, e.values) : "Only Burgeria admins can change the shop settings.";
                fillFields(cmd);
                cmd.set("#Notice.Text", notice);
                sendUpdate(cmd, new UIEventBuilder(), false);
            }
            default -> { }
        }
    }

    private void saveSounds() {
        if (dirty && burgerias != null) burgerias.saveSounds();
        dirty = false;
    }

    @Override
    public void onDismiss(Ref<EntityStore> ref, Store<EntityStore> store) {
        saveSounds();
    }
}
