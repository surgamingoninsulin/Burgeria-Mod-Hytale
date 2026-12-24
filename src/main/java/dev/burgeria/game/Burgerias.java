package dev.burgeria.game;

import com.hypixel.hytale.logger.HytaleLogger;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.data.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Every player's Burgeria (shop team), their earnings and their customers' reviews. Saved in the data folder as
 * burgerias.json.
 *
 * Each player starts in a Burgeria of their own. In the Licence Book's Multiplayer tab they invite other online
 * players; whoever accepts joins that Burgeria (as many people as they like). Team members share their licences,
 * their counters (a counter belongs to the Burgeria of the first player who runs it), their earnings, their reviews
 * and their place in the server ranking.
 */
public final class Burgerias {

    public enum Mood {
        GOOD("Good", 5), MEH("Meh", 3), BAD("Bad", 1);

        public final String label;
        public final int stars;

        Mood(String label, int stars) {
            this.label = label;
            this.stars = stars;
        }

        public static Mood of(double score) {
            return score >= 0.75 ? GOOD : score >= 0.5 ? MEH : BAD;
        }

        static Mood parse(String s) {
            try {
                return valueOf(s);
            } catch (RuntimeException e) {
                return MEH;
            }
        }
    }

    public record Review(String customer, Mood mood, String text, int score, String servedBy, long time) {}

    public static final class Player {
        final UUID id;
        String name;
        long earned;
        int served;
        String team;
        /** Sound volumes in percent per channel (Sounds.CHANNELS), set in the counter's Settings tab. Missing = 100. */
        final Map<String, Integer> sound = new ConcurrentHashMap<>();
        /** Keys this version does not know (written by a newer Burgeria): kept as they are and saved back. */
        final Map<String, Object> extra = new LinkedHashMap<>();

        Player(UUID id, String name) {
            this.id = id;
            this.name = name;
        }

        public UUID id() { return id; }
        public String name() { return name; }
        public long earned() { return earned; }
        public int served() { return served; }
    }

    public static final class Team {
        final String id;
        String name;
        UUID owner;
        final Set<UUID> members = new LinkedHashSet<>();
        final Set<UUID> invited = new LinkedHashSet<>();
        long earned;
        int served;
        int bestReputation;
        /** 0.8 bank account (ATM, bank cards, upgrades and licences paid by card). Saved now so it carries over. */
        long bank;
        final List<Review> reviews = new ArrayList<>();
        /** Keys this version does not know (0.6 seating, 0.7 staff and housing, ...): kept and saved back as they are. */
        final Map<String, Object> extra = new LinkedHashMap<>();

        Team(String id, UUID owner, String name) {
            this.id = id;
            this.owner = owner;
            this.name = name;
        }

        public String id() { return id; }
        public String name() { return name; }
        public UUID owner() { return owner; }
        public List<UUID> members() { return List.copyOf(members); }
        public long earned() { return earned; }
        public int served() { return served; }
        public int bestReputation() { return bestReputation; }
        public long bank() { return bank; }
        /** A value saved by another Burgeria version (or reserved for a later one), or null. */
        public Object extra(String key) { return extra.get(key); }
        /** Newest first. */
        public List<Review> reviews() { return List.copyOf(reviews); }

        /** Average stars (1 bad, 3 meh, 5 good) of the kept reviews, 0 with none. */
        public double rating() {
            if (reviews.isEmpty()) return 0;
            double sum = 0;
            for (Review r : reviews) sum += r.mood().stars;
            return sum / reviews.size();
        }

        public int count(Mood m) {
            int n = 0;
            for (Review r : reviews) if (r.mood() == m) n++;
            return n;
        }
    }

    /**
     * burgerias.json layout version. Raise it when a field changes meaning, and convert older files in load(); new
     * fields need no bump (unknown keys are kept, missing ones get defaults), so updates never lose a save.
     */
    public static final int DATA_VERSION = 2;
    private static final Set<String> PLAYER_KEYS = Set.of("id", "name", "earned", "served", "team", "sound");
    private static final Set<String> TEAM_KEYS = Set.of("id", "name", "owner", "members", "invited", "earned", "served",
            "bestReputation", "bank", "reviews");
    private static final Set<String> ROOT_KEYS = Set.of("//", "dataVersion", "players", "burgerias");
    /** Top-level keys of burgerias.json this version does not know, saved back unchanged. */
    private final Map<String, Object> rootExtra = new LinkedHashMap<>();
    private int loadedVersion = DATA_VERSION;

