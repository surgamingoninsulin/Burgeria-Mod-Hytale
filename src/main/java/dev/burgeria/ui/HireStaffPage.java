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
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Burgerias;
import dev.burgeria.game.Coins;
import dev.burgeria.game.Staff;

import java.util.List;

/**
 * 0.8.5 Manager PC "Hire Staff": the six job candidates (portrait, speed, stamina, daily wage) as cards, the staff
 * you hired below. Click a card / row to select it, then use the buttons: Hire / Ignore a candidate; Train, Next job
 * (Kitchen / Register / Drive-through) or Let go an employee; Pay wages owed. Only the team owner hires, pays and
 * trains (from their BunBank balance). Layout: Burgeria/HireStaffPage.ui (StaffCard.ui, StaffRow.ui).
 */
public class HireStaffPage extends InteractiveCustomUIPage<HireStaffPage.Event> {

    public static final String LAYOUT = "Burgeria/HireStaffPage.ui";
    public static final String CARD = "Burgeria/StaffCard.ui", ROW = "Burgeria/StaffRow.ui";
    static final List<String> JOBS = List.of("Kitchen", "Register", "Drive-through");

    public static final class Event {
        String action;
        String index;

        public static final BuilderCodec<Event> CODEC = BuilderCodec.builder(Event.class, Event::new)
                .append(new KeyedCodec<>("Action", Codec.STRING), (e, v) -> e.action = v, e -> e.action).add()
                .append(new KeyedCodec<>("Index", Codec.STRING), (e, v) -> e.index = v, e -> e.index).add()
                .build();
    }

    private final BurgeriaData data;
    private String notice = "";
    private int slot = -1, worker = -1;

    public HireStaffPage(PlayerRef player, BurgeriaData data) {
        super(player, CustomPageLifetime.CanDismiss, Event.CODEC);
        this.data = data;
    }

