package dev.burgeria.ui;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.permissions.PermissionsModule;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.counter.CounterManager;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Bank;
import dev.burgeria.game.Burgerias;
import dev.burgeria.game.Coins;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * The Manager PC (0.8.1): a blocky retro desktop (Burgeria/ManagerPc.ui, made by tools/make_manager_pc_ui.py) with
 * an empty desktop (0.8.5: a big blocky burger on the grass) and everything in the Start menu, in pages of
 * PER_PAGE apps (the < / > buttons). An app opens its page (with a Back to desktop button, see PcLink). Admin Tools only shows for Burgeria admins, Dev Tools only in dev mode
 * (settings.json "devMode"), where it can reset every unlock on the server.
 */
public class ManagerPcPage extends InteractiveCustomUIPage<Book.Event> {

    public static final String LAYOUT = "Burgeria/ManagerPc.ui";
    /** Same ids and order as APPS in tools/make_manager_pc_ui.py. */
    static final String[] APPS = {"Status", "Shop", "Licences", "Recipes", "Menu", "Settings", "Bank", "Team", "Staff", "Ranking",
            "Reviews", "Admin", "Dev"};
    /** How far a Burger Counter may be from the PC for the Shop Menu and Shop Settings apps. */
    static final double COUNTER_RANGE = 24;
    /** Start menu apps per page (SM_ROWS x SM_COLS in tools/make_manager_pc_ui.py). */
    static final int PER_PAGE = 10;

    private static volatile CounterManager counters;

    public static void bind(CounterManager c) { counters = c; }

    private final World world;
    private final int x, y, z;
    private boolean startOpen, statusOpen, devOpen, devConfirm;
    private int page;
    private String notice = "", devStatus = "";

