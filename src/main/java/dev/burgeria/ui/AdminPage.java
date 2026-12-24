package dev.burgeria.ui;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.permissions.PermissionsModule;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.data.BurgeriaData.Settings;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ObjDoubleConsumer;
import java.util.function.ToDoubleFunction;

/**
 * /burgeriaadmin screen: edit every gameplay setting (saved to settings.json), reload the data files,
 * and give or take the Burgeria admin permission. Layout: Common/UI/Custom/Burgeria/AdminPage.ui.
 */
public class AdminPage extends InteractiveCustomUIPage<AdminPage.Event> {

    public static final String LAYOUT = "Burgeria/AdminPage.ui";

    /** One editable setting. Add a line to FIELDS to expose a new setting in the UI. */
    record Field(String label, ToDoubleFunction<Settings> get, ObjDoubleConsumer<Settings> set) {}

    static final List<Field> FIELDS = List.of(
            new Field("Opening hour (first customers)", s -> s.openHour, (s, v) -> s.openHour = (int) v),
            new Field("Last hour new customers arrive", s -> s.lastSpawnHour, (s, v) -> s.lastSpawnHour = (int) v),
            new Field("Closing hour (everyone leaves)", s -> s.closeHour, (s, v) -> s.closeHour = (int) v),
            new Field("Seconds between customers - min", s -> s.spawnSecondsMin, (s, v) -> s.spawnSecondsMin = (int) v),
            new Field("Seconds between customers - max", s -> s.spawnSecondsMax, (s, v) -> s.spawnSecondsMax = (int) v),
            new Field("Max customers in line", s -> s.queueLength, (s, v) -> s.queueLength = (int) v),
            new Field("Space between customers in line", s -> s.queueSpacing, (s, v) -> s.queueSpacing = v),
            new Field("Waiting area range (blocks from the counter)", s -> s.waitingRange, (s, v) -> s.waitingRange = v),
            new Field("Chance a waiting customer sits down (0-1)", s -> s.sitChance, (s, v) -> s.sitChance = v),
            new Field("ATM visit chance, lowest (0-1)", s -> s.atmChanceMin, (s, v) -> s.atmChanceMin = v),
            new Field("ATM visit chance, highest (0-1)", s -> s.atmChanceMax, (s, v) -> s.atmChanceMax = v),
            new Field("Customers appear this far away", s -> s.spawnDistance, (s, v) -> s.spawnDistance = v),
            new Field("Customers vanish this far away", s -> s.despawnDistance, (s, v) -> s.despawnDistance = v),
            new Field("Customer lane distance from counter", s -> s.queueOffsetZ, (s, v) -> s.queueOffsetZ = v),
            new Field("Fillings a menu needs", s -> s.minMenuMains, (s, v) -> s.minMenuMains = (int) v),
            new Field("Max layers in an order", s -> s.maxOrderLayers, (s, v) -> s.maxOrderLayers = (int) v),
            new Field("Price bonus per reputation level", s -> s.reputationPriceBonusPerLevel, (s, v) -> s.reputationPriceBonusPerLevel = v),
            new Field("Chapter rules apply until level", s -> s.chapterGateUntilLevel, (s, v) -> s.chapterGateUntilLevel = (int) v),
            new Field("Reputation levels per chapter", s -> s.levelsPerChapter, (s, v) -> s.levelsPerChapter = (int) v),
            new Field("Difficulty (0 Chill, 1 Easy, 2 Normal, 3 Hard)", s -> s.difficulty, (s, v) -> s.difficulty = (int) Math.max(0, Math.min(3, Math.round(v)))),
            new Field("Patience Easy (seconds)", s -> s.patienceEasy, (s, v) -> s.patienceEasy = Math.max(30, v)),
            new Field("Patience Normal (seconds)", s -> s.patienceNormal, (s, v) -> s.patienceNormal = Math.max(30, v)),
            new Field("Patience Hard (seconds)", s -> s.patienceHard, (s, v) -> s.patienceHard = Math.max(30, v)),
            new Field("Fewer customers per angry walk-out (0-1)", s -> s.angryDrop, (s, v) -> s.angryDrop = Math.max(0, Math.min(1, v))),
            new Field("Most fewer customers from walk-outs (0-0.9)", s -> s.angryMaxDrop, (s, v) -> s.angryMaxDrop = Math.max(0, Math.min(0.9, v))),
            new Field("Days a walk-out keeps customers away", s -> s.angryDays, (s, v) -> s.angryDays = (int) Math.max(0, v)),
            new Field("Staff wage per day, lowest", s -> s.staffWageMin, (s, v) -> s.staffWageMin = (int) Math.max(0, v)),
            new Field("Staff wage per day, highest", s -> s.staffWageMax, (s, v) -> s.staffWageMax = (int) Math.max(0, v)),
            new Field("Unpaid work days before staff call in sick", s -> s.staffUnpaidDays, (s, v) -> s.staffUnpaidDays = (int) Math.max(1, v)),
            new Field("Fine for unpaid staff (on top of double wages)", s -> s.staffFine, (s, v) -> s.staffFine = (int) Math.max(0, v)),
            new Field("Staff training cost per level", s -> s.staffTrainCost, (s, v) -> s.staffTrainCost = (int) Math.max(0, v)),
            new Field("Chance a customer wants fries / nuggets (0-1)", s -> s.sideChance, (s, v) -> s.sideChance = Math.max(0, Math.min(1, v))),
            new Field("Chance the side comes with a dip (0-1)", s -> s.dipChance, (s, v) -> s.dipChance = Math.max(0, Math.min(1, v))),
            new Field("Side price (fries / nuggets)", s -> s.sidePrice, (s, v) -> s.sidePrice = (int) Math.max(0, v)),
            new Field("Dip price", s -> s.dipPrice, (s, v) -> s.dipPrice = (int) Math.max(0, v)),
            new Field("Bad reviews (of the last 10) that call the inspector", s -> s.inspectorBadReviews, (s, v) -> s.inspectorBadReviews = (int) Math.max(1, Math.min(10, v))),
            new Field("Minutes between inspector visits", s -> s.inspectorCooldownMinutes, (s, v) -> s.inspectorCooldownMinutes = (int) Math.max(1, v)),
            new Field("Inspector fine for an F grade", s -> s.inspectorFine, (s, v) -> s.inspectorFine = (int) Math.max(0, v)),
            new Field("Chance of a surprise inspection per day (0-1)", s -> s.inspectorSurpriseChance, (s, v) -> s.inspectorSurpriseChance = Math.max(0, Math.min(1, v))),
            new Field("Dev mode: Manager PC Dev Tools (1 = on, 0 = off)", s -> s.devMode ? 1 : 0, (s, v) -> s.devMode = v >= 0.5),
            new Field("Tick time in ms (needs restart)", s -> s.tickMillis, (s, v) -> s.tickMillis = (int) v));