    /** How many reviews each Burgeria keeps (the rating is their average). */
    public static final int KEEP_REVIEWS = 50;

    private final BurgeriaData data;
    private final HytaleLogger log;
    private final Map<UUID, Player> players = new ConcurrentHashMap<>();
    private final Map<String, Team> teams = new ConcurrentHashMap<>();

    public Burgerias(BurgeriaData data, HytaleLogger log) {
        this.data = data;
        this.log = log;
    }

    private Path file() { return data.dir().resolve("burgerias.json"); }

    // ---------------------------------------------------------------------------------
    // Load / save
    // ---------------------------------------------------------------------------------

    public synchronized void load() {
        players.clear();
        teams.clear();
        rootExtra.clear();
        Path f = file();
        if (!Files.exists(f)) return;
        try {
            Map<String, Object> root = Json.parseObject(Files.readString(f, StandardCharsets.UTF_8));
            loadedVersion = Json.integer(root, "dataVersion", 1); // 0.4 files had no version: 1
            keepUnknown(root, ROOT_KEYS, rootExtra);
            for (Map<String, Object> o : Json.objects(root, "players")) {
                UUID id = uuid(Json.str(o, "id", null));
                if (id == null) continue;
                Player p = new Player(id, Json.str(o, "name", id.toString().substring(0, 8)));
                p.earned = (long) Json.num(o, "earned", 0);
                p.served = Json.integer(o, "served", 0);
                p.team = Json.str(o, "team", null);
                if (o.get("sound") instanceof Map<?, ?> snd) {
                    for (Map.Entry<?, ?> v : snd.entrySet())
                        if (v.getValue() instanceof Number n) p.sound.put(String.valueOf(v.getKey()), clampVolume(n.intValue()));
                }
                keepUnknown(o, PLAYER_KEYS, p.extra);
                players.put(id, p);
            }
            for (Map<String, Object> o : Json.objects(root, "burgerias")) {
                String id = Json.str(o, "id", null);
                UUID owner = uuid(Json.str(o, "owner", null));
                if (id == null || owner == null) continue;
                Team t = new Team(id, owner, Json.str(o, "name", "Burgeria"));
                for (String m : Json.strings(o, "members")) if (uuid(m) != null) t.members.add(uuid(m));
                for (String m : Json.strings(o, "invited")) if (uuid(m) != null) t.invited.add(uuid(m));
                t.earned = (long) Json.num(o, "earned", 0);
                t.served = Json.integer(o, "served", 0);
                t.bestReputation = Json.integer(o, "bestReputation", 0);
                t.bank = (long) Json.num(o, "bank", 0);
                keepUnknown(o, TEAM_KEYS, t.extra);
                for (Map<String, Object> r : Json.objects(o, "reviews")) {
                    t.reviews.add(new Review(Json.str(r, "customer", "?"), Mood.parse(Json.str(r, "mood", "MEH")),
                            Json.str(r, "text", ""), Json.integer(r, "score", 0), Json.str(r, "servedBy", ""),
                            (long) Json.num(r, "time", 0)));
                }
                teams.put(id, t);
            }
            // repair: every player is in exactly one existing team that lists them
            for (Player p : players.values()) {
                Team t = p.team == null ? null : teams.get(p.team);
                if (t == null || !t.members.contains(p.id)) p.team = null;
            }
        } catch (IOException | RuntimeException e) {
            log.atSevere().withCause(e).log("Burgeria: could not read %s", f);
        }
    }

