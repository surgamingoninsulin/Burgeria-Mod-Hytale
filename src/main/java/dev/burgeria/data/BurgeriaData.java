package dev.burgeria.data;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * All data-driven content, loaded from the plugin's data folder.
 * On first start the defaults bundled in the jar (burgeria/defaults/*.json) are copied there,
 * settings are edited in-game with /burgeriaadmin, which also reloads the other files.
 */
public final class BurgeriaData {

    /** Burger layer kinds, same numbering as the original pack (trends use 1..4). */
    public enum LayerType {
        BUN(0), MAIN(1), VEGGIE(2), SAUCE(3), EXTRA(4);
        public final int id;
        LayerType(int id) { this.id = id; }
        public static LayerType parse(String s) {
            return switch (s.toLowerCase()) {
                case "bun" -> BUN;
                case "main", "meat" -> MAIN;
                case "veggie", "vegetable" -> VEGGIE;
                case "sauce" -> SAUCE;
                default -> EXTRA;
            };
        }
    }

    /**
     * What customers can order. item is the prepared form (cut / grilled); raw lists the unprepared items that also
     * count for this layer, but for half the points.
     */
    public record Ingredient(String item, LayerType type, double price, double extraPrice, double favor,
                             int chapter, String bottom, String license, List<String> raw) {
        public boolean isBunTop() { return type == LayerType.BUN && bottom != null; }
    }

    /** One layer of a delivered burger: the ingredient it counts as, and whether it was raw (half points). */
    public record Layer(String item, String key, boolean raw, boolean overcooked) {
        public Layer(String item, String key, boolean raw) {
            this(item, key, raw, false);
        }
    }

    /**
     * Overcooked food is "Burgeria_Overcooked_<name>" for the cooked "Burgeria_<name>" (made by
     * tools/generate_assets.py for every Grill Pan, Deep Fryer and Cooking Pot result). Null when there is none.
     */
    public static String overcookedOf(String cooked) {
        return cooked != null && cooked.startsWith("Burgeria_") && !cooked.startsWith(OVERCOOKED)
                ? OVERCOOKED + cooked.substring("Burgeria_".length()) : null;
    }

    /** The cooked food an overcooked one is made from, or null when the item is not overcooked. */
    public static String cookedOf(String item) {
        return item != null && item.startsWith(OVERCOOKED) ? "Burgeria_" + item.substring(OVERCOOKED.length()) : null;
    }

    private static final String OVERCOOKED = "Burgeria_Overcooked_";

    /** Work stations (stations.json). */
    public record Cut(String input, List<Map.Entry<String, Integer>> output) {}
    public record Grill(String input, String output, double seconds) {}
    /** A Cooking Pot recipe: every input slot lists the items that fit it ("a|b" in the JSON). */
    public record Pot(List<List<String>> input, String output, int qty, double seconds, String container) {}
    /** A Sauce Basin recipe (0.5.2): like a pot recipe; heat 0 = none, 1 = a Trork Burner under the basin,
     *  2 = a superheated one ("heat": true / "super" in stations.json). */
    public record Sauce(List<List<String>> input, String output, int qty, double seconds, int heat) {}
    public static final class Stations {
        public int chops = 3, prepMaxLayers = 14;
        /** How many of one food the Grill Pan holds (it takes the stack in your hand, one kind at a time). */
        public int panMaxStack = 100;
        public int boardMaxStack = 100;
        public boolean grillNeedsLitFire = true;
        public double serveRange = 8;
        public double kitchenRange = 12;
        /** Multiplies layerHeights (tune how tightly items stack on the prep station). */
        public double layerHeightScale = 1.0;
        public Map<String, Cut> cutting = Map.of();
        public Map<String, Grill> grill = Map.of();
        /** Deep Fryer recipes (fries and snacks): same shape as the grill's. The fryer heats itself. */
        public Map<String, Grill> fryer = Map.of();
        /**
         * Food left on the heat after it is done: overcooked after overcookSeconds (still sells, but most customers
         * write a bad review), burnt after burnSeconds more (Burnt Food: only good for the bin). 0 = off.
         */
        public double overcookSeconds = 20, burnSeconds = 20;
        /** Share of customers who like their food well done (overcooked is fine for them). */
        public double wellDoneChance = 0.2;
        public String burnt = "Burgeria_Burnt_Food";
        /** What a Magic Arm stacks on a prep station, bottom first, and what it packs the finished burger as. */
        public List<String> assembly = List.of("Burgeria_Bun_Bottom", "Burgeria_Patty_Cooked", "Burgeria_Tomato_Slice",
                "Burgeria_Lettuce_Leaf", "Burgeria_Onion_Rings", "Burgeria_Bun_Top");
        public String assemblyOutput = "Burgeria_Burger";
        public List<Pot> pot = List.of();
        public int potSlots = 6;
        public String bowl = "Burgeria_Bowl";
        /** Block ids that always heat a pan or pot standing on them. */
        public List<String> heatSources = List.of("Burgeria_Stove", "Burgeria_Campfire");
        /** Damage per second to a player standing on a Kitchen Stove without sneaking (Farmer's Delight: half a heart). 0 = off. */
        public double stoveDamage = 5;

        public boolean potIngredient(String item) {
            for (Pot p : pot) for (List<String> slot : p.input()) if (slot.contains(item)) return true;
            return false;
        }

        /** What to hold to take a serving of this pot output: null/empty = nothing (empty hand). */
        public String containerFor(String output) {
            if (output != null && output.equals(burnt)) return "";
            if (cookedOf(output) != null) output = cookedOf(output);
            for (Pot p : pot) if (p.output().equals(output)) return p.container() == null ? bowl : p.container();
            return bowl;
        }

        public boolean potOutput(String item) {
            if (item != null && cookedOf(item) != null) item = cookedOf(item);
            for (Pot p : pot) if (p.output().equals(item)) return true;
            return false;
        }

        /** 0.8.5 Kitchen Mixer recipes (stations.json "mixer"): like the pot, but mixed by hand without heat. */
        public List<Pot> mixer = List.of();

        public Pot mixerRecipe(List<String> items) {
            for (Pot p : mixer) if (p.input().size() == items.size() && matches(p.input(), new ArrayList<>(items), 0)) return p;
            return null;
        }

        public boolean mixerIngredient(String item) {
            for (Pot p : mixer) for (List<String> slot : p.input()) if (slot.contains(item)) return true;
            return false;
        }

        public boolean mixerOutput(String item) {
            for (Pot p : mixer) if (p.output().equals(item)) return true;
            return false;
        }

        /** Sauce Basin recipes (stations.json "sauces"). */
        public List<Sauce> sauces = List.of();

        /** The sauce recipe whose inputs are exactly these items (any order), or null. */
        public Sauce sauceRecipe(List<String> items) {
            for (Sauce p : sauces) if (p.input().size() == items.size() && matches(p.input(), new ArrayList<>(items), 0)) return p;
            return null;
        }

        public boolean sauceIngredient(String item) {
            for (Sauce p : sauces) for (List<String> slot : p.input()) if (slot.contains(item)) return true;
            return false;
        }

        public boolean sauceOutput(String item) {
            for (Sauce p : sauces) if (p.output().equals(item)) return true;
            return false;
        }

        /** The recipe whose inputs are exactly these items (any order), or null. */
        public Pot potRecipe(List<String> items) {
            for (Pot p : pot) if (p.input().size() == items.size() && matches(p.input(), new ArrayList<>(items), 0)) return p;
            return null;
        }

        private static boolean matches(List<List<String>> slots, List<String> left, int i) {
            if (i == slots.size()) return left.isEmpty();
            for (int k = 0; k < left.size(); k++) {
                if (!slots.get(i).contains(left.get(k))) continue;
                String taken = left.remove(k);
                boolean ok = matches(slots, left, i + 1);
                left.add(k, taken);
                if (ok) return true;
            }
            return false;
        }
        /** Height in blocks of one item lying on a station (from the models), for stacking. */
        public Map<String, Double> layerHeights = Map.of();
        public double layerHeight(String item) { return layerHeights.getOrDefault(item, 0.06); }
        /** How far an item's model reaches below its origin (blocks); it is raised by this to sit on the layer below. */
        public Map<String, Double> layerLift = Map.of();
        public double layerLift(String item) { return layerLift.getOrDefault(item, 0.0); }
        /** How wide an item's model is (blocks, at its normal size); stations scale items to fit. */
        public Map<String, Double> layerWidth = Map.of();
        public double layerWidth(String item) { return layerWidth.getOrDefault(item, 0.3); }
        /** Display scale that makes this item about `target` blocks wide (kept between 0.2x and 3x). */
        public float fit(String item, double target) {
            // Item entities ignore EntityScaleComponent (tested in game: the layers stayed their own size and the
            // stack got gaps), so displays are drawn at the item's own size; food models are made big enough instead
            // (tools/generate_assets.py: CustomModelScale 0.85).
            return 1f;
        }
    }

    public record CustomerType(String role, List<String> names) {}

    public record Coin(String item, int value) {}

    /** A product licence (licenses.json). Ingredients name theirs with "license"; price 0 = everybody owns it. */
    /** A product licence; row/col place it in the Licence Book's skill tree, requires = licences needed first. */
    public record License(String id, String name, String description, String icon, long price, int row, int col,
                          List<String> requires, List<String> keywords) {
        public boolean free() { return price <= 0; }
    }

    /**
     * 0.8.5: the licence that covers an item: its ingredient's (or the ingredient it is the raw form of), else the
     * first licence whose "keywords" (licenses.json) appear in the item id (Bowl of Cream, Butter -> Dairy), else null.
     */
    public String licenceOf(String item) {
        Ingredient own = ingredient(item);
        if (own != null && own.license() != null) return own.license();
        for (Ingredient i : ingredients().values())
            if (i.raw() != null && i.raw().contains(item) && i.license() != null) return i.license();
        for (License l : licenses().values())
            for (String k : l.keywords()) if (item.contains(k)) return l.id();
        return own == null ? null : own.license();
    }

    public static final class Settings {
        public int tickMillis = 100;
        public double walkSpeed = 2.0;
        public int spawnSecondsMin = 5, spawnSecondsMax = 10;
        public double spawnDistance = 8, despawnDistance = 10, queueSpacing = 1.3, queueOffsetZ = 1.5;
        /** Waiting area: how far from the counter (blocks) its Waiting Benches and Waiting Area Floor count, and the
         *  chance that a customer who has ordered sits down on a free bench seat (else they stand on the floor). */
        public double waitingRange = 12, sitChance = 0.6;
        /** BunBank: each customer's chance (picked between min and max) to use an ATM before queueing. */
        public double atmChanceMin = 0.02, atmChanceMax = 0.06;
        /** Dev mode (testing): the Manager PC shows its Dev Tools app (reset every unlock). Off by default. */
        public boolean devMode = false;
        /** 0.8.3 difficulty: 0 Chill (no patience, nobody walks out), 1 Easy, 2 Normal, 3 Hard. */
        public int difficulty = 2;
        /** Patience in real seconds at Easy / Normal / Hard (from joining the queue until the order is on a Pickup
         *  Counter); seated on a bench it runs down at half speed. */
        public double patienceEasy = 360, patienceNormal = 240, patienceHard = 150;
        /** Each customer who walked out angry keeps this many fewer customers coming (fraction), for angryDays days; at
         *  most angryMaxDrop in all, so the shop never empties. */
        public double angryDrop = 0.1, angryMaxDrop = 0.5;
        public int angryDays = 3;
        /** 0.8.5 staff: daily wage range of job candidates, unpaid work days before staff call in sick, the fine added
         *  (on top of double the owed wages) when they stay unpaid after that, and the training cost per level. */
        public int staffWageMin = 40, staffWageMax = 120, staffUnpaidDays = 5, staffFine = 250, staffTrainCost = 150;
        /** 0.8.5 sides: chance a customer also wants fries / nuggets (needs a Deep Fryer near the counter), chance that
         *  side comes with a dip (needs a Kitchen Mixer near), and what each pays on top of the burger. */
        public double sideChance = 0.35, dipChance = 0.6;
        public int sidePrice = 12, dipPrice = 4;
        /** 0.8.5 health inspector: bad reviews among the last 10 that bring a visit, real minutes between visits, the
         *  fine for an F grade, the chance of a surprise visit at the start of each opening day. */
        public int inspectorBadReviews = 4, inspectorCooldownMinutes = 40, inspectorFine = 300;
        public double inspectorSurpriseChance = 0.15;
        public int queueLength = 7;
        public float yawWalking = 90, yawFacingCounter = 180;
        public int openHour = 6, lastSpawnHour = 18, closeHour = 20;
        public int minMenuMains = 3, maxOrderLayers = 14;
        public double reputationPriceBonusPerLevel = 0.2;
        public int chapterGateUntilLevel = 25, levelsPerChapter = 5;
        public List<Coin> coins = new ArrayList<>();

        public Settings copy() {
            Settings c = new Settings();
            c.tickMillis = tickMillis; c.walkSpeed = walkSpeed;
            c.spawnSecondsMin = spawnSecondsMin; c.spawnSecondsMax = spawnSecondsMax;
            c.spawnDistance = spawnDistance; c.despawnDistance = despawnDistance;
            c.queueSpacing = queueSpacing; c.queueOffsetZ = queueOffsetZ; c.queueLength = queueLength;
            c.waitingRange = waitingRange; c.sitChance = sitChance;
            c.atmChanceMin = atmChanceMin; c.atmChanceMax = atmChanceMax;
            c.devMode = devMode;
            c.difficulty = difficulty; c.patienceEasy = patienceEasy; c.patienceNormal = patienceNormal;
            c.patienceHard = patienceHard; c.angryDrop = angryDrop; c.angryMaxDrop = angryMaxDrop; c.angryDays = angryDays;
            c.staffWageMin = staffWageMin; c.staffWageMax = staffWageMax; c.staffUnpaidDays = staffUnpaidDays;
            c.staffFine = staffFine; c.staffTrainCost = staffTrainCost;
            c.sideChance = sideChance; c.dipChance = dipChance; c.sidePrice = sidePrice; c.dipPrice = dipPrice;
            c.inspectorBadReviews = inspectorBadReviews; c.inspectorCooldownMinutes = inspectorCooldownMinutes;
            c.inspectorFine = inspectorFine; c.inspectorSurpriseChance = inspectorSurpriseChance;
            c.yawWalking = yawWalking; c.yawFacingCounter = yawFacingCounter;
            c.openHour = openHour; c.lastSpawnHour = lastSpawnHour; c.closeHour = closeHour;
            c.minMenuMains = minMenuMains; c.maxOrderLayers = maxOrderLayers;
            c.reputationPriceBonusPerLevel = reputationPriceBonusPerLevel;
            c.chapterGateUntilLevel = chapterGateUntilLevel; c.levelsPerChapter = levelsPerChapter;
            c.coins = new ArrayList<>(coins);
            return c;
        }
    }

    /** Permission node for /burgeriaadmin (operators have it through "*"). */
    public static final String PERM_ADMIN = "burgeria.admin";
    /** Permission node for granting/revoking PERM_ADMIN to other players (operators only by default). */
    public static final String PERM_MANAGE = "burgeria.admin.manage";

    private final Path dir;
    private Settings settings = new Settings();
    private Map<String, Ingredient> ingredients = Map.of();
    private List<CustomerType> customers = List.of();
    private Map<String, License> licenses = Map.of();
    private Map<String, List<String>> rawOf = Map.of();
    private Stations stations = new Stations();

    public BurgeriaData(Path dir) {
        this.dir = dir;
    }

    public Path dir() { return dir; }

    private volatile Map<String, List<String>> reviewTexts = Map.of();

    /** What customers write in a review of this mood ("good", "meh", "bad"), from reviews.json. */
    public List<String> reviewTexts(String mood) { return reviewTexts.getOrDefault(mood, List.of()); }
    public Settings settings() { return settings; }
    public Map<String, Ingredient> ingredients() { return ingredients; }
    public Ingredient ingredient(String itemId) { return itemId == null ? null : ingredients.get(itemId); }
    public List<CustomerType> customers() { return customers; }
    /** Licences in shop order. */
    public Map<String, License> licenses() { return licenses; }
    public License license(String id) { return id == null ? null : licenses.get(id); }
    public Stations stations() { return stations; }

    /** True when the item can go on a burger: an ingredient or a raw form of one. */
    public boolean isLayer(String item) {
        return item != null && (ingredients.containsKey(item) || rawOf.containsKey(item));
    }

    /**
     * What a burger layer counts as. An ingredient counts as itself; a raw item as the ingredient it is a raw form
     * of, preferring the one the order wants at this position, then any the order contains.
     */
    public Layer resolve(String item, List<String> order, int index) {
        String cooked = cookedOf(item);
        if (cooked != null) {
            // overcooked food counts as the food it was (the customer may not like it: CounterManager.serve)
            Layer l = resolve(cooked, order, index);
            return new Layer(item, l.key(), l.raw(), true);
        }
        if (ingredients.containsKey(item)) return new Layer(item, item, false);
        List<String> options = rawOf.get(item);
        if (options == null || options.isEmpty()) return new Layer(item, item, false);
        if (order != null) {
            if (index >= 0 && index < order.size() && options.contains(order.get(index))) return new Layer(item, order.get(index), true);
            for (String o : options) if (order.contains(o)) return new Layer(item, o, true);
        }
        return new Layer(item, options.get(0), true);
    }

    /**
     * Older menus list raw items that are no longer ingredients themselves (Food_Bread, lettuce...): swap each for
     * the prepared ingredient(s) it is the raw form of. Returns true when the menu changed.
     */
    /** Ingredients that were replaced by another item (old counter menus are switched over). */
    private static final Map<String, String> RENAMED = Map.of("Burgeria_Egg_Fried", "Burgeria_Egg_Baked");

    public boolean migrateMenu(List<String> menu) {
        boolean changed = false;
        List<String> out = new ArrayList<>();
        for (String id : menu) {
            String renamed = RENAMED.get(id);
            if (renamed != null) {
                changed = true;
                if (!out.contains(renamed)) out.add(renamed);
            } else if (!ingredients.containsKey(id) && rawOf.containsKey(id)) {
                changed = true;
                for (String o : rawOf.get(id)) if (!out.contains(o) && !menu.contains(o)) out.add(o);
            } else if (!out.contains(id)) out.add(id);
        }
        if (changed) {
            menu.clear();
            menu.addAll(out);
        }
        return changed;
    }

    public List<Layer> resolveAll(List<String> burger, List<String> order) {
        List<Layer> out = new ArrayList<>();
        for (int i = 0; i < burger.size(); i++) out.add(resolve(burger.get(i), order, i));
        return out;
    }

    /** (Re)loads everything. Returns a short summary for chat/logs. */
    public String load() throws IOException {
        Files.createDirectories(dir);
        boolean resetCoins = upgradeDefaults();
        for (String f : new String[]{"settings.json", "ingredients.json", "customers.json", "licenses.json", "stations.json", "reviews.json"}) copyDefault(f);
        mergeNote = "";
        mergeDefaults("stations.json");
        mergeDefaults("customers.json"); // people made later with the NPC Maker tool join an existing world
        Map<String, List<String>> rev = new LinkedHashMap<>();
        Map<String, Object> ro = read("reviews.json");
        for (String mood : new String[]{"good", "meh", "bad"}) rev.put(mood, List.copyOf(Json.strings(ro, mood)));
        reviewTexts = rev;

        Map<String, Object> s = read("settings.json");
        Settings st = new Settings();
        st.tickMillis = Math.max(20, Json.integer(s, "tickMillis", st.tickMillis));
        st.walkSpeed = Json.num(s, "walkSpeed", st.walkSpeed);
        st.spawnSecondsMin = Json.integer(s, "spawnSecondsMin", st.spawnSecondsMin);
        st.spawnSecondsMax = Math.max(st.spawnSecondsMin, Json.integer(s, "spawnSecondsMax", st.spawnSecondsMax));
        st.spawnDistance = Json.num(s, "spawnDistance", st.spawnDistance);
        st.despawnDistance = Json.num(s, "despawnDistance", st.despawnDistance);
        st.queueSpacing = Json.num(s, "queueSpacing", st.queueSpacing);
        st.waitingRange = Json.num(s, "waitingRange", st.waitingRange);
        st.sitChance = Json.num(s, "sitChance", st.sitChance);
        st.atmChanceMin = Json.num(s, "atmChanceMin", st.atmChanceMin);
        st.atmChanceMax = Json.num(s, "atmChanceMax", st.atmChanceMax);
        Object dev = s.get("devMode");
        if (dev instanceof Boolean b) st.devMode = b;
        else if (dev instanceof Number n) st.devMode = n.doubleValue() != 0;
        st.difficulty = Math.max(0, Math.min(3, Json.integer(s, "difficulty", st.difficulty)));
        st.patienceEasy = Json.num(s, "patienceEasy", st.patienceEasy);
        st.patienceNormal = Json.num(s, "patienceNormal", st.patienceNormal);
        st.patienceHard = Json.num(s, "patienceHard", st.patienceHard);
        st.angryDrop = Json.num(s, "angryDrop", st.angryDrop);
        st.angryMaxDrop = Json.num(s, "angryMaxDrop", st.angryMaxDrop);
        st.angryDays = Json.integer(s, "angryDays", st.angryDays);
        st.staffWageMin = Json.integer(s, "staffWageMin", st.staffWageMin);
        st.staffWageMax = Json.integer(s, "staffWageMax", st.staffWageMax);
        st.staffUnpaidDays = Json.integer(s, "staffUnpaidDays", st.staffUnpaidDays);
        st.staffFine = Json.integer(s, "staffFine", st.staffFine);
        st.staffTrainCost = Json.integer(s, "staffTrainCost", st.staffTrainCost);
        st.sideChance = Json.num(s, "sideChance", st.sideChance);
        st.dipChance = Json.num(s, "dipChance", st.dipChance);
        st.sidePrice = Json.integer(s, "sidePrice", st.sidePrice);
        st.dipPrice = Json.integer(s, "dipPrice", st.dipPrice);
        st.inspectorBadReviews = Json.integer(s, "inspectorBadReviews", st.inspectorBadReviews);
        st.inspectorCooldownMinutes = Json.integer(s, "inspectorCooldownMinutes", st.inspectorCooldownMinutes);
        st.inspectorFine = Json.integer(s, "inspectorFine", st.inspectorFine);
        st.inspectorSurpriseChance = Json.num(s, "inspectorSurpriseChance", st.inspectorSurpriseChance);
        st.queueOffsetZ = Json.num(s, "queueOffsetZ", st.queueOffsetZ);
        st.queueLength = Json.integer(s, "queueLength", st.queueLength);
        st.yawWalking = (float) Json.num(s, "yawWalkingDegrees", st.yawWalking);
        st.yawFacingCounter = (float) Json.num(s, "yawFacingCounterDegrees", st.yawFacingCounter);
        st.openHour = Json.integer(s, "openHour", st.openHour);
        st.lastSpawnHour = Json.integer(s, "lastSpawnHour", st.lastSpawnHour);
        st.closeHour = Json.integer(s, "closeHour", st.closeHour);
        st.minMenuMains = Json.integer(s, "minMenuMains", st.minMenuMains);
        st.maxOrderLayers = Json.integer(s, "maxOrderLayers", st.maxOrderLayers);
        st.reputationPriceBonusPerLevel = Json.num(s, "reputationPriceBonusPerLevel", st.reputationPriceBonusPerLevel);
        st.chapterGateUntilLevel = Json.integer(s, "chapterGateUntilLevel", st.chapterGateUntilLevel);
        st.levelsPerChapter = Json.integer(s, "levelsPerChapter", st.levelsPerChapter);
        for (Map<String, Object> c : Json.objects(s, "coins")) {
            st.coins.add(new Coin(Json.str(c, "item", ""), Json.integer(c, "value", 1)));
        }
        if (resetCoins) {
            // the coins changed from the old Minecraft tiers to Hytale ores: take the new list, keep everything else
            st.coins.clear();
            try (InputStream in = BurgeriaData.class.getClassLoader().getResourceAsStream("burgeria/defaults/settings.json")) {
                if (in == null) throw new IOException("default settings.json missing from the jar");
                for (Map<String, Object> c : Json.objects(Json.parseObject(new String(in.readAllBytes(), StandardCharsets.UTF_8)), "coins")) {
                    st.coins.add(new Coin(Json.str(c, "item", ""), Json.integer(c, "value", 1)));
                }
            }
        }
        st.coins.sort((a, b) -> Integer.compare(b.value(), a.value()));

        Map<String, License> lic = new LinkedHashMap<>();
        for (Map<String, Object> o : Json.objects(read("licenses.json"), "licenses")) {
            String id = Json.str(o, "id", null);
            if (id == null) continue;
            List<String> req = new ArrayList<>();
            if (o.get("requires") instanceof List<?> rl) for (Object r : rl) if (r != null) req.add(r.toString());
            lic.put(id, new License(id, Json.str(o, "name", id), Json.str(o, "description", ""),
                    Json.str(o, "icon", null), (long) Json.num(o, "price", 0), Json.integer(o, "row", -1),
                    Json.integer(o, "col", -1), List.copyOf(req), List.copyOf(Json.strings(o, "keywords"))));
        }

        Map<String, Ingredient> ing = new LinkedHashMap<>();
        for (Map<String, Object> o : Json.objects(read("ingredients.json"), "ingredients")) {
            String item = Json.str(o, "item", null);
            if (item == null) continue;
            ing.put(item, new Ingredient(item, LayerType.parse(Json.str(o, "type", "extra")),
                    Json.num(o, "price", 1), Json.num(o, "extraPrice", 0), Json.num(o, "favor", 0.5),
                    Json.integer(o, "chapter", 1), Json.str(o, "bottom", null), Json.str(o, "license", null),
                    List.copyOf(Json.strings(o, "raw"))));
        }
        Map<String, List<String>> raw = new LinkedHashMap<>();
        for (Ingredient i : ing.values()) {
            for (String r : i.raw()) if (!ing.containsKey(r)) raw.computeIfAbsent(r, k -> new ArrayList<>()).add(i.item());
        }

        Map<String, Object> so = read("stations.json");
        Stations sta = new Stations();
        sta.chops = Math.max(1, Json.integer(so, "chops", sta.chops));
        sta.panMaxStack = Math.max(1, Json.integer(so, "panMaxStack", sta.panMaxStack));
        sta.boardMaxStack = Math.max(1, Json.integer(so, "boardMaxStack", sta.boardMaxStack));
        sta.prepMaxLayers = Math.max(2, Json.integer(so, "prepMaxLayers", sta.prepMaxLayers));
        sta.serveRange = Json.num(so, "serveRange", sta.serveRange);
        sta.kitchenRange = Math.max(1, Json.num(so, "kitchenRange", sta.kitchenRange));
        sta.layerHeightScale = Json.num(so, "layerHeightScale", sta.layerHeightScale);
        sta.stoveDamage = Math.max(0, Json.num(so, "stoveDamage", sta.stoveDamage));
        Object lit = so.get("grillNeedsLitFire");
        if (lit instanceof Boolean b) sta.grillNeedsLitFire = b;
        Map<String, Cut> cuts = new LinkedHashMap<>();
        for (Map<String, Object> o : Json.objects(so, "cutting")) {
            String in = Json.str(o, "input", null);
            if (in == null) continue;
            List<Map.Entry<String, Integer>> out = new ArrayList<>();
            for (Map<String, Object> x : Json.objects(o, "output")) {
                String id = Json.str(x, "item", null);
                if (id != null) out.add(Map.entry(id, Math.max(1, Json.integer(x, "qty", 1))));
            }
            if (!out.isEmpty()) cuts.put(in, new Cut(in, List.copyOf(out)));
        }
        Map<String, Grill> grills = new LinkedHashMap<>();
        for (Map<String, Object> o : Json.objects(so, "grill")) {
            String in = Json.str(o, "input", null), out = Json.str(o, "output", null);
            if (in != null && out != null) grills.put(in, new Grill(in, out, Math.max(1, Json.num(o, "seconds", 10))));
        }
        List<Pot> pots = new ArrayList<>();
        for (Map<String, Object> o : Json.objects(so, "pot")) {
            String out = Json.str(o, "output", null);
            List<List<String>> in = new ArrayList<>();
            for (String slot : Json.strings(o, "input")) in.add(List.of(slot.split("[|]")));
            if (out != null && !in.isEmpty())
                pots.add(new Pot(List.copyOf(in), out, Math.max(1, Json.integer(o, "qty", 1)), Math.max(1, Json.num(o, "seconds", 15)),
                        o.containsKey("container") ? Json.str(o, "container", "") : null));
        }
        sta.pot = List.copyOf(pots);
        List<Pot> mixes = new ArrayList<>();
        for (Map<String, Object> o : Json.objects(so, "mixer")) {
            String out = Json.str(o, "output", null);
            List<List<String>> in = new ArrayList<>();
            for (String slot : Json.strings(o, "input")) in.add(List.of(slot.split("[|]")));
            if (out != null && !in.isEmpty())
                mixes.add(new Pot(List.copyOf(in), out, Math.max(1, Json.integer(o, "qty", 1)), Math.max(1, Json.num(o, "seconds", 8)),
                        Json.str(o, "container", "")));
        }
        sta.mixer = List.copyOf(mixes);
        List<Sauce> sauces = new ArrayList<>();
        for (Map<String, Object> o : Json.objects(so, "sauces")) {
            String out = Json.str(o, "output", null);
            List<List<String>> in = new ArrayList<>();
            for (String slot : Json.strings(o, "input")) in.add(List.of(slot.split("[|]")));
            if (out != null && !in.isEmpty())
                sauces.add(new Sauce(List.copyOf(in), out, Math.max(1, Json.integer(o, "qty", 4)), Math.max(1, Json.num(o, "seconds", 8)),
                        "super".equals(o.get("heat")) ? 2 : Boolean.TRUE.equals(o.get("heat")) ? 1 : 0));
        }
        sta.sauces = List.copyOf(sauces);
        sta.potSlots = Math.max(1, Math.min(8, Json.integer(so, "potSlots", sta.potSlots)));
        sta.bowl = Json.str(so, "bowl", sta.bowl);
        List<String> heat = Json.strings(so, "heatSources");
        if (!heat.isEmpty()) sta.heatSources = List.copyOf(heat);
        Map<String, Double> heights = new LinkedHashMap<>();
        if (so.get("layerHeights") instanceof Map<?, ?> hm) {
            for (Map.Entry<?, ?> e : hm.entrySet()) if (e.getValue() instanceof Number n) heights.put(String.valueOf(e.getKey()), n.doubleValue());
        }
        Map<String, Grill> fries = new LinkedHashMap<>();
        for (Map<String, Object> o : Json.objects(so, "fryer")) {
            String in = Json.str(o, "input", null), out = Json.str(o, "output", null);
            if (in != null && out != null) fries.put(in, new Grill(in, out, Math.max(1, Json.num(o, "seconds", 8))));
        }
        sta.fryer = Collections.unmodifiableMap(fries);
        if (so.get("overcook") instanceof Map<?, ?> om) {
            @SuppressWarnings("unchecked") Map<String, Object> oc = (Map<String, Object>) om;
            sta.overcookSeconds = Math.max(0, Json.num(oc, "overcookSeconds", sta.overcookSeconds));
            sta.burnSeconds = Math.max(0, Json.num(oc, "burnSeconds", sta.burnSeconds));
            sta.wellDoneChance = Math.max(0, Math.min(1, Json.num(oc, "wellDoneChance", sta.wellDoneChance)));
            sta.burnt = Json.str(oc, "burnt", sta.burnt);
        }
        if (so.get("assembly") instanceof Map<?, ?> am) {
            @SuppressWarnings("unchecked") Map<String, Object> a = (Map<String, Object>) am;
            List<String> layers = Json.strings(a, "layers");
            if (!layers.isEmpty()) sta.assembly = List.copyOf(layers);
            sta.assemblyOutput = Json.str(a, "output", sta.assemblyOutput);
        }
        sta.cutting = Collections.unmodifiableMap(cuts);
        sta.grill = Collections.unmodifiableMap(grills);
        sta.layerHeights = Collections.unmodifiableMap(heights);
        Map<String, Double> lifts = new LinkedHashMap<>();
        if (so.get("layerLift") instanceof Map<?, ?> lm) {
            for (Map.Entry<?, ?> e : lm.entrySet()) if (e.getValue() instanceof Number n) lifts.put(String.valueOf(e.getKey()), n.doubleValue());
        }
        sta.layerLift = Collections.unmodifiableMap(lifts);
        Map<String, Double> widths = new LinkedHashMap<>();
        if (so.get("layerWidth") instanceof Map<?, ?> wm) {
            for (Map.Entry<?, ?> e : wm.entrySet()) if (e.getValue() instanceof Number n) widths.put(String.valueOf(e.getKey()), n.doubleValue());
        }
        sta.layerWidth = Collections.unmodifiableMap(widths);

        List<CustomerType> cust = new ArrayList<>();
        for (Map<String, Object> o : Json.objects(read("customers.json"), "customers")) {
            String role = Json.str(o, "role", null);
            if (role == null) role = "Burgeria_Customer_" + Json.str(o, "appearance", "Kweebec_Sapling");
            List<String> names = Json.strings(o, "names");
            if (names.isEmpty()) names = List.of("Customer");
            cust.add(new CustomerType(role, names));
        }

        this.settings = st;
        this.ingredients = Collections.unmodifiableMap(ing);
        this.customers = List.copyOf(cust);
        this.licenses = Collections.unmodifiableMap(lic);
        this.rawOf = Collections.unmodifiableMap(raw);
        this.stations = sta;
        if (resetCoins) saveSettings(st);
        return ing.size() + " ingredients, " + lic.size() + " licences, " + cust.size() + " customer types, " + st.coins.size()
                + " coins, " + cuts.size() + " cutting + " + grills.size() + " grill + " + fries.size() + " fryer + " + pots.size()
                + " pot recipes" + mergeNote;
    }

    /** Applies new settings and writes them to settings.json (used by the admin UI). */
    public void saveSettings(Settings st) throws IOException {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("//", "Gameplay tuning. Server owners change these in-game with /burgeriaadmin (it saves this file).");
        o.put("tickMillis", st.tickMillis);
        o.put("walkSpeed", st.walkSpeed);
        o.put("spawnSecondsMin", st.spawnSecondsMin);
        o.put("spawnSecondsMax", st.spawnSecondsMax);
        o.put("spawnDistance", st.spawnDistance);
        o.put("despawnDistance", st.despawnDistance);
        o.put("queueSpacing", st.queueSpacing);
        o.put("waitingRange", st.waitingRange);
        o.put("sitChance", st.sitChance);
        o.put("atmChanceMin", st.atmChanceMin);
        o.put("atmChanceMax", st.atmChanceMax);
        o.put("devMode", st.devMode);
        o.put("difficulty", st.difficulty);
        o.put("patienceEasy", st.patienceEasy);
        o.put("patienceNormal", st.patienceNormal);
        o.put("patienceHard", st.patienceHard);
        o.put("angryDrop", st.angryDrop);
        o.put("angryMaxDrop", st.angryMaxDrop);
        o.put("angryDays", st.angryDays);
        o.put("staffWageMin", st.staffWageMin);
        o.put("staffWageMax", st.staffWageMax);
        o.put("staffUnpaidDays", st.staffUnpaidDays);
        o.put("staffFine", st.staffFine);
        o.put("staffTrainCost", st.staffTrainCost);
        o.put("sideChance", st.sideChance);
        o.put("dipChance", st.dipChance);
        o.put("sidePrice", st.sidePrice);
        o.put("dipPrice", st.dipPrice);
        o.put("inspectorBadReviews", st.inspectorBadReviews);
        o.put("inspectorCooldownMinutes", st.inspectorCooldownMinutes);
        o.put("inspectorFine", st.inspectorFine);
        o.put("inspectorSurpriseChance", st.inspectorSurpriseChance);
        o.put("queueLength", st.queueLength);
        o.put("queueOffsetZ", st.queueOffsetZ);
        o.put("yawWalkingDegrees", st.yawWalking);
        o.put("yawFacingCounterDegrees", st.yawFacingCounter);
        o.put("openHour", st.openHour);
        o.put("lastSpawnHour", st.lastSpawnHour);
        o.put("closeHour", st.closeHour);
        o.put("minMenuMains", st.minMenuMains);
        o.put("maxOrderLayers", st.maxOrderLayers);
        o.put("reputationPriceBonusPerLevel", st.reputationPriceBonusPerLevel);
        o.put("chapterGateUntilLevel", st.chapterGateUntilLevel);
        o.put("levelsPerChapter", st.levelsPerChapter);
        List<Object> coins = new ArrayList<>();
        for (Coin c : st.coins) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("item", c.item());
            m.put("value", c.value());
            coins.add(m);
        }
        o.put("coins", coins);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("settings.json"), Json.write(o), StandardCharsets.UTF_8);
        this.settings = st;
    }

    private Map<String, Object> read(String name) throws IOException {
        String text = Files.readString(dir.resolve(name), StandardCharsets.UTF_8);
        try {
            return Json.parseObject(text);
        } catch (IllegalArgumentException e) {
            throw new IOException(name + ": " + e.getMessage(), e);
        }
    }

    /**
     * Bump when a bundled default changes incompatibly. An outdated ingredients.json is kept as
     * ingredients.json.v<old>-backup and replaced by the new default.
     * Version 2: ingredients switched to vanilla Hytale food.
     * Version 3: ingredients got licences; coins switched to Hytale ores (returns true: reset the coin list).
     * Version 4: ingredients are prepared pieces with raw forms; new poultry licence (licenses.json replaced too).
     * Version 5: more cutting recipes (wild meat, pork, rare fish): stations.json replaced.
     * Version 6: Grill Pan, Cooking Pot (soups) and heat sources: stations.json replaced.
     * Version 7: Kitchen Stove and the modpack's foods (Farmer's Delight & co.): stations.json replaced.
     * Version 8: licences became a skill tree (start: bun, lettuce, tomato; new Butcher licence): licenses.json replaced.
     */
    private static final String DEFAULTS_VERSION = "23";   // 23: Mushroom Slice in the starter licence (ingredients.json replaced)

    private boolean upgradeDefaults() throws IOException {
        Files.createDirectories(dir);
        Path marker = dir.resolve(".defaults-version");
        boolean fresh = !Files.exists(dir.resolve("settings.json"));
        String current = Files.exists(marker) ? Files.readString(marker).trim() : "1";
        if (current.equals(DEFAULTS_VERSION)) return false;
        int old;
        try { old = Integer.parseInt(current); } catch (NumberFormatException e) { old = 1; }
        List<String> replace = new ArrayList<>(List.of("ingredients.json"));
        if (old < 8) replace.add("licenses.json");
        if (old < 22) replace.add("customers.json"); // 21: humans only, every generated person (NPC Maker) is a customer; 22: 12 customers only, employees never come in as customers
        if (old < 20) replace.add("stations.json"); // 9: stacking heights (+ layerLift); 10: layerWidth, panMaxStack; 11: bigger food models; 12: layers overlap (layerHeightScale 0.8); 13: display copies sized to fit; 14: no fried egg, drop-size fix; 15: layerHeightScale 0.96; 16: pan/board take 100 (Hytale stack); 17: exact stacking + tiny gap (no z-fighting); 19: fries only from the Deep Fryer (the merge never removes a recipe, so the grill's fries need a replace); 20: the covered baked egg is sized and stacked like the egg (no gap above it)
        for (String name : replace) {
            Path f = dir.resolve(name);
            if (Files.exists(f)) {
                Files.move(f, dir.resolve(name + ".v" + current + "-backup"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Files.writeString(marker, DEFAULTS_VERSION);
        return !fresh && old < 3;
    }

    /**
     * Adds what is new in the bundled default to the server's copy, keeping everything already there (the owner's own
     * edits included): missing sections ("fryer", "assembly", ...), missing recipes (matched by "input", or "output"
     * for pot recipes) and missing keys in maps (layer heights, ...). Runs on every start, so a new Burgeria version
     * brings its new recipes without replacing the file. The old file is kept as <name>.pre-merge-backup once.
     */
    private String mergeNote = "";

    private void mergeDefaults(String name) {
        Path target = dir.resolve(name);
        try (InputStream in = BurgeriaData.class.getClassLoader().getResourceAsStream("burgeria/defaults/" + name)) {
            if (in == null || !Files.exists(target)) return;
            Map<String, Object> def = Json.parseObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            String text = Files.readString(target, StandardCharsets.UTF_8);
            Map<String, Object> cur = Json.parseObject(text);
            int added = mergeInto(cur, def);
            if (added == 0) return;
            Path backup = dir.resolve(name + ".pre-merge-backup");
            if (!Files.exists(backup)) Files.writeString(backup, text, StandardCharsets.UTF_8);
            Files.writeString(target, Json.write(cur), StandardCharsets.UTF_8);
            mergeNote += "; added " + added + " new default entries to " + name + " (your own entries kept)";
        } catch (IOException | RuntimeException e) {
            mergeNote += "; could not merge new defaults into " + name + ": " + e;
        }
    }

    @SuppressWarnings("unchecked")
    private static int mergeInto(Map<String, Object> cur, Map<String, Object> def) {
        int added = 0;
        for (Map.Entry<String, Object> e : def.entrySet()) {
            String k = e.getKey();
            Object have = cur.get(k), want = e.getValue();
            if (!cur.containsKey(k)) {
                cur.put(k, want);
                added++;
            } else if (have instanceof Map<?, ?> hm && want instanceof Map<?, ?> wm) {
                added += mergeInto((Map<String, Object>) hm, (Map<String, Object>) wm);
            } else if (have instanceof List<?> hl && want instanceof List<?> wl) {
                List<Object> list = (List<Object>) hl;
                java.util.Set<String> keys = new java.util.HashSet<>();
                for (Object o : list) if (o instanceof Map<?, ?> m) keys.add(recipeKey((Map<String, Object>) m));
                for (Object o : wl) {
                    if (!(o instanceof Map<?, ?> m)) continue; // plain lists (heat sources, ...) stay as the owner set them
                    String key = recipeKey((Map<String, Object>) m);
                    if (key != null && keys.add(key)) {
                        list.add(o);
                        added++;
                    }
                }
            }
        }
        return added;
    }

    private static String recipeKey(Map<String, Object> m) {
        if (m.get("appearance") instanceof String a) return "appearance:" + a; // customers.json
        Object in = m.get("input");
        if (in instanceof String s) return "in:" + s;
        Object out = m.get("output");
        return out instanceof String s ? "out:" + s : null;
    }

    private void copyDefault(String name) throws IOException {
        Path target = dir.resolve(name);
        if (Files.exists(target)) return;
        try (InputStream in = BurgeriaData.class.getClassLoader().getResourceAsStream("burgeria/defaults/" + name)) {
            if (in == null) throw new IOException("default " + name + " missing from the jar");
            Files.copy(in, target);
        }
    }
}
