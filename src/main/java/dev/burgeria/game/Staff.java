package dev.burgeria.game;

import dev.burgeria.data.BurgeriaData;
import dev.burgeria.data.Json;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 0.8.5 Hire Staff (Manager PC): every Burgeria (team) sees six job candidates. Ignore locks that slot for 7 in-game
 * days, Hire locks it for 4; then a new candidate shows up there. So at most six hires a week.
 *
 * Hired staff earn a daily wage, paid at the end of each day from the team owner's BunBank balance. When it can't be
 * paid the wages pile up; after settings.staffUnpaidDays unpaid work days the staff call in sick (they don't work)
 * until paid; still unpaid the day after, the business is fined: it owes double plus settings.staffFine. Paying
 * everything owed (the Pay button, or enough balance at a day's end) brings everyone back. Training (paid from the
 * bank) raises an employee's speed and stamina. Saved in staff.json. The employee looks come from
 * burgeria/defaults/employees.json (tools/make_staff_portraits.py).
 */
public final class Staff {

    public static final int SLOTS = 6, IGNORE_DAYS = 7, HIRE_DAYS = 4, MAX_TRAINING = 3;

    public static final class Candidate {
        public String look, name;
        public int speed, stamina;
        public long wage;
    }

    public static final class Slot {
        public Candidate candidate;          // null while locked
        public String state = "open";        // open / ignored / hired
        public int reopenDay;
    }

    public static final class Employee {
        public String look, name, job = "Kitchen";
        public int speed, stamina, training;
        public long wage;
        public int hiredDay;
        public int speed() { return Math.min(5, speed + training); }
        public int stamina() { return Math.min(5, stamina + training); }
    }

    public static final class TeamStaff {
        public int day;
        public final Slot[] slots = new Slot[SLOTS];
        public final List<Employee> hired = new ArrayList<>();
        public long owed;
        public int unpaidDays;
        public boolean fined;
        public boolean sick() { return unpaidDays > 0 && unpaidDays >= settingsUnpaid(); }
    }

    private static volatile Staff instance;
    private static volatile BurgeriaData dataRef;

    private final Path file;
    private final BurgeriaData data;
    private final Map<String, TeamStaff> teams = new ConcurrentHashMap<>();
    private final List<String[]> looks = new ArrayList<>();   // {id, name}
    private final Map<String, Long> lastDayTick = new ConcurrentHashMap<>();

    public Staff(Path dir, BurgeriaData data) {
        this.file = dir.resolve("staff.json");
        this.data = data;
        dataRef = data;
        loadLooks();
        load();
        instance = this;
    }

    public static Staff get() { return instance; }

    private static int settingsUnpaid() {
        BurgeriaData d = dataRef;
        return d == null ? 5 : Math.max(1, d.settings().staffUnpaidDays);
    }

    private void loadLooks() {
        try (InputStream in = Staff.class.getClassLoader().getResourceAsStream("burgeria/defaults/employees.json")) {
            if (in == null) return;
            Map<String, Object> o = Json.parseObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            for (Map<String, Object> e : Json.objects(o, "employees"))
                looks.add(new String[]{Json.str(e, "id", "Burgeria_Employee_01"), Json.str(e, "name", "Sam")});
        } catch (IOException | RuntimeException ignored) {
            // no looks: candidates use a default
        }
        if (looks.isEmpty()) looks.add(new String[]{"Burgeria_Employee_01", "Sam"});
    }

    /** The portrait item of an employee look (tools/make_staff_portraits.py). */
    public static String portrait(String look) {
        return "Burgeria_Portrait_" + (look == null ? "Employee_01" : look.replace("Burgeria_", ""));
    }

    // ---- the team's page -------------------------------------------------------------------------------------

    /** The team's staff, with every slot whose lock ran out filled with a new candidate. */
    public synchronized TeamStaff of(String team) {
        TeamStaff t = teams.computeIfAbsent(team, k -> new TeamStaff());
        boolean changed = false;
        for (int i = 0; i < SLOTS; i++) {
            Slot s = t.slots[i];
            if (s == null) {
                s = t.slots[i] = new Slot();
                s.reopenDay = t.day;
            }
            if (s.candidate == null && t.day >= s.reopenDay) {
                s.candidate = candidate(t);
                s.state = "open";
                changed = true;
            }
        }
        if (changed) save();
        return t;
    }

    private Candidate candidate(TeamStaff t) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        List<String> taken = new ArrayList<>();
        for (Employee e : t.hired) taken.add(e.look);
        for (Slot s : t.slots) if (s != null && s.candidate != null) taken.add(s.candidate.look);
        List<String[]> free = new ArrayList<>();
        for (String[] l : looks) if (!taken.contains(l[0])) free.add(l);
        String[] look = (free.isEmpty() ? looks : free).get(r.nextInt((free.isEmpty() ? looks : free).size()));
        Candidate c = new Candidate();
        c.look = look[0];
        c.name = look[1];
        c.speed = 1 + r.nextInt(5);
        c.stamina = 1 + r.nextInt(5);
        BurgeriaData.Settings st = data.settings();
        int lo = Math.min(st.staffWageMin, st.staffWageMax), hi = Math.max(st.staffWageMin, st.staffWageMax);
        // better staff ask more: the wage follows their stats, with a little luck
        double skill = (c.speed + c.stamina - 2) / 8.0;
        c.wage = Math.round(lo + (hi - lo) * Math.max(0, Math.min(1, skill * 0.8 + r.nextDouble() * 0.2)));
        return c;
    }

    public synchronized String hire(String team, int slot) {
        TeamStaff t = of(team);
        if (slot < 0 || slot >= SLOTS || t.slots[slot].candidate == null) return "That spot is not open right now.";
        if (t.sick()) return "Pay the wages you owe first: nobody wants to work for a Burgeria that doesn't pay.";
        Candidate c = t.slots[slot].candidate;
        Employee e = new Employee();
        e.look = c.look;
        e.name = c.name;
        e.speed = c.speed;
        e.stamina = c.stamina;
        e.wage = c.wage;
        e.hiredDay = t.day;
        t.hired.add(e);
        t.slots[slot].candidate = null;
        t.slots[slot].state = "hired";
        t.slots[slot].reopenDay = t.day + HIRE_DAYS;
        save();
        return "Hired " + c.name + " for " + Coins.format(c.wage) + " a day. This spot opens again in " + HIRE_DAYS + " days.";
    }

    public synchronized String ignore(String team, int slot) {
        TeamStaff t = of(team);
        if (slot < 0 || slot >= SLOTS || t.slots[slot].candidate == null) return "That spot is not open right now.";
        String name = t.slots[slot].candidate.name;
        t.slots[slot].candidate = null;
        t.slots[slot].state = "ignored";
        t.slots[slot].reopenDay = t.day + IGNORE_DAYS;
        save();
        return "Ignored " + name + ". A new candidate shows up here in " + IGNORE_DAYS + " days.";
    }

    public synchronized String fire(String team, int index) {
        TeamStaff t = of(team);
        if (index < 0 || index >= t.hired.size()) return "No such employee.";
        Employee e = t.hired.remove(index);
        save();
        return e.name + " has left your Burgeria.";
    }

    public synchronized String train(String team, int index, UUID payer) {
        TeamStaff t = of(team);
        if (index < 0 || index >= t.hired.size()) return "No such employee.";
        Employee e = t.hired.get(index);
        if (e.training >= MAX_TRAINING) return e.name + " is fully trained.";
        long cost = (long) data.settings().staffTrainCost * (e.training + 1);
        if (Bank.get() == null || !Bank.get().add(payer, -cost))
            return "Training costs " + Coins.format(cost) + " from your BunBank balance: too low. Put coins on your card at an ATM.";
        e.training++;
        save();
        return e.name + " finished training level " + e.training + " (" + Coins.format(cost) + "): works faster and longer.";
    }

    public synchronized String setJob(String team, int index, String job) {
        TeamStaff t = of(team);
        if (index < 0 || index >= t.hired.size()) return "No such employee.";
        t.hired.get(index).job = job;
        save();
        return t.hired.get(index).name + " now works at: " + job + ".";
    }

    /** Pays everything owed from the payer's bank balance. */
    public synchronized String payOwed(String team, UUID payer) {
        TeamStaff t = of(team);
        if (t.owed <= 0) return "You owe your staff nothing.";
        if (Bank.get() == null || !Bank.get().add(payer, -t.owed))
            return "You owe " + Coins.format(t.owed) + ": your BunBank balance is too low.";
        String msg = "Paid " + Coins.format(t.owed) + " in wages" + (t.fined ? " (with the fine)" : "") + ". Your staff are back at work.";
        t.owed = 0;
        t.unpaidDays = 0;
        t.fined = false;
        save();
        return msg;
    }

    public static long dailyWages(TeamStaff t) {
        long sum = 0;
        for (Employee e : t.hired) sum += e.wage;
        return sum;
    }

    // ---- the day's end -----------------------------------------------------------------------------------------

    /** A day of the team's Burgeria ended (CounterManager.endDay): a new day for the slots, and the wages. */
    public synchronized void dayEnded(String team, UUID payer) {
        if (team == null) return;
        long now = System.currentTimeMillis();
        Long last = lastDayTick.get(team);
        if (last != null && now - last < 60_000) return;   // several counters end the same day
        lastDayTick.put(team, now);
        TeamStaff t = of(team);
        t.day++;
        long wages = dailyWages(t);
        if (wages > 0 || t.owed > 0) {
            long due = t.owed + wages;
            if (payer != null && Bank.get() != null && Bank.get().add(payer, -due)) {
                t.owed = 0;
                t.unpaidDays = 0;
                t.fined = false;
            } else {
                t.owed = due;
                t.unpaidDays++;
                // still unpaid the day after they called in sick: fined, double wages + the fine
                if (!t.fined && t.unpaidDays > settingsUnpaid()) {
                    t.owed = t.owed * 2 + data.settings().staffFine;
                    t.fined = true;
                }
            }
        }
        of(team);   // fills slots that reopen today
        save();
    }

    // ---- saving ------------------------------------------------------------------------------------------------

    private void load() {
        if (!Files.exists(file)) return;
        try {
            Map<String, Object> root = Json.parseObject(Files.readString(file, StandardCharsets.UTF_8));
            for (Map.Entry<String, Object> te : root.entrySet()) {
                if (!(te.getValue() instanceof Map<?, ?>)) continue;
                @SuppressWarnings("unchecked") Map<String, Object> o = (Map<String, Object>) te.getValue();
                TeamStaff t = new TeamStaff();
                t.day = Json.integer(o, "day", 0);
                t.owed = (long) Json.num(o, "owed", 0);
                t.unpaidDays = Json.integer(o, "unpaidDays", 0);
                t.fined = Boolean.TRUE.equals(o.get("fined"));
                List<Map<String, Object>> slots = Json.objects(o, "slots");
                for (int i = 0; i < Math.min(SLOTS, slots.size()); i++) {
                    Map<String, Object> so = slots.get(i);
                    Slot s = new Slot();
                    s.state = Json.str(so, "state", "open");
                    s.reopenDay = Json.integer(so, "reopenDay", 0);
                    if (so.get("candidate") instanceof Map<?, ?>) {
                        @SuppressWarnings("unchecked") Map<String, Object> co = (Map<String, Object>) so.get("candidate");
                        Candidate c = new Candidate();
                        c.look = Json.str(co, "look", "Burgeria_Employee_01");
                        c.name = Json.str(co, "name", "Sam");
                        c.speed = Json.integer(co, "speed", 3);
                        c.stamina = Json.integer(co, "stamina", 3);
                        c.wage = (long) Json.num(co, "wage", 60);
                        s.candidate = c;
                    }
                    t.slots[i] = s;
                }
                for (Map<String, Object> eo : Json.objects(o, "hired")) {
                    Employee e = new Employee();
                    e.look = Json.str(eo, "look", "Burgeria_Employee_01");
                    e.name = Json.str(eo, "name", "Sam");
                    e.job = Json.str(eo, "job", "Kitchen");
                    e.speed = Json.integer(eo, "speed", 3);
                    e.stamina = Json.integer(eo, "stamina", 3);
                    e.training = Json.integer(eo, "training", 0);
                    e.wage = (long) Json.num(eo, "wage", 60);
                    e.hiredDay = Json.integer(eo, "hiredDay", 0);
                    t.hired.add(e);
                }
                teams.put(te.getKey(), t);
            }
        } catch (IOException | RuntimeException ignored) {
            // starts empty
        }
    }

    private void save() {
        Map<String, Object> root = new LinkedHashMap<>();
        for (Map.Entry<String, TeamStaff> te : teams.entrySet()) {
            TeamStaff t = te.getValue();
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("day", t.day);
            o.put("owed", t.owed);
            o.put("unpaidDays", t.unpaidDays);
            o.put("fined", t.fined);
            List<Object> slots = new ArrayList<>();
            for (Slot s : t.slots) {
                Map<String, Object> so = new LinkedHashMap<>();
                if (s != null) {
                    so.put("state", s.state);
                    so.put("reopenDay", s.reopenDay);
                    if (s.candidate != null) {
                        Map<String, Object> co = new LinkedHashMap<>();
                        co.put("look", s.candidate.look);
                        co.put("name", s.candidate.name);
                        co.put("speed", s.candidate.speed);
                        co.put("stamina", s.candidate.stamina);
                        co.put("wage", s.candidate.wage);
                        so.put("candidate", co);
                    }
                }
                slots.add(so);
            }
            o.put("slots", slots);
            List<Object> hired = new ArrayList<>();
            for (Employee e : t.hired) {
                Map<String, Object> eo = new LinkedHashMap<>();
                eo.put("look", e.look);
                eo.put("name", e.name);
                eo.put("job", e.job);
                eo.put("speed", e.speed);
                eo.put("stamina", e.stamina);
                eo.put("training", e.training);
                eo.put("wage", e.wage);
                eo.put("hiredDay", e.hiredDay);
                hired.add(eo);
            }
            o.put("hired", hired);
            root.put(te.getKey(), o);
        }
        try {
            Files.writeString(file, Json.write(root), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // kept in memory
        }
    }
}
