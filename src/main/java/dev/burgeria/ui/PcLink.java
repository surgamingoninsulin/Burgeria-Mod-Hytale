package dev.burgeria.ui;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Links the manager apps (Licence Book pages, Soup Book, Menu, Settings, BunBank, Admin) back to the Manager PC they
 * were opened from: while a player who used a PC stands near it, those pages get a "Back to desktop" button
 * (Burgeria/PcBack.ui) that reopens the desktop. Each page calls {@link #decorate} at the end of build() and
 * {@link #back} first in handleDataEvent().
 */
public final class PcLink {
    private PcLink() {}

    /** The action the Back button sends; every page's event has an "Action" key. */
    public static final String ACTION = "PcDesktop";
    public static final String MAX = "PcMax";
    /** 0.8.5: the taskbar's Start button on an app page: the desktop with the Start menu open. */
    public static final String START = "PcStart";
    private static final double RANGE = 8;

    record Session(World world, int x, int y, int z) {}

    private static final Map<UUID, Session> SESSIONS = new ConcurrentHashMap<>();

    static void enter(UUID player, World world, int x, int y, int z) {
        SESSIONS.put(player, new Session(world, x, y, z));
    }

    static void leave(UUID player) {
        SESSIONS.remove(player);
    }

    /** The PC this player came from, if they still stand near it in the same world. */
    private static Session active(PlayerRef player, Ref<EntityStore> ref, Store<EntityStore> store) {
        Session s = SESSIONS.get(player.getUuid());
        if (s == null) return null;
        if (store.getExternalData().getWorld() != s.world()) return null;
        TransformComponent tf = store.getComponent(ref, TransformComponent.getComponentType());
        if (tf == null) return null;
        Vector3d p = tf.getPosition();
        double dx = p.x - (s.x() + 0.5), dy = p.y - s.y(), dz = p.z - (s.z() + 0.5);
        return dx * dx + dy * dy + dz * dz <= RANGE * RANGE ? s : null;
    }

    /**
     * Binds the PC window's close button (#PcBack in Burgeria/Pc.ui, every app page has it since 0.8.3): back to the
     * Manager PC desktop when the page was reached from a PC nearby, else it just closes the page.
     */
    public static void decorate(PlayerRef player, Ref<EntityStore> ref, Store<EntityStore> store,
                                UICommandBuilder cmd, UIEventBuilder events) {
        events.addEventBinding(CustomUIEventBindingType.Activating, "#PcBack", new EventData().append("Action", ACTION), false);
        // 0.8.4: minimise goes back to the desktop too; maximise does nothing (the window already fills the screen)
        events.addEventBinding(CustomUIEventBindingType.Activating, "#PcMin", new EventData().append("Action", ACTION), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#PcMax", new EventData().append("Action", MAX), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#PcStart", new EventData().append("Action", START), false);
    }

    /** Handles the window's close button. True when the action was that button. */
    public static boolean back(String action, PlayerRef player, Ref<EntityStore> ref, Store<EntityStore> store) {
        if (MAX.equals(action)) return true;
        if (!ACTION.equals(action) && !START.equals(action)) return false;
        Session s = active(player, ref, store);
        if (s != null) {
            ManagerPcPage.open(player, ref, store, s.world(), s.x(), s.y(), s.z(), START.equals(action));
        } else {
            com.hypixel.hytale.server.core.entity.entities.Player p =
                    store.getComponent(ref, com.hypixel.hytale.server.core.entity.entities.Player.getComponentType());
            if (p != null) p.getPageManager().closePage(ref, store);
        }
        return true;
    }
}
