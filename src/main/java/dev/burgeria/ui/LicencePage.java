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
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.ui.ItemGridSlot;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Coins;
import dev.burgeria.game.Licenses;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Licence Book as a skill tree (layout Burgeria/LicencePage.ui, made by tools/make_licence_tree_ui.py). Every
 * licence sits at its row/col from licenses.json; lines lead from the licences it requires. Click one to see it,
 * press Unlock to buy it once everything it needs is owned.
 */
public class LicencePage extends InteractiveCustomUIPage<LicencePage.Event> {

    public static final String LAYOUT = "Burgeria/LicencePage.ui";
    static final int ROWS = 5, COLS = 4;

    public static final class Event {
        String action;
        String license;

        public static final BuilderCodec<Event> CODEC = BuilderCodec.builder(Event.class, Event::new)
                .append(new KeyedCodec<>("Action", Codec.STRING), (e, v) -> e.action = v, e -> e.action).add()
                .append(new KeyedCodec<>("License", Codec.STRING), (e, v) -> e.license = v, e -> e.license).add()
                .build();
    }

    private final Licenses licenses;
    private final BurgeriaData data;
    private String notice = "";
    private String selected;
    /** 0.8.5: the Recipe Book: the same tree, each licence showing the recipes it opens (nothing to buy here). */
    private boolean recipes;

    public LicencePage(PlayerRef player, Licenses licenses, BurgeriaData data) {
        super(player, CustomPageLifetime.CanDismiss, Event.CODEC);
        this.licenses = licenses;
        this.data = data;
    }

    public static void open(Licenses licenses, BurgeriaData data, PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return;
        player.getPageManager().openCustomPage(ref, store, new LicencePage(playerRef, licenses, data));
    }

