package dev.burgeria.game;

import dev.burgeria.data.BurgeriaData;
import dev.burgeria.data.BurgeriaData.Ingredient;
import dev.burgeria.data.BurgeriaData.LayerType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Burger rules, ported 1:1 from the pack's counter_functions.js:
 * order generation, scoring, pricing, reputation and the 6-hourly "trend".
 * Orders and burgers are lists of Hytale item ids, bottom layer first.
 */
public final class OrderLogic {
    private OrderLogic() {}

    private static int rnd(int min, int max) {
        return ThreadLocalRandom.current().nextInt(min, max + 1);
    }

    // ---- reputation --------------------------------------------------------------------

    /** Level i needs (50 + 50i) * i / 2 total reputation. */
    public static int reputationLevel(int reputation) {
        for (int i = 1; i <= 100; i++) if ((50 + 50 * i) * i / 2 > reputation) return i - 1;
        return 100;
    }

    public static int reputationForLevel(int level) {
        return (50 + 50 * level) * level / 2;
    }

    public static String reputationText(int reputation) {
        int lvl = reputationLevel(reputation);
        return "Reputation Lv." + lvl + " (" + (reputation - reputationForLevel(lvl)) + "/" + ((lvl + 1) * 50) + ")";
    }

    /** True while the menu is "too easy" for the shop's level: reputation stops growing (original menurequired). */
    public static boolean menuBlocksReputation(List<String> menu, int reputation, BurgeriaData data) {
        BurgeriaData.Settings s = data.settings();
        int lvl = reputationLevel(reputation);
        if (lvl >= s.chapterGateUntilLevel) return false;
        int fresh = 0;
        for (String id : menu) {
            Ingredient ing = data.ingredient(id);
            if (ing != null && lvl < ing.chapter() * s.levelsPerChapter) fresh++;
        }
        return fresh < 3;
    }

    // ---- trend: two layer types that are "hot"/"not" for 6 real-time hours --------------

    private static final String RANDOM_STR = TrendTable.RANDOM_STR;
    private static final String STR_MAP = "0123456789:;<=>?@ABCDEFGHIJKLM";

    /** [hot type, cold type]; types 1..4 are burger layers (5..6 were pizza). */
    public static int[] trend() {
        long slot = System.currentTimeMillis() / (1000L * 3600 * 6);
        int number = STR_MAP.indexOf(RANDOM_STR.charAt((int) (slot % 1461)));
        int a = number / 5 + 1;
        int b = number % 5 + 1;
        if (a <= b) b += 1;
        return new int[]{a, b};
    }

    public static String trendText() {
        int[] t = trend();
        return "Trending: " + typeName(t[0]) + " (x2 price)  |  Out of fashion: " + typeName(t[1]);
    }

    private static String typeName(int t) {
        for (LayerType l : LayerType.values()) if (l.id == t) return l.name().toLowerCase();
        return "pizza";
    }

    // ---- orders ------------------------------------------------------------------------

    /** Random order from the menu: bottom bun, random fillings, matching top bun. */
    public static List<String> randomOrder(List<String> menu, BurgeriaData data) {
        List<String> tops = new ArrayList<>();
        List<String> fillings = new ArrayList<>();
        for (String id : menu) {
            Ingredient ing = data.ingredient(id);
            if (ing == null) continue;
            if (ing.type() == LayerType.BUN) {
                if (ing.isBunTop() && menu.contains(ing.bottom())) tops.add(id);
            } else fillings.add(id);
        }
        List<String> order = new ArrayList<>();
        if (tops.isEmpty() || fillings.isEmpty()) return order;
        String top = tops.get(rnd(0, tops.size() - 1));
        order.add(data.ingredient(top).bottom());
        boolean[] seenType = new boolean[5];
        int max = data.settings().maxOrderLayers;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        while (true) {
            String next = fillings.get(rnd(0, fillings.size() - 1));
            Ingredient ing = data.ingredient(next);
            boolean stop = order.contains(next) && r.nextDouble() < 0.5;
            order.add(next);
            if (seenType[ing.type().id] && ing.favor() < r.nextDouble()) stop = true;
            seenType[ing.type().id] = true;
            if (stop || order.size() >= max) break;
        }
        order.add(top);
        return order;
    }

    /** Menu must contain a bun pair and at least N non-bun, non-sauce fillings. */
    public static String validateMenu(List<String> menu, BurgeriaData data) {
        int mains = 0;
        boolean bunPair = false;
        for (String id : menu) {
            Ingredient ing = data.ingredient(id);
            if (ing == null) continue;
            if (ing.isBunTop() && menu.contains(ing.bottom())) bunPair = true;
            if (ing.type() != LayerType.BUN && ing.type() != LayerType.SAUCE) mains++;
        }
        if (!bunPair) return "The menu needs a matching top AND bottom bun.";
        if (mains < data.settings().minMenuMains)
            return "The menu needs at least " + data.settings().minMenuMains + " fillings that are not buns or sauces.";
        return null;
    }