    public static final class Event {
        String action;
        String player;
        final Map<Integer, Double> values = new HashMap<>();

        public static final BuilderCodec<Event> CODEC;

        static {
            BuilderCodec.Builder<Event> b = BuilderCodec.builder(Event.class, Event::new);
            b.append(new KeyedCodec<>("Action", Codec.STRING), (e, v) -> e.action = v, e -> e.action).add();
            b.append(new KeyedCodec<>("Player", Codec.STRING), (e, v) -> e.player = v, e -> e.player).add();
            for (int i = 0; i < FIELDS.size(); i++) {
                final int idx = i;
                b.append(new KeyedCodec<>("@F" + i, Codec.DOUBLE), (e, v) -> e.values.put(idx, v), e -> e.values.get(idx)).add();
            }
            CODEC = b.build();
        }
    }

    private final BurgeriaData data;
    private String notice = "";

    public AdminPage(PlayerRef player, BurgeriaData data) {
        super(player, CustomPageLifetime.CanDismiss, Event.CODEC);
        this.data = data;
    }

    public static void open(BurgeriaData data, PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return;
        player.getPageManager().openCustomPage(ref, store, new AdminPage(playerRef, data));
    }

    private boolean canManage() {
        return PermissionsModule.get().hasPermission(playerRef.getUuid(), BurgeriaData.PERM_MANAGE);
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        EventData save = new EventData().append("Action", "Save");
        for (int i = 0; i < FIELDS.size(); i++) save.append("@F" + i, "#Fields[" + i + "] #Input.Value");
        events.addEventBinding(CustomUIEventBindingType.Activating, "#SaveButton", save);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#ReloadButton", EventData.of("Action", "Reload"));
        fillFields(cmd);
        fillPlayers(cmd, events);
        cmd.set("#Notice.Text", "Changes apply to every Burger Counter on the server.");
        PcLink.decorate(playerRef, ref, store, cmd, events);
    }

    private void fillFields(UICommandBuilder cmd) {
        cmd.clear("#Fields");
        Settings s = data.settings();
        for (int i = 0; i < FIELDS.size(); i++) {
            cmd.append("#Fields", "Burgeria/SettingRow.ui");
            cmd.set("#Fields[" + i + "] #Label.Text", FIELDS.get(i).label());
            cmd.set("#Fields[" + i + "] #Input.Value", (float) FIELDS.get(i).get().applyAsDouble(s));
        }
    }