    public static void open(BurgeriaData data, PlayerRef playerRef, Ref<EntityStore> ref, Store<EntityStore> store) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null || Staff.get() == null) return;
        player.getPageManager().openCustomPage(ref, store, new HireStaffPage(playerRef, data));
    }

    private Burgerias.Team team() {
        return Book.burgerias == null ? null : Book.burgerias.teamOf(playerRef.getUuid(), playerRef.getUsername());
    }

    private boolean owner(Burgerias.Team t) {
        return t != null && playerRef.getUuid().equals(t.owner());
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(LAYOUT);
        for (String b : new String[]{"Hire", "Ignore", "Train", "Job", "Fire", "Pay"})
            events.addEventBinding(CustomUIEventBindingType.Activating, "#" + b + "Button", EventData.of("Action", b));
        fill(cmd, events);
        PcLink.decorate(playerRef, ref, store, cmd, events);
    }

    private static String stars(int n) {
        return "*".repeat(Math.max(0, n)) + "-".repeat(Math.max(0, 5 - n));
    }

    private void fill(UICommandBuilder cmd, UIEventBuilder events) {
        Burgerias.Team team = team();
        cmd.clear("#Cards1");
        cmd.clear("#Cards2");
        cmd.clear("#StaffList");
        if (team == null) {
            cmd.set("#Notice.Text", "You need a Burgeria first (place a Burger Counter).");
            return;
        }
        Staff.TeamStaff t = Staff.get().of(team.id());
        for (int i = 0; i < Staff.SLOTS; i++) {
            String list = i < 3 ? "#Cards1" : "#Cards2";
            String sel = list + "[" + (i % 3) + "]";
            cmd.append(list, CARD);
            Staff.Slot s = t.slots[i];
            boolean picked = i == slot;
            cmd.set(sel + " #Mark.Visible", picked);
            if (s.candidate != null) {
                Staff.Candidate c = s.candidate;
                cmd.set(sel + " #Face.ItemId", Staff.portrait(c.look));
                cmd.set(sel + " #Name.Text", c.name);
                cmd.set(sel + " #Stats.Text", "Speed " + stars(c.speed) + "   Stamina " + stars(c.stamina));
                cmd.set(sel + " #Wage.Text", Coins.format(c.wage) + " a day");
                cmd.set(sel + " #State.Text", picked ? "selected" : "looking for a job");
            } else {
                int days = Math.max(0, s.reopenDay - t.day);
                cmd.set(sel + " #Face.Visible", false);
                cmd.set(sel + " #Name.Text", "hired".equals(s.state) ? "Spot filled" : "Spot locked");
                cmd.set(sel + " #Stats.Text", "A new candidate in " + days + (days == 1 ? " day." : " days."));
                cmd.set(sel + " #Wage.Text", "");
                cmd.set(sel + " #State.Text", "hired".equals(s.state) ? "you hired someone here" : "you ignored this one");
            }
            events.addEventBinding(CustomUIEventBindingType.Activating, sel,
                    new EventData().append("Action", "Slot").append("Index", String.valueOf(i)), false);
        }
        if (worker >= t.hired.size()) worker = -1;
        for (int i = 0; i < t.hired.size(); i++) {
            Staff.Employee e = t.hired.get(i);
            String sel = "#StaffList[" + i + "]";
            cmd.append("#StaffList", ROW);
            cmd.set(sel + " #Face.ItemId", Staff.portrait(e.look));
            cmd.set(sel + " #Name.Text", e.name + "  -  " + e.job + "   (speed " + e.speed() + ", stamina " + e.stamina()
                    + (e.training > 0 ? ", trained " + e.training + "/" + Staff.MAX_TRAINING : "") + ")");
            cmd.set(sel + " #Info.Text", (t.sick() ? "SICK  " : "") + Coins.format(e.wage) + "/day" + (i == worker ? "  < selected" : ""));
            cmd.set(sel + " #Mark.Visible", i == worker);
            events.addEventBinding(CustomUIEventBindingType.Activating, sel,
                    new EventData().append("Action", "Worker").append("Index", String.valueOf(i)), false);
        }
        cmd.set("#StaffTitle.Text", "Your staff (" + t.hired.size() + ")");
        String wages = "Wages " + Coins.format(Staff.dailyWages(t)) + " a day, paid from the bank at each day's end.";
        if (t.owed > 0) wages = "You owe " + Coins.format(t.owed) + (t.fined ? " (fined!)" : "") + "  -  " + t.unpaidDays
                + " unpaid day(s)" + (t.sick() ? ": your staff called in sick." : ".");
        cmd.set("#Wages.Text", wages);
        cmd.set("#PayButton.Visible", t.owed > 0);
        String help = !owner(team) ? "Only the owner of " + team.name() + " can hire, train and pay staff."
                : slot >= 0 ? "Hire or Ignore the selected candidate." : worker >= 0 ? "Train, change the job of, or let go the selected employee."
                : "Click a candidate or one of your staff.";
        cmd.set("#Notice.Text", notice.isEmpty() ? help : notice);
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Event e) {
        if (e != null && PcLink.back(e.action, playerRef, ref, store)) return;
        if (e == null || e.action == null) return;
        Burgerias.Team team = team();
        Staff staff = Staff.get();
        notice = "";
        if (team != null && staff != null) {
            String id = team.id();
            boolean boss = owner(team);
            switch (e.action) {
                case "Slot" -> {
                    slot = parse(e.index);
                    worker = -1;
                }
                case "Worker" -> {
                    worker = parse(e.index);
                    slot = -1;
                }
                case "Hire", "Ignore" -> {
                    if (!boss) notice = "Only the owner can hire staff.";
                    else if (slot < 0) notice = "Click a candidate first.";
                    else {
                        notice = e.action.equals("Hire") ? staff.hire(id, slot) : staff.ignore(id, slot);
                        slot = -1;
                    }
                }
                case "Train" -> notice = !boss ? "Only the owner can pay for training." : worker < 0 ? "Click one of your staff first."
                        : staff.train(id, worker, playerRef.getUuid());
                case "Job" -> {
                    if (!boss) notice = "Only the owner can change jobs.";
                    else if (worker < 0) notice = "Click one of your staff first.";
                    else {
                        String now = staff.of(id).hired.get(worker).job;
                        notice = staff.setJob(id, worker, JOBS.get((JOBS.indexOf(now) + 1) % JOBS.size()));
                    }
                }
                case "Fire" -> {
                    if (!boss) notice = "Only the owner can let staff go.";
                    else if (worker < 0) notice = "Click one of your staff first.";
                    else {
                        notice = staff.fire(id, worker);
                        worker = -1;
                    }
                }
                case "Pay" -> notice = boss ? staff.payOwed(id, playerRef.getUuid()) : "Only the owner can pay wages.";
                default -> { }
            }
        }
        UICommandBuilder cmd = new UICommandBuilder();
        UIEventBuilder events = new UIEventBuilder();
        fill(cmd, events);
        sendUpdate(cmd, events, false);
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (RuntimeException ex) {
            return -1;
        }
    }
}