    // ---- scoring (compareBurgers) ------------------------------------------------------

    private record Layer(int count, Set<String> below) {}

    private static Map<String, Layer> toMap(List<String> burger) {
        Map<String, int[]> counts = new LinkedHashMap<>();
        Map<String, Set<String>> below = new HashMap<>();
        for (int i = 0; i < burger.size(); i++) {
            String cur = burger.get(i);
            counts.computeIfAbsent(cur, k -> new int[1])[0]++;
            Set<String> b = below.computeIfAbsent(cur, k -> new HashSet<>());
            if (i > 0) b.add(burger.get(i - 1));
        }
        Map<String, Layer> out = new LinkedHashMap<>();
        counts.forEach((k, v) -> out.put(k, new Layer(v[0], below.get(k))));
        return out;
    }

    /**
     * 0..1 score of a delivered burger against the order.
     * Missing ingredient -5, too few -3, too many -1, wrong position -1, top bun not on top -3.
     */
    public static double score(List<String> delivered, List<String> order) {
        if (delivered.isEmpty() || order.isEmpty()) return 0;
        double total = 5.0 * Math.min(order.size(), delivered.size()) + 5;
        int amount = 0, layout = 0, lack = 0;
        Map<String, Layer> d = toMap(delivered);
        Map<String, Layer> o = toMap(order);
        for (int i = 0; i < order.size(); i++) {
            String want = order.get(i);
            if (!delivered.contains(want)) lack += 5;
            if (i == order.size() - 1 && delivered.contains(want)
                    && !delivered.get(delivered.size() - 1).equals(want)) lack += 3;
        }
        for (Map.Entry<String, Layer> e : o.entrySet()) {
            Layer got = d.get(e.getKey());
            if (got == null) continue;
            if (got.count() > e.getValue().count()) amount += 1;
            else if (got.count() < e.getValue().count()) amount += 3;
            boolean shared;
            if (got.below().isEmpty() && e.getValue().below().isEmpty()) shared = true;
            else {
                shared = false;
                for (String b : e.getValue().below()) if (got.below().contains(b)) { shared = true; break; }
            }
            if (!shared) layout += 1;
        }
        return Math.max((total - amount - layout - lack) / total, 0);
    }

    /**
     * Score of a burger built from real items (prepared pieces or raw forms): raw layers count as the ingredient
     * they are a raw form of, but each raw layer only earns half: the 0..1 score is scaled by the share of
     * prepared layers (all prepared = x1, all raw = x0.5).
     */
    public static double scoreBuilt(List<String> built, List<String> order, BurgeriaData data) {
        List<BurgeriaData.Layer> layers = data.resolveAll(built, order);
        List<String> keys = new ArrayList<>();
        for (BurgeriaData.Layer l : layers) keys.add(l.key());
        return score(keys, order) * quality(layers);
    }

    /** 1 when every layer is prepared, down to 0.5 when every layer is raw. */
    public static double quality(List<BurgeriaData.Layer> layers) {
        if (layers.isEmpty()) return 1;
        double q = 0;
        for (BurgeriaData.Layer l : layers) q += l.raw() ? 0.5 : 1;
        return q / layers.size();
    }

    /** Price of a built burger: raw layers sell for half. */
    public static double priceBuilt(List<String> built, List<String> order, BurgeriaData data) {
        List<BurgeriaData.Layer> layers = data.resolveAll(built, order);
        List<String> keys = new ArrayList<>();
        for (BurgeriaData.Layer l : layers) keys.add(l.key());
        return price(keys, data) * quality(layers);
    }

    // ---- price & reputation gain -------------------------------------------------------

    public static double price(List<String> burger, BurgeriaData data) {
        int[] t = trend();
        Set<String> unique = new HashSet<>();
        double price = 0, uniPrice = 0;
        for (String id : burger) {
            Ingredient ing = data.ingredient(id);
            if (ing == null) continue;
            int mod = t[0] == ing.type().id ? 2 : 1;
            price += ing.price() * mod;
            if (unique.add(id)) uniPrice += ing.extraPrice() * mod;
        }
        return price + uniPrice * unique.size();
    }

    public static int reputationGain(List<String> burger, BurgeriaData data) {
        int[] t = trend();
        int rep = 0;
        for (String id : burger) {
            Ingredient ing = data.ingredient(id);
            if (ing == null || t[1] == ing.type().id) continue;
            int per = 1 + ing.chapter() / 2;
            if (t[0] == ing.type().id) rep += per;
            rep += per;
        }
        return rep;
    }
}