    private void fillPlayers(UICommandBuilder cmd, UIEventBuilder events) {
        cmd.clear("#Players");
        boolean manage = canManage();
        cmd.set("#PlayersHelp.Text", manage
                ? "Click a player to give or take /burgeriaadmin. Server operators always have it."
                : "Only the server owner (operators) can change who is a Burgeria admin.");
        PermissionsModule perms = PermissionsModule.get();
        Map<UUID, String> people = new LinkedHashMap<>();
        for (PlayerRef p : Universe.get().getPlayers()) people.put(p.getUuid(), p.getUsername());
        for (UUID id : perms.getUsersWithPermission(BurgeriaData.PERM_ADMIN)) people.putIfAbsent(id, "Offline " + id.toString().substring(0, 8));
        int i = 0;
        for (Map.Entry<UUID, String> e : people.entrySet()) {
            UUID id = e.getKey();
            String info;
            if (perms.hasPermission(id, BurgeriaData.PERM_MANAGE)) info = "Owner";
            else if (perms.hasUserGrant(id, BurgeriaData.PERM_ADMIN)) info = manage ? "Admin - click to remove" : "Admin";
            else if (perms.hasPermission(id, BurgeriaData.PERM_ADMIN)) info = "Admin (group)";
            else info = manage ? "click to make admin" : "";
            String sel = "#Players[" + i + "]";
            cmd.append("#Players", "Burgeria/PlayerRow.ui");
            cmd.set(sel + " #Name.Text", e.getValue());
            cmd.set(sel + " #Info.Text", info);
            if (manage) {
                events.addEventBinding(CustomUIEventBindingType.Activating, sel,
                        new EventData().append("Action", "Toggle").append("Player", id.toString()), false);
            }
            i++;
        }
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Event e) {
        if (e != null && PcLink.back(e.action, playerRef, ref, store)) return;
        if (e == null || e.action == null) return;
        // re-check on every click: the permission may have been taken away while the page was open
        if (!PermissionsModule.get().hasPermission(playerRef.getUuid(), BurgeriaData.PERM_ADMIN)) {
            close();
            return;
        }
        UICommandBuilder cmd = new UICommandBuilder();
        UIEventBuilder events = new UIEventBuilder();
        switch (e.action) {
            case "Save" -> {
                notice = save(data, e.values);
                fillFields(cmd);
            }
            case "Reload" -> {
                try {
                    notice = "Reloaded: " + data.load();
                } catch (Exception ex) {
                    notice = "Reload failed: " + ex.getMessage();
                }
                fillFields(cmd);
            }
            case "Toggle" -> notice = toggle(e.player);
            default -> { }
        }
        fillPlayers(cmd, events);
        cmd.set("#Notice.Text", notice);
        sendUpdate(cmd, events, false);
    }

    /** Checks and saves the FIELDS values (by index) to settings.json; also used by the counter's Settings tab. */
    static String save(BurgeriaData data, Map<Integer, Double> values) {
        Settings s = data.settings().copy();
        for (int i = 0; i < FIELDS.size(); i++) {
            Double v = values.get(i);
            if (v != null && !v.isNaN()) FIELDS.get(i).set().accept(s, v);
        }
        List<String> problems = new ArrayList<>();
        if (s.openHour < 0 || s.openHour > 23 || s.lastSpawnHour < 0 || s.lastSpawnHour > 24 || s.closeHour < 0 || s.closeHour > 24)
            problems.add("hours must be 0-24");
        if (!(s.openHour < s.lastSpawnHour && s.lastSpawnHour <= s.closeHour))
            problems.add("opening hour < last arrival hour <= closing hour");
        if (s.spawnSecondsMin < 1 || s.spawnSecondsMax < s.spawnSecondsMin) problems.add("customer seconds: 1 <= min <= max");
        if (s.queueLength < 1) problems.add("line needs at least 1 customer");
        if (s.queueSpacing <= 0) problems.add("queue spacing must be above 0");
        if (s.sitChance < 0 || s.sitChance > 1 || s.waitingRange < 0) problems.add("sit chance 0..1, waiting range >= 0");
        if (s.minMenuMains < 1 || s.maxOrderLayers < 3) problems.add("menu needs >= 1 filling, orders >= 3 layers");
        if (s.levelsPerChapter < 1 || s.tickMillis < 20) problems.add("levels per chapter >= 1, tick >= 20 ms");
        if (!problems.isEmpty()) return "Not saved: " + String.join("; ", problems) + ".";
        try {
            data.saveSettings(s);
        } catch (Exception ex) {
            return "Saving failed: " + ex.getMessage();
        }
        return "Settings saved.";
    }

    private String toggle(String uuidText) {
        if (!canManage()) return "Only the server owner can change Burgeria admins.";
        UUID id;
        try {
            id = UUID.fromString(uuidText);
        } catch (RuntimeException ex) {
            return "";
        }
        PermissionsModule perms = PermissionsModule.get();
        if (perms.hasPermission(id, BurgeriaData.PERM_MANAGE)) return "Server owners are always Burgeria admins.";
        PlayerRef target = Universe.get().getPlayers().stream().filter(p -> p.getUuid().equals(id)).findFirst().orElse(null);
        String name = target == null ? id.toString().substring(0, 8) : target.getUsername();
        if (perms.hasUserGrant(id, BurgeriaData.PERM_ADMIN)) {
            perms.removeUserPermission(id, Set.of(BurgeriaData.PERM_ADMIN));
            if (target != null) target.sendMessage(Message.raw("You are no longer a Burgeria admin."));
            return name + " is no longer a Burgeria admin.";
        }
        perms.addUserPermission(id, Set.of(BurgeriaData.PERM_ADMIN));
        if (target != null) target.sendMessage(Message.raw("You are now a Burgeria admin: use /burgeriaadmin."));
        return name + " is now a Burgeria admin.";
    }
}
