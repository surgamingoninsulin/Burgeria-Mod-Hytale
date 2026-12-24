package dev.burgeria.game;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 0.8.3 advertising, bought in BunBank Online on the Manager PC: an ad on a channel for some in-game days, with an
 * offer in it. While a Burgeria has ads running its counters get customers faster.
 *
 * Prices move: every channel has a demand (0.6 low .. 1.6 high) that drifts by itself and jumps when an ad is bought
 * there, and the time of day matters (evening prime time is dear, the night is cheap). Saved in ads.properties
 * (team id = active ads, demand.CHANNEL = demand).
 */
public final class Ads {

    public enum Channel {
        FACEBUN("Facebun", 120, 0.20, "the social network everybody's aunt is on"),
        BUNBUN("BunBun", 150, 0.30, "short videos, young customers"),
        INSTABUN("Instabun", 135, 0.25, "pretty burger photos"),
        YOUBUN("YouBun", 200, 0.35, "a video ad before every video"),
        BUNPAPERS("Bunpapers", 60, 0.12, "the local newspaper: cheap, older readers");

        public final String label, about;
        public final long basePerDay;
        public final double boost;

        Channel(String label, long basePerDay, double boost, String about) {
            this.label = label;
            this.basePerDay = basePerDay;
            this.boost = boost;
            this.about = about;
        }
    }

    public enum Offer {
        NONE("No offer", 1.0, 0.0),
        FREE_SODA("Free soda", 1.3, 0.08),
        FREE_FRIES("Free fries", 1.5, 0.12),
        TEN_OFF("10% off", 1.2, 0.06);

        public final String label;
        public final double priceFactor, extraBoost;

        Offer(String label, double priceFactor, double extraBoost) {
            this.label = label;
            this.priceFactor = priceFactor;
            this.extraBoost = extraBoost;
        }
    }

    public static final int[] DAYS = {1, 3, 7};

    public record Ad(Channel channel, Offer offer, int daysLeft) {}

    private static volatile Ads instance;

    private final Path file;
    private final Properties props = new Properties();
    private final double[] demand = new double[Channel.values().length];
    private long lastDrift;
    /** Per team: when its ads last lost a day (several counters end the same day). */
    private final java.util.Map<String, Long> lastDayTick = new java.util.concurrent.ConcurrentHashMap<>();

    public Ads(Path dir) {
        this.file = dir.resolve("ads.properties");
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                props.load(r);
            } catch (IOException ignored) {
                // starts empty
            }
        }
        for (Channel c : Channel.values()) {
            try {
                demand[c.ordinal()] = Double.parseDouble(props.getProperty("demand." + c.name(), "1.0"));
            } catch (NumberFormatException e) {
                demand[c.ordinal()] = 1.0;
            }
        }
        lastDrift = System.currentTimeMillis();
        instance = this;
    }

    public static Ads get() { return instance; }

    // ---- prices ------------------------------------------------------------------------------------------------

    /** Demand drifts a little every real minute (toward normal, with noise). */
    private void drift() {
        long now = System.currentTimeMillis();
        int steps = (int) Math.min(60, (now - lastDrift) / 60_000);
        if (steps <= 0) return;
        lastDrift += steps * 60_000L;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int s = 0; s < steps; s++)
            for (int i = 0; i < demand.length; i++)
                demand[i] = clamp(demand[i] + r.nextGaussian() * 0.05 + 0.04 * (1.0 - demand[i]));
    }

    private static double clamp(double d) {
        return Math.max(0.6, Math.min(1.6, d));
    }

    public synchronized double demand(Channel c) {
        drift();
        return demand[c.ordinal()];
    }

    /** "high demand" / "normal demand" / "low demand". */
    public static String demandWord(double d) {
        return d >= 1.2 ? "high demand" : d <= 0.85 ? "low demand" : "normal demand";
    }

    /** Time-of-day price factor: evening prime time dear, lunch a bit dear, the night cheap. */
    public static double timeFactor(int hour) {
        if (hour >= 17 && hour < 21) return 1.35;
        if (hour >= 11 && hour < 14) return 1.15;
        if (hour < 6 || hour >= 23) return 0.75;
        return 1.0;
    }

    public static String timeWord(int hour) {
        double f = timeFactor(hour);
        return f > 1.3 ? "evening prime time" : f > 1.1 ? "lunch time" : f < 0.8 ? "night rate" : "day rate";
    }

    /** The price of an ad now: per day by channel, longer ads cheaper per day, times demand, time of day and offer. */
    public synchronized long price(Channel c, int days, Offer offer, int hour) {
        double bulk = days >= 7 ? 0.8 : days >= 3 ? 0.9 : 1.0;
        return Math.max(1, Math.round(c.basePerDay * days * bulk * demand(c) * timeFactor(hour) * offer.priceFactor));
    }

    // ---- ads per Burgeria ----------------------------------------------------------------------------------------

    public synchronized List<Ad> active(String team) {
        List<Ad> out = new ArrayList<>();
        if (team == null) return out;
        String v = props.getProperty("team." + team, "");
        for (String part : v.split(";")) {
            String[] f = part.split(":");
            if (f.length != 3) continue;
            try {
                int d = Integer.parseInt(f[2]);
                if (d > 0) out.add(new Ad(Channel.valueOf(f[0]), Offer.valueOf(f[1]), d));
            } catch (IllegalArgumentException ignored) {
                // a broken entry is dropped
            }
        }
        return out;
    }

    private void store(String team, List<Ad> ads) {
        StringBuilder b = new StringBuilder();
        for (Ad a : ads) {
            if (a.daysLeft() <= 0) continue;
            if (b.length() > 0) b.append(';');
            b.append(a.channel().name()).append(':').append(a.offer().name()).append(':').append(a.daysLeft());
        }
        if (b.length() == 0) props.remove("team." + team);
        else props.setProperty("team." + team, b.toString());
        save();
    }

    /** Starts an ad (already paid). Buying pushes that channel's demand up. */
    public synchronized void start(String team, Channel c, Offer offer, int days) {
        List<Ad> ads = active(team);
        ads.add(new Ad(c, offer, days));
        demand[c.ordinal()] = clamp(demand[c.ordinal()] + 0.12);
        store(team, ads);
    }

    /** How much faster customers come for this Burgeria (0.5 = half again as many), at most +100%. */
    public synchronized double boost(String team) {
        double b = 0;
        for (Ad a : active(team)) b += a.channel().boost + a.offer().extraBoost;
        return Math.min(1.0, b);
    }

    /** A day ended at one of this Burgeria's counters: every ad loses a day (once per day, whatever the counters). */
    public synchronized void dayEnded(String team) {
        if (team == null) return;
        long now = System.currentTimeMillis();
        Long last = lastDayTick.get(team);
        if (last != null && now - last < 60_000) return;
        lastDayTick.put(team, now);
        List<Ad> ads = new ArrayList<>();
        for (Ad a : active(team)) ads.add(new Ad(a.channel(), a.offer(), a.daysLeft() - 1));
        store(team, ads);
    }

    private void save() {
        for (Channel c : Channel.values()) props.setProperty("demand." + c.name(), String.format(java.util.Locale.ROOT, "%.3f", demand[c.ordinal()]));
        try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            props.store(w, "Burgeria ads (0.8.3): team.<id> = CHANNEL:OFFER:daysLeft;...  demand.<CHANNEL> = 0.6..1.6");
        } catch (IOException ignored) {
            // kept in memory
        }
    }
}