    private synchronized void save() {
        List<Object> ps = new ArrayList<>();
        for (Player p : players.values()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", p.id.toString());
            o.put("name", p.name);
            o.put("earned", p.earned);
            o.put("served", p.served);
            if (p.team != null) o.put("team", p.team);
            if (!p.sound.isEmpty()) o.put("sound", new java.util.TreeMap<>(p.sound));
            p.extra.forEach(o::putIfAbsent);
            ps.add(o);
        }
        List<Object> ts = new ArrayList<>();
        for (Team t : teams.values()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", t.id);
            o.put("name", t.name);
            o.put("owner", t.owner.toString());
            o.put("members", t.members.stream().map(UUID::toString).toList());
            o.put("invited", t.invited.stream().map(UUID::toString).toList());
            o.put("earned", t.earned);
            o.put("served", t.served);
            o.put("bestReputation", t.bestReputation);
            List<Object> rs = new ArrayList<>();
            for (Review r : t.reviews) {
                Map<String, Object> ro = new LinkedHashMap<>();
                ro.put("customer", r.customer());
                ro.put("mood", r.mood().name());
                ro.put("text", r.text());
                ro.put("score", r.score());
                ro.put("servedBy", r.servedBy());
                ro.put("time", r.time());
                rs.add(ro);
            }
            o.put("reviews", rs);
            o.put("bank", t.bank);
            t.extra.forEach(o::putIfAbsent);
            ts.add(o);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("//", "Burgerias (shop teams), earnings and customer reviews. Edit with the server stopped.");
        // never write an older layout over a newer one: keep the higher version number
        root.put("dataVersion", Math.max(DATA_VERSION, loadedVersion));
        root.put("players", ps);
        root.put("burgerias", ts);
        rootExtra.forEach(root::putIfAbsent);
        try {
            Files.createDirectories(data.dir());
            Files.writeString(file(), Json.write(root), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.atSevere().withCause(e).log("Burgeria: could not save %s", file());
        }
    }

    private static void keepUnknown(Map<String, Object> from, Set<String> known, Map<String, Object> into) {
        for (Map.Entry<String, Object> e : from.entrySet()) if (!known.contains(e.getKey())) into.put(e.getKey(), e.getValue());
    }

    private static UUID uuid(String s) {
        try {
            return s == null ? null : UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------------------------
    // Players and teams
    // ---------------------------------------------------------------------------------

    /** The player's record (created on first sight; the name is kept up to date). */
    public synchronized Player player(UUID id, String name) {
        Player p = players.get(id);
        boolean dirty = false;
        if (p == null) {
            p = new Player(id, name == null ? id.toString().substring(0, 8) : name);
            players.put(id, p);
            dirty = true;
        } else if (name != null && !name.equals(p.name)) {
            p.name = name;
            dirty = true;
        }
        if (p.team == null || !teams.containsKey(p.team)) {
            // back to their own old (empty) Burgeria if it still exists, else a new one
            Team t = teams.get(id.toString());
            if (t == null || !t.members.isEmpty()) {
                String tid = t == null ? id.toString() : id + "-" + Long.toString(System.currentTimeMillis(), 36);
                t = new Team(tid, id, p.name + "'s Burgeria");
                teams.put(t.id, t);
            }
            t.owner = id;
            t.members.add(id);
            p.team = t.id;
            dirty = true;
        }
        if (dirty) save();
        return p;
    }

    // ---------------------------------------------------------------------------------
    // Sound volumes (per player, in percent)
    // ---------------------------------------------------------------------------------

    static int clampVolume(int v) { return Math.max(0, Math.min(100, v)); }

    /** This player's volume for a sound channel in percent (100 when never set). */
    public int volume(UUID id, String channel) {
        Player p = players.get(id);
        return p == null ? 100 : p.sound.getOrDefault(channel, 100);
    }

    /** Sets a volume in memory; call saveSounds() when the player is done (a slider sends many changes). */
    public void setVolume(UUID id, String name, String channel, int percent) {
        player(id, name).sound.put(channel, clampVolume(percent));
    }

    /** Writes burgerias.json (after volume changes). */
    public void saveSounds() { save(); }

    public String nameOf(UUID id) {
        Player p = players.get(id);
        return p == null ? id.toString().substring(0, 8) : p.name;
    }

    public synchronized Team teamOf(UUID id, String name) {
        return teams.get(player(id, name).team);
    }

    public Team team(String id) {
        return id == null ? null : teams.get(id);
    }

    /** Everyone in the same Burgeria as this player (themselves included). */
    public synchronized Set<UUID> teammates(UUID id) {
        Player p = players.get(id);
        Team t = p == null ? null : teams.get(p.team);
        return t == null ? Set.of(id) : Set.copyOf(t.members);
    }

    public synchronized boolean sameTeam(UUID a, String teamId) {
        Player p = players.get(a);
        return p != null && teamId != null && teamId.equals(p.team);
    }

    /** Burgerias that invited this player. */
    public synchronized List<Team> invitesFor(UUID id) {
        List<Team> out = new ArrayList<>();
        for (Team t : teams.values()) if (t.invited.contains(id) && !t.members.contains(id)) out.add(t);
        return out;
    }

    public synchronized String invite(UUID from, String fromName, UUID target, String targetName) {
        if (from.equals(target)) return "You are already in your own Burgeria.";
        Team t = teamOf(from, fromName);
        player(target, targetName);
        if (t.members.contains(target)) return targetName + " already works at " + t.name + ".";
        if (!t.invited.add(target)) return targetName + " is already invited.";
        save();
        return "Invited " + targetName + " to " + t.name + ". They accept on a Manager PC (My Team app).";
    }

    public synchronized String cancelInvite(UUID from, String fromName, UUID target) {
        Team t = teamOf(from, fromName);
        if (!t.invited.remove(target)) return "";
        save();
        return "Invite for " + nameOf(target) + " withdrawn.";
    }

    public synchronized String accept(UUID id, String name, String teamId) {
        Team t = teams.get(teamId);
        if (t == null || !t.invited.contains(id)) return "That invite is no longer open.";
        Player p = player(id, name);
        leaveCurrent(p);
        t.invited.remove(id);
        t.members.add(id);
        p.team = t.id;
        for (Team other : teams.values()) other.invited.remove(id);
        save();
        return "You joined " + t.name + "! Its counters, licences and reviews are now shared with you.";
    }

    public synchronized String decline(UUID id, String teamId) {
        Team t = teams.get(teamId);
        if (t == null || !t.invited.remove(id)) return "";
        save();
        return "Declined the invite to " + t.name + ".";
    }

    /** Leave the current Burgeria and start a fresh one of your own. */
    public synchronized String leave(UUID id, String name) {
        Player p = player(id, name);
        Team t = teams.get(p.team);
        if (t == null || t.members.size() <= 1) return "You run this Burgeria alone; there is nobody to leave.";
        leaveCurrent(p);
        player(id, name); // makes a new solo Burgeria
        save();
        return "You left " + t.name + " and now run a Burgeria of your own.";
    }

    /** The owner removes a member, who gets a fresh Burgeria of their own. */
    public synchronized String kick(UUID owner, String ownerName, UUID member) {
        Team t = teamOf(owner, ownerName);
        if (!t.owner.equals(owner)) return "Only the owner of " + t.name + " can remove people.";
        if (owner.equals(member)) return "Use Leave to leave your own Burgeria.";
        Player p = players.get(member);
        if (p == null || !t.members.contains(member)) return "";
        leaveCurrent(p);
        player(member, p.name);
        save();
        return p.name + " no longer works at " + t.name + ".";
    }

    /** Takes the player out of their team; an emptied team is deleted, a team without its owner gets a new one. */
    private void leaveCurrent(Player p) {
        Team t = teams.get(p.team);
        p.team = null;
        if (t == null) return;
        t.members.remove(p.id);
        if (t.members.isEmpty()) {
            // a solo Burgeria with history is kept for the ranking only if it earned something
            if (t.served == 0) teams.remove(t.id);
        } else if (t.owner.equals(p.id)) {
            t.owner = t.members.iterator().next();
        }
    }

    // ---------------------------------------------------------------------------------
    // Serving: earnings and reviews
    // ---------------------------------------------------------------------------------

    /**
     * A burger was served. Money goes on the server's record and the counter's Burgeria (or the server's own when the
     * counter has none), and the customer writes a review. Returns the review.
     */
    public synchronized Review served(UUID server, String serverName, String counterTeam, String customer, double score,
                                      long money, int counterReputation) {
        Player p = player(server, serverName);
        p.earned += Math.max(0, money);
        p.served++;
        Team t = counterTeam != null && teams.containsKey(counterTeam) ? teams.get(counterTeam) : teams.get(p.team);
        t.earned += Math.max(0, money);
        t.served++;
        t.bestReputation = Math.max(t.bestReputation, counterReputation);
        Mood mood = Mood.of(score);
        Review r = new Review(customer, mood, reviewText(mood), (int) Math.round(score * 100), serverName, System.currentTimeMillis());
        t.reviews.add(0, r);
        while (t.reviews.size() > KEEP_REVIEWS) t.reviews.remove(t.reviews.size() - 1);
        save();
        return r;
    }

    /** 0.8.3: a customer ran out of patience and walked out: a bad review on the counter's Burgeria (if it has one). */
    public synchronized Review walkedOut(String counterTeam, String customer) {
        Team t = counterTeam == null ? null : teams.get(counterTeam);
        List<String> texts = data.reviewTexts("angry");
        String text = texts.isEmpty() ? WALKOUT[ThreadLocalRandom.current().nextInt(WALKOUT.length)]
                : texts.get(ThreadLocalRandom.current().nextInt(texts.size()));
        Review r = new Review(customer, Mood.BAD, text, 0, "nobody", System.currentTimeMillis());
        if (t != null) {
            t.reviews.add(0, r);
            while (t.reviews.size() > KEEP_REVIEWS) t.reviews.remove(t.reviews.size() - 1);
            save();
        }
        return r;
    }

    /** 0.8.5: the health inspector's verdict, written as a review on the Burgeria. */
    public synchronized Review inspected(String counterTeam, String inspector, Mood mood, String text, int score) {
        Team t = counterTeam == null ? null : teams.get(counterTeam);
        Review r = new Review(inspector, mood, text, score, "health inspection", System.currentTimeMillis());
        if (t != null) {
            t.reviews.add(0, r);
            while (t.reviews.size() > KEEP_REVIEWS) t.reviews.remove(t.reviews.size() - 1);
            save();
        }
        return r;
    }

    /** 0.8.4: the prices were too high: the customer bought nothing and left. */
    public synchronized Review tooExpensive(String counterTeam, String customer) {
        Team t = counterTeam == null ? null : teams.get(counterTeam);
        String text = PRICEY[ThreadLocalRandom.current().nextInt(PRICEY.length)];
        Review r = new Review(customer, Mood.BAD, text, 0, "nobody", System.currentTimeMillis());
        if (t != null) {
            t.reviews.add(0, r);
            while (t.reviews.size() > KEEP_REVIEWS) t.reviews.remove(t.reviews.size() - 1);
            save();
        }
        return r;
    }

    private static final String[] PRICEY = {"Way too expensive! I'm not paying that for a burger.", "Have you seen these prices? I left.",
            "Daylight robbery. Bought nothing.", "Cheaper to eat at home. Way overpriced.", "The menu prices made me walk right out."};

    private static final String[] WALKOUT = {"Waited forever and never got my burger.", "Slowest Burgeria in town. I left.",
            "I gave up waiting. Never again.", "Ordered, waited, starved, left.", "My burger is still on its way, I guess."};

    private String reviewText(Mood mood) {
        List<String> texts = data.reviewTexts(mood.name().toLowerCase());
        if (texts.isEmpty()) return mood == Mood.GOOD ? "Great burger!" : mood == Mood.MEH ? "It was okay." : "Not what I ordered.";
        return texts.get(ThreadLocalRandom.current().nextInt(texts.size()));
    }

    // ---------------------------------------------------------------------------------
    // Ranking
    // ---------------------------------------------------------------------------------

    /** Players by money earned serving, richest first. */
    public synchronized List<Player> richest(int max) {
        return players.values().stream().filter(p -> p.earned > 0 || p.served > 0)
                .sorted(Comparator.comparingLong((Player p) -> p.earned).reversed()).limit(max).toList();
    }

    /** Burgerias by rating (then by number of reviews, then earnings); only those with at least one review. */
    public synchronized List<Team> bestRated(int max) {
        return teams.values().stream().filter(t -> !t.reviews.isEmpty())
                .sorted(Comparator.comparingDouble(Team::rating).reversed()
                        .thenComparing(Comparator.comparingInt((Team t) -> t.reviews.size()).reversed())
                        .thenComparing(Comparator.comparingLong((Team t) -> t.earned).reversed()))
                .limit(max).toList();
    }

    public static String stars(double rating) {
        int full = (int) Math.round(rating);
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= 5; i++) b.append(i <= full ? '*' : '-');
        return b.toString();
    }
}