    public ManagerPcPage(PlayerRef player, World world, int x, int y, int z) {
        super(player, CustomPageLifetime.CanDismiss, Book.Event.CODEC);
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    /** Turning the PC on at the block (not coming back from an app): the start-up chime, then the desktop. */
    public static void startUp(PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store, World world,
                               int x, int y, int z) {
        dev.burgeria.station.Sounds.at(store, dev.burgeria.station.Sounds.PC_STARTUP, x + 0.5, y + 0.8, z + 0.5, 1f);
        open(playerRef, ref, store, world, x, y, z);
    }

    public static void open(PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store, World world,
                            int x, int y, int z) {
        open(playerRef, ref, store, world, x, y, z, false);
    }

    /** startMenu: 0.8.5, Start was clicked on an app page's taskbar: the desktop opens with the Start menu open. */
    public static void open(PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store, World world,
                            int x, int y, int z, boolean startMenu) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null || Book.data == null) return;
        PcLink.enter(playerRef.getUuid(), world, x, y, z);
        ManagerPcPage page = new ManagerPcPage(playerRef, world, x, y, z);
        page.startOpen = startMenu;
        player.getPageManager().openCustomPage(ref, store, page);
    }

    private boolean admin() {
        return PermissionsModule.get().hasPermission(playerRef.getUuid(), BurgeriaData.PERM_ADMIN);
    }

    private static boolean devMode() {
        return Book.data != null && Book.data.settings().devMode;
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        for (String app : APPS) {
            events.addEventBinding(CustomUIEventBindingType.Activating, "#Sm" + app,
                    new EventData().append("Action", "App").append("Value", app), false);
        }
        for (String b : new String[]{"Start", "CloseStatus", "CloseDev", "DevReset", "DevConfirm", "ShutDown", "SmPrev", "SmNext", "ShopToggle"})
            events.addEventBinding(CustomUIEventBindingType.Activating, "#" + b, new EventData().append("Action", b), false);
        fill(ref, store, cmd);
    }

    private void fill(Ref<EntityStore> ref, Store<EntityStore> store, UICommandBuilder cmd) {
        BurgeriaData data = Book.data;
        UUID me = playerRef.getUuid();
        String name = playerRef.getUsername();
        boolean admin = admin(), dev = devMode();

        // 0.8.5: the desktop is empty; the Start menu shows the apps in pages of PER_PAGE (Admin / Dev come last)
        // item positions are fixed in the .ui (APPS order); Admin / Dev are last, so hiding them leaves no gap
        int last = 0;
        for (int i = 0; i < APPS.length; i++) if (allowed(APPS[i], admin, dev)) last = i;
        int pages = last / PER_PAGE + 1;
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = 0; i < APPS.length; i++)
            cmd.set("#Sm" + APPS[i] + ".Visible", allowed(APPS[i], admin, dev) && i / PER_PAGE == page);
        cmd.set("#SmPrev.Visible", pages > 1);
        cmd.set("#SmNext.Visible", pages > 1);
        cmd.set("#SmPage.Visible", pages > 1);
        cmd.set("#SmPage.Text", (page + 1) + " / " + pages);
        cmd.set("#StartMenu.Visible", startOpen);
        cmd.set("#WinStatus.Visible", statusOpen);
        cmd.set("#WinDev.Visible", devOpen && dev);
        cmd.set("#DevConfirm.Visible", devConfirm && dev);
        cmd.set("#DevStatus.Text", devStatus);
        cmd.set("#SmPlayer.Text", name);

        String shop = "No Burgeria yet";
        String role = "-";
        if (Book.burgerias != null) {
            Burgerias.Team team = Book.burgerias.teamOf(me, name);
            if (team != null) {
                shop = team.name();
                role = me.equals(team.owner()) ? "Owner" : "Team member";
            }
        }
        cmd.set("#Hello.Text", "Hello, " + name + "!");
        cmd.set("#VShop.Text", shop);
        cmd.set("#VPlayer.Text", name + " (" + role + ")");
        Bank bank = Bank.get();
        cmd.set("#VBalance.Text", bank == null ? "-" : Coins.format(bank.balance(me)));
        cmd.set("#VCoins.Text", Coins.format(Coins.count(data, ref, store)));
        if (Book.licenses != null) {
            cmd.set("#VLicences.Text", Book.licenses.ownedCount(me) + " / " + data.licenses().size());
            int[] soups = SoupBookPage.counts(Book.licenses, data, playerRef);
            cmd.set("#VRecipes.Text", soups[0] + " / " + soups[1] + " soups");
        }
        cmd.set("#VCounter.Text", counterText());
        // 0.8.5: open / close the shop from My Burgeria (bottom right)
        int[] c = counter();
        CounterManager.CounterView view = c == null ? null : counters.view(world, c[0], c[1], c[2]);
        cmd.set("#ShopToggle.Visible", view != null);
        cmd.set("#ShopToggle.Text", view != null && view.open() ? "Close shop" : "Open shop");
        cmd.set("#ShopState.Text", view == null ? "No Burger Counter within " + (int) COUNTER_RANGE + " blocks of this PC."
                : view.open() ? "Your shop is OPEN: customers are on their way." : "Your shop is CLOSED.");
        cmd.set("#Notice.Text", notice);
        cmd.set("#NoticeBox.Visible", !notice.isEmpty());
        cmd.set("#TaskTitle.Text", shop + " - Manager PC");
        try {
            LocalDateTime t = store.getResource(WorldTimeResource.getResourceType()).getGameDateTime();
            cmd.set("#Clock.Text", String.format("%02d:%02d", t.getHour(), t.getMinute()));
        } catch (RuntimeException e) {
            cmd.set("#Clock.Text", "");
        }
    }

    private static boolean allowed(String app, boolean admin, boolean dev) {
        return !("Admin".equals(app) && !admin) && !("Dev".equals(app) && !dev);
    }

    private int[] counter() {
        return counters == null ? null : counters.nearest(world, x + 0.5, y + 0.5, z + 0.5, COUNTER_RANGE);
    }

    private String counterText() {
        int[] c = counter();
        if (c == null) return "None within " + (int) COUNTER_RANGE + " blocks";
        double d = Math.sqrt(Math.pow(c[0] - x, 2) + Math.pow(c[1] - y, 2) + Math.pow(c[2] - z, 2));
        CounterManager.CounterView view = counters.view(world, c[0], c[1], c[2]);
        return Math.round(d) + " blocks away" + (view == null ? "" : view.open() ? " (open)" : " (closed)");
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Book.Event e) {
        if (e == null || e.action == null) return;
        switch (e.action) {
            case "Start" -> {
                startOpen = !startOpen;
                notice = "";
            }
            case "SmPrev" -> page--;
            case "SmNext" -> page++;
            case "CloseStatus" -> statusOpen = false;
            case "ShopToggle" -> {
                if (toggleShop(store)) return;
            }
            case "CloseDev" -> {
                devOpen = false;
                devConfirm = false;
            }
            case "ShutDown" -> {
                dev.burgeria.station.Sounds.at(store, dev.burgeria.station.Sounds.PC_SHUTDOWN, x + 0.5, y + 0.8, z + 0.5, 1f);
                PcLink.leave(playerRef.getUuid());
                close();
                return;
            }
            case "DevReset" -> {
                if (devMode()) {
                    devConfirm = true;
                    devStatus = "Sure? Every player loses every bought licence. Click \"Yes, reset everything\".";
                }
            }
            case "DevConfirm" -> {
                if (devMode() && Book.licenses != null) {
                    int[] n = Book.licenses.resetAll();
                    devStatus = "Done: " + n[0] + " licence" + (n[0] == 1 ? "" : "s") + " taken from " + n[1]
                            + " player" + (n[1] == 1 ? "" : "s") + ". Everything is locked again.";
                }
                devConfirm = false;
            }
            case "App" -> {
                startOpen = false;
                notice = "";
                if (openApp(e.value, ref, store)) return;
            }
            default -> { }
        }
        UICommandBuilder cmd = new UICommandBuilder();
        fill(ref, store, cmd);
        sendUpdate(cmd, false);
    }

    /** 0.8.5 the Open / Close shop button: like the counter screen's. True when the day ticket took over the screen. */
    private boolean toggleShop(Store<EntityStore> store) {
        int[] c = counter();
        if (c == null) {
            notice = "No Burger Counter within " + (int) COUNTER_RANGE + " blocks of this PC.";
            return false;
        }
        String denied = counters.access(world, c[0], c[1], c[2], playerRef.getUuid(), playerRef.getUsername());
        if (denied != null) {
            notice = denied;
            return false;
        }
        CounterManager.CounterView view = counters.view(world, c[0], c[1], c[2]);
        boolean closing = view != null && view.open();
        CounterManager.OpenResult result = counters.setOpenDetailed(world, c[0], c[1], c[2], !closing);
        if (closing && result.ticketShown()) return true;   // endDay() opened the day ticket for the team
        notice = result.message() == null ? "" : result.message();
        return false;
    }

    /** Opens an app. True when another page took over the screen; false when the desktop only changed. */
    private boolean openApp(String app, Ref<EntityStore> ref, Store<EntityStore> store) {
        if (app == null) return false;
        BurgeriaData data = Book.data;
        PcLink.enter(playerRef.getUuid(), world, x, y, z);
        switch (app) {
            case "Status" -> statusOpen = true;
            case "Dev" -> {
                if (devMode()) devOpen = true;
                else notice = "Dev Tools only work in dev mode (Admin Tools > Dev mode = 1).";
            }
            case "Licences" -> {
                LicencePage.open(Book.licenses, data, playerRef, ref, store);
                return true;
            }
            case "Recipes" -> {   // 0.8.5: the licence tree in recipe mode (same layout, unlocked by the licences)
                LicencePage.openRecipes(Book.licenses, data, playerRef, ref, store);
                return true;
            }
            case "Shop", "Menu", "Settings" -> {
                int[] c = counter();
                if ("Shop".equals(app)) {
                    // 0.8.5: the Shop app is the supplier (raw ingredient stacks, paid from the bank); its
                    // "Counter screen" button opens the counter page when a counter is near and yours
                    int[] own = c != null && counters.access(world, c[0], c[1], c[2], playerRef.getUuid(), playerRef.getUsername()) == null ? c : null;
                    SupplierPage.open(counters, data, world, own, playerRef, ref, store);
                    return true;
                }
                if ("Settings".equals(app) && c == null) {
                    // 0.8.4: the sound sliders are personal, so Shop Settings opens from any PC (no counter needed)
                    SettingsPage.open(counters, data, world, null, playerRef, ref, store);
                    return true;
                }
                if (c == null) {
                    notice = "No Burger Counter within " + (int) COUNTER_RANGE + " blocks of this PC.";
                    return false;
                }
                String denied = counters.access(world, c[0], c[1], c[2], playerRef.getUuid(), playerRef.getUsername());
                if (denied != null) {
                    notice = denied;
                    return false;
                }
                if ("Shop".equals(app)) CounterPage.open(counters, data, world, c, playerRef, ref, store);
                else if ("Menu".equals(app)) MenuPage.open(counters, data, world, c, playerRef, ref, store);
                else SettingsPage.open(counters, data, world, c, playerRef, ref, store);
                return true;
            }
            case "Bank" -> {
                BunBankOnlinePage.open(playerRef, ref, store, data);
                return true;
            }
            case "Team" -> {
                Book.open(Book.TEAM, playerRef, ref, store);
                return true;
            }
            case "Staff" -> {
                HireStaffPage.open(data, playerRef, ref, store);
                return true;
            }
            case "Ranking" -> {
                Book.open(Book.RANKING, playerRef, ref, store);
                return true;
            }
            case "Reviews" -> {
                Book.open(Book.REVIEWS, playerRef, ref, store);
                return true;
            }
            case "Admin" -> {
                if (!admin()) {
                    notice = "Admin Tools are for Burgeria admins.";
                    return false;
                }
                AdminPage.open(data, playerRef, ref, store);
                return true;
            }
            default -> { }
        }
        return false;
    }
}
