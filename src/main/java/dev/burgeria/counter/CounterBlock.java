package dev.burgeria.counter;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Data stored on every Burger Counter block (the Hytale equivalent of the KubeJS block entity's persistentData).
 * Saved with the chunk; disappears when the block is broken.
 * Declared on the block in content/items.json via "component": "Burgeria_Counter".
 */
public class CounterBlock implements Component<ChunkStore> {

    public static final String ID = "Burgeria_Counter";

    public static final BuilderCodec<CounterBlock> CODEC = BuilderCodec.builder(CounterBlock.class, CounterBlock::new)
            .append(new KeyedCodec<>("Open", Codec.BOOLEAN), (c, v) -> c.open = v, c -> c.open).add()
            .append(new KeyedCodec<>("Reputation", Codec.INTEGER), (c, v) -> c.reputation = v, c -> c.reputation).add()
            .append(new KeyedCodec<>("Menu", Codec.STRING_ARRAY), (c, v) -> c.menu = list(v), c -> c.menu.toArray(new String[0])).add()
            .append(new KeyedCodec<>("Plate", Codec.STRING_ARRAY), (c, v) -> c.plate = list(v), c -> c.plate.toArray(new String[0])).add()
            .append(new KeyedCodec<>("Facing", Codec.INTEGER), (c, v) -> c.facing = v == null ? -1 : v, c -> c.facing).add()
            .append(new KeyedCodec<>("Team", Codec.STRING), (c, v) -> c.team = v == null || v.isEmpty() ? null : v, c -> c.team == null ? "" : c.team).add()
            .append(new KeyedCodec<>("Day", Codec.INTEGER), (c, v) -> c.day = v == null ? 1 : v, c -> c.day).add()
            .append(new KeyedCodec<>("NextOrder", Codec.INTEGER), (c, v) -> c.nextOrder = v == null ? 1 : v, c -> c.nextOrder).add()
            .append(new KeyedCodec<>("Arrived", Codec.INTEGER), (c, v) -> c.arrived = v == null ? 0 : v, c -> c.arrived).add()
            .append(new KeyedCodec<>("Served", Codec.INTEGER), (c, v) -> c.served = v == null ? 0 : v, c -> c.served).add()
            .append(new KeyedCodec<>("Perfect", Codec.INTEGER), (c, v) -> c.perfect = v == null ? 0 : v, c -> c.perfect).add()
            .append(new KeyedCodec<>("Missed", Codec.INTEGER), (c, v) -> c.missed = v == null ? 0 : v, c -> c.missed).add()
            .append(new KeyedCodec<>("MissedValue", Codec.LONG), (c, v) -> c.missedValue = v == null ? 0L : v, c -> c.missedValue).add()
            .append(new KeyedCodec<>("Earned", Codec.LONG), (c, v) -> c.earned = v == null ? 0L : v, c -> c.earned).add()
            .append(new KeyedCodec<>("Underpaid", Codec.LONG), (c, v) -> c.underpaid = v == null ? 0L : v, c -> c.underpaid).add()
            .append(new KeyedCodec<>("Paid", Codec.LONG), (c, v) -> c.paid = v == null ? 0L : v, c -> c.paid).add()
            .append(new KeyedCodec<>("Licences", Codec.INTEGER), (c, v) -> c.licences = v == null ? 0 : v, c -> c.licences).add()
            .append(new KeyedCodec<>("RepStart", Codec.INTEGER), (c, v) -> c.repStart = v == null ? 0 : v, c -> c.repStart).add()
            .append(new KeyedCodec<>("ScoreSum", Codec.LONG), (c, v) -> c.scoreSum = v == null ? 0L : v, c -> c.scoreSum).add()
            .append(new KeyedCodec<>("Markup", Codec.STRING_ARRAY), (c, v) -> c.markup = markups(v), c -> markupStrings(c.markup)).add()
            .append(new KeyedCodec<>("AngryUntil", Codec.STRING_ARRAY), (c, v) -> c.angryUntil = days(v), c -> strings(c.angryUntil)).add()
            .append(new KeyedCodec<>("Version", Codec.INTEGER), (c, v) -> c.version = v == null ? 0 : v, c -> CounterBlock.VERSION).add()
            .build();

    /**
     * Layout version written with every counter (0 = saved before 0.5.0). New fields need no bump (a missing key keeps
     * its default); raise it only when a field changes meaning, and convert old counters by this number.
     */
    public static final int VERSION = 1;
    public int version;

    /** Shop accepts customers. */
    public boolean open;
    /** Total reputation points; level is derived (OrderLogic.reputationLevel). */
    public int reputation;
    /** Item ids customers may order from. */
    public List<String> menu = new ArrayList<>();
    /** Burger being assembled on the counter, bottom layer first. */
    public List<String> plate = new ArrayList<>();
    /**
     * The direction the player faced when placing it: 0 north (-Z), 1 east (+X), 2 south (+Z), 3 west (-X); -1 = not
     * known yet. Customers queue on that side of the counter (the side away from the shopkeeper).
     */
    public int facing = -1;
    /** The Burgeria (team id in burgerias.json) that runs this counter: whoever used it first. Null = nobody yet. */
    public String team;


    // ---- today's takings, for the end-of-day ticket (DayTicketPage). Reset when a ticket is printed. ----
    /** Ticket / day number (1, 2, ...). */
    public int day = 1;
    /** The order number the next customer gets: 1..99999, back to 1 every day. */
    public int nextOrder = 1;
    /** Customers who came today, were served, were served a perfect burger, left without their burger. */
    public int arrived, served, perfect, missed;
    /** What the missed orders would have paid; coins earned; coins short of the full price (mistakes); coins paid. */
    public long missedValue, earned, underpaid, paid;
    /** Licences bought today. */
    public int licences;
    /** Reputation when the day started. */
    public int repStart;
    /** Sum of the served burgers' scores in percent (average = scoreSum / served). */
    public long scoreSum;

    /** 0.8.4: the owner's price per item on sale, in percent of its base price (missing = 100). */
    public java.util.Map<String, Integer> markup = new java.util.HashMap<>();

    private static java.util.Map<String, Integer> markups(String[] v) {
        java.util.Map<String, Integer> out = new java.util.HashMap<>();
        if (v != null) for (String s : v) {
            int eq = s.lastIndexOf('=');
            if (eq > 0) try { out.put(s.substring(0, eq), Integer.parseInt(s.substring(eq + 1))); } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    private static String[] markupStrings(java.util.Map<String, Integer> m) {
        return m.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toArray(String[]::new);
    }

    /** 0.8.3: one entry per customer who walked out angry: the day until which they keep customers away. */
    public List<Integer> angryUntil = new ArrayList<>();

    private static List<Integer> days(String[] v) {
        List<Integer> out = new ArrayList<>();
        if (v != null) for (String s : v) try { out.add(Integer.parseInt(s)); } catch (NumberFormatException ignored) { }
        return out;
    }

    private static String[] strings(List<Integer> v) {
        return v.stream().map(String::valueOf).toArray(String[]::new);
    }

    /** Starts a new day: clears the takings, numbers start at 00001 again. */
    public void newDay() {
        day++;
        nextOrder = 1;
        arrived = served = perfect = missed = licences = 0;
        missedValue = earned = underpaid = paid = scoreSum = 0;
        repStart = reputation;
        angryUntil.removeIf(until -> until <= day);
    }

    /** True when something happened today (worth a ticket). */
    public boolean hadDay() {
        return arrived > 0 || paid > 0;
    }

    public CounterBlock() {}

    private static List<String> list(String[] v) {
        return v == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(v));
    }

    @Override
    public CounterBlock clone() {
        CounterBlock c = new CounterBlock();
        c.open = open;
        c.reputation = reputation;
        c.menu = new ArrayList<>(menu);
        c.plate = new ArrayList<>(plate);
        c.facing = facing;
        c.team = team;
        c.version = version;
        c.day = day; c.nextOrder = nextOrder; c.arrived = arrived; c.served = served; c.perfect = perfect;
        c.missed = missed; c.missedValue = missedValue; c.earned = earned; c.underpaid = underpaid; c.paid = paid;
        c.licences = licences; c.repStart = repStart; c.scoreSum = scoreSum;
        c.angryUntil = new ArrayList<>(angryUntil);
        c.markup = new java.util.HashMap<>(markup);
        return c;
    }
}