    /** 0.8.5 the Recipe Book (Manager PC): the licence tree, but every node lists the recipes that licence opens. */
    public static void openRecipes(Licenses licenses, BurgeriaData data, PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null) return;
        LicencePage page = new LicencePage(playerRef, licenses, data);
        page.recipes = true;
        player.getPageManager().openCustomPage(ref, store, page);
    }

    /**
     * Recipe Book: the pot recipes each licence opens. A recipe needs, for every ingredient slot, the licence of one
     * of the items that may go in (BurgeriaData.licenceOf; a slot with an unlicensed item needs none). It belongs to
     * the deepest licence (lowest in the tree) it needs; recipes that need none sit with the first licence.
     */
    private Map<String, List<BurgeriaData.Pot>> recipesByLicence(Map<String, int[]> pos) {
        Map<String, List<BurgeriaData.Pot>> out = new LinkedHashMap<>();
        String first = pos.keySet().stream().findFirst().orElse(null);
        for (BurgeriaData.Pot pot : data.stations().pot) {
            String best = null;
            int bestRow = -1;
            for (List<String> slot : pot.input()) {
                String lic = null;
                boolean free = false;
                for (String item : slot) {
                    String l = data.licenceOf(item);
                    if (l == null) { free = true; break; }
                    if (lic == null) lic = l;
                }
                if (free || lic == null) continue;
                int[] p = pos.get(lic);
                int row = p == null ? 0 : p[0];
                if (row > bestRow) { bestRow = row; best = lic; }
            }
            String at = best != null ? best : first;
            if (at != null) out.computeIfAbsent(at, k -> new ArrayList<>()).add(pot);
        }
        return out;
    }

    /** True when the player can cook this recipe: every slot has an item whose licence they own (or no licence). */
    private boolean cookable(UUID me, BurgeriaData.Pot pot) {
        for (List<String> slot : pot.input()) {
            boolean ok = false;
            for (String item : slot) {
                String l = data.licenceOf(item);
                if (l == null || licenses.owns(me, l)) { ok = true; break; }
            }
            if (!ok) return false;
        }
        return true;
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#Buy", new EventData().append("Action", "Buy"), false);
        Book.bindTabs(events, "License");
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                // one binding per grid cell; the cell -> licence lookup happens when it is clicked
                events.addEventBinding(CustomUIEventBindingType.Activating, "#N" + r + c,
                        new EventData().append("Action", "Select").append("License", r + "_" + c), false);
            }
        }
        fill(ref, store, cmd);
        PcLink.decorate(playerRef, ref, store, cmd, events);
    }

    /** Licence id -> {row, col}: the licence's own cell, or the first free one if it has none / a taken one. */
    private Map<String, int[]> layout() {
        Map<String, int[]> pos = new LinkedHashMap<>();
        boolean[][] used = new boolean[ROWS][COLS];
        List<BurgeriaData.License> rest = new ArrayList<>();
        for (BurgeriaData.License l : data.licenses().values()) {
            int r = l.row(), c = l.col();
            if (r >= 0 && r < ROWS && c >= 0 && c < COLS && !used[r][c]) {
                used[r][c] = true;
                pos.put(l.id(), new int[]{r, c});
            } else {
                rest.add(l);
            }
        }
        for (BurgeriaData.License l : rest) {
            outer:
            for (int r = 0; r < ROWS; r++) for (int c = 0; c < COLS; c++) if (!used[r][c]) {
                used[r][c] = true;
                pos.put(l.id(), new int[]{r, c});
                break outer;
            }
        }
        return pos;
    }

    private void fill(Ref<EntityStore> ref, Store<EntityStore> store, UICommandBuilder cmd) {
        UUID me = playerRef.getUuid();
        Map<String, int[]> pos = layout();
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                cmd.set("#N" + r + c + ".Visible", false);
                if (r > 0) cmd.set("#U" + r + c + ".Visible", false);
                if (r < ROWS - 1) cmd.set("#D" + r + c + ".Visible", false);
                if (r > 0 && c < COLS - 1) cmd.set("#H" + r + c + ".Visible", false);
            }
        }
        int owned = 0;
        Map<String, List<BurgeriaData.Pot>> byLicence = recipes ? recipesByLicence(pos) : Map.of();
        for (Map.Entry<String, int[]> e : pos.entrySet()) {
            BurgeriaData.License l = data.license(e.getKey());
            int r = e.getValue()[0], c = e.getValue()[1];
            String n = "#N" + r + c;
            boolean has = licenses.owns(me, l.id());
            boolean ready = !has && licenses.unlockable(me, l.id());
            if (has) owned++;
            List<String> items = licenses.itemsOf(l.id());
            String icon = l.icon() != null ? l.icon() : items.isEmpty() ? null : items.get(0);
            cmd.set(n + ".Visible", true);
            if (icon != null) cmd.set(n + " #Icon.ItemId", icon);
            cmd.set(n + " #Name.Text", l.name().replace(" Licence", ""));
            cmd.set(n + " #Price.Text", l.free() ? "Free" : Coins.format(l.price()));
            cmd.set(n + " #State.Text", has ? "Owned" : ready ? "Can unlock" : "Locked");
            if (recipes) {   // 0.8.5 Recipe Book: how many recipes this licence opens
                int k = byLicence.getOrDefault(l.id(), List.of()).size();
                cmd.set(n + " #Price.Text", k + " recipe" + (k == 1 ? "" : "s"));
                cmd.set(n + " #State.Text", has ? "Unlocked" : "Locked");
                if (!has) ready = false;
            }
            cmd.set(n + " #BarOwned.Visible", has);
            cmd.set(n + " #BarReady.Visible", ready);
            cmd.set(n + " #BarLocked.Visible", !has && !ready);
            cmd.set(n + " #Dim.Visible", !has && !ready);
            // lines from every required licence one row up
            for (String req : l.requires()) {
                int[] p = pos.get(req);
                if (p == null || p[0] != r - 1) continue;
                cmd.set("#D" + p[0] + p[1] + ".Visible", true);
                cmd.set("#U" + r + c + ".Visible", true);
                for (int k = Math.min(p[1], c); k < Math.max(p[1], c); k++) cmd.set("#H" + r + k + ".Visible", true);
            }
        }
        if (selected == null || data.license(selected) == null) selected = pos.keySet().stream().findFirst().orElse(null);
        details(me, cmd);
        cmd.set("#Coins.Text", "BunBank balance: " + Coins.format(dev.burgeria.game.Bank.get().balance(playerRef.getUuid())));
        cmd.set("#Owned.Text", owned + " / " + data.licenses().size() + " licences owned");
        if (recipes) {
            int open = 0, all = 0;
            for (BurgeriaData.Pot pot : data.stations().pot) { all++; if (cookable(me, pot)) open++; }
            cmd.set("#PageTitle.Text", "Burgeria - Recipe Book");
            cmd.set("#Owned.Text", open + " / " + all + " recipes unlocked");
            cmd.set("#Coins.Text", "Unlock recipes by buying licences (Licences app)");
            recipeDetails(me, cmd, byLicence);
        }
        cmd.set("#Notice.Text", notice);
    }

    private void details(UUID me, UICommandBuilder cmd) {
        BurgeriaData.License l = selected == null ? null : data.license(selected);
        if (l == null) return;
        List<String> items = licenses.itemsOf(l.id());
        String icon = l.icon() != null ? l.icon() : items.isEmpty() ? null : items.get(0);
        if (icon != null) cmd.set("#DIcon.ItemId", icon);
        cmd.set("#DName.Text", l.name());
        StringBuilder needs = new StringBuilder();
        for (String req : l.requires()) {
            if (licenses.owns(me, req)) continue;
            BurgeriaData.License rl = data.license(req);
            needs.append(needs.length() == 0 ? "  -  Needs: " : ", ").append(rl == null ? req : rl.name());
        }
        cmd.set("#DDesc.Text", l.description() + needs);
        List<ItemGridSlot> slots = new ArrayList<>();
        for (String it : items) slots.add(new ItemGridSlot(new ItemStack(it, 1)));
        cmd.set("#DItems.Slots", slots);
        boolean has = licenses.owns(me, l.id());
        cmd.set("#DPrice.Text", has ? "Owned" : l.free() ? "Free" : Coins.format(l.price()));
        cmd.set("#Buy.Visible", !has && licenses.unlockable(me, l.id()));
    }

    /** Recipe Book details: the selected licence's recipes, each cookable or locked, their dishes in the grid. */
    private void recipeDetails(UUID me, UICommandBuilder cmd, Map<String, List<BurgeriaData.Pot>> byLicence) {
        BurgeriaData.License l = selected == null ? null : data.license(selected);
        if (l == null) return;
        List<BurgeriaData.Pot> pots = byLicence.getOrDefault(l.id(), List.of());
        cmd.set("#DName.Text", l.name().replace(" Licence", "") + " recipes");
        StringBuilder sb = new StringBuilder();
        List<ItemGridSlot> slots = new ArrayList<>();
        for (BurgeriaData.Pot pot : pots) {
            boolean ok = cookable(me, pot);
            StringBuilder in = new StringBuilder();
            for (List<String> slot : pot.input()) in.append(in.length() == 0 ? "" : " + ").append(dev.burgeria.game.Names.plain(slot.get(0)));
            // 24-12-2026: one wrapping line (a line each ran over the title in the 20 px label)
            if (sb.length() > 0) sb.append("   |   ");
            sb.append(ok ? "" : "[Locked] ").append(dev.burgeria.game.Names.plain(pot.output())).append(" (").append(in).append(")");
            slots.add(new ItemGridSlot(new ItemStack(pot.output(), 1)));
        }
        if (pots.isEmpty()) sb.append("No recipes need this licence.");
        else if (!licenses.owns(me, l.id())) sb.append("\nBuy the ").append(l.name()).append(" (Licences app) to cook these.");
        cmd.set("#DDesc.Text", sb.toString());
        cmd.set("#DItems.Slots", slots);
        cmd.set("#DPrice.Text", licenses.owns(me, l.id()) ? "Unlocked" : "Locked");
        cmd.set("#Buy.Visible", false);
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Event e) {
        if (e != null && PcLink.back(e.action, playerRef, ref, store)) return;
        if (e == null || e.action == null) return;
        if ("Tab".equals(e.action)) {
            Book.open(e.license, playerRef, ref, store);
            return;
        }
        if ("Select".equals(e.action) && e.license != null) {
            String[] rc = e.license.split("_");
            try {
                int r = Integer.parseInt(rc[0]), c = Integer.parseInt(rc[1]);
                for (Map.Entry<String, int[]> p : layout().entrySet()) {
                    if (p.getValue()[0] == r && p.getValue()[1] == c) selected = p.getKey();
                }
            } catch (RuntimeException ignored) {
                // bad cell
            }
            notice = "";
        } else if (!recipes && "Buy".equals(e.action) && selected != null) {
            notice = licenses.buy(playerRef.getUuid(), selected, ref, store);
        }
        UICommandBuilder cmd = new UICommandBuilder();
        fill(ref, store, cmd);
        sendUpdate(cmd, new UIEventBuilder(), false);
    }
}
