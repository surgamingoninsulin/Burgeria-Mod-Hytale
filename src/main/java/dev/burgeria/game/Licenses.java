package dev.burgeria.game;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.data.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which product licences each player owns. Growing, harvesting and eating are never limited: a licence only
 * decides what a player may put on a shop menu (and so sell). Saved in the data folder as licenses-owned.json.
 */
public final class Licenses {

    private final BurgeriaData data;
    private final HytaleLogger log;
    private final Map<UUID, Set<String>> owned = new ConcurrentHashMap<>();

    public Licenses(BurgeriaData data, HytaleLogger log) {
        this.data = data;
        this.log = log;
    }

    /** Everyone whose licences a player may use (their Burgeria team); just the player when not set. */
    private java.util.function.Function<UUID, Set<UUID>> teammates = Set::of;

    /** Told about every licence bought (player, price): the day ticket lists it under Paid. */
    private java.util.function.BiConsumer<UUID, Long> onPaid = (p, n) -> {};

    public void setOnPaid(java.util.function.BiConsumer<UUID, Long> onPaid) { this.onPaid = onPaid; }

    public void setTeammates(java.util.function.Function<UUID, Set<UUID>> teammates) { this.teammates = teammates; }

    private boolean ownsSelf(UUID player, String licenseId) {
        Set<String> set = owned.get(player);
        return set != null && set.contains(licenseId);
    }

    /** Server-wide announcement: "<player> has unlocked <ingredients>". */
    private void announce(UUID player, BurgeriaData.License l) {
        com.hypixel.hytale.server.core.universe.PlayerRef who = com.hypixel.hytale.server.core.universe.Universe.get().getPlayer(player);
        String name = who == null ? "Someone" : who.getUsername();
        List<String> items = names(itemsOf(l.id()));
        String what = items.isEmpty() ? "the " + l.name() : String.join(", ", items) + " (" + l.name() + ")";
        com.hypixel.hytale.server.core.Message msg = com.hypixel.hytale.server.core.Message.raw(name + ": has unlocked " + what + "!");
        for (com.hypixel.hytale.server.core.universe.PlayerRef p : com.hypixel.hytale.server.core.universe.Universe.get().getPlayers()) {
            try {
                p.sendMessage(msg);
            } catch (RuntimeException e) {
                log.atFine().withCause(e).log("Burgeria: could not tell %s about an unlock", p.getUsername());
            }
        }
    }

    private Path file() { return data.dir().resolve("licenses-owned.json"); }

    public void load() {
        owned.clear();
        Path f = file();
        if (!Files.exists(f)) return;
        try {
            Map<String, Object> root = Json.parseObject(Files.readString(f, StandardCharsets.UTF_8));
            Object players = root.get("players");
            if (!(players instanceof Map<?, ?> m)) return;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!(e.getValue() instanceof List<?> ids)) continue;
                Set<String> set = ConcurrentHashMap.newKeySet();
                for (Object id : ids) set.add(String.valueOf(id));
                owned.put(UUID.fromString(String.valueOf(e.getKey())), set);
            }
        } catch (IOException | IllegalArgumentException e) {
            log.atSevere().withCause(e).log("Burgeria: could not read %s", f);
        }
    }

    private synchronized void save() {
        Map<String, Object> players = new LinkedHashMap<>();
        owned.forEach((id, set) -> players.put(id.toString(), new ArrayList<Object>(set)));
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("//", "Product licences each player bought with the Licence Book. Edit with the server stopped.");
        root.put("players", players);
        try {
            Files.createDirectories(data.dir());
            Files.writeString(file(), Json.write(root), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.atSevere().withCause(e).log("Burgeria: could not save %s", file());
        }
    }

    public boolean owns(UUID player, String licenseId) {
        BurgeriaData.License l = data.license(licenseId);
        if (l == null) return true;           // unknown/missing licence: nothing to unlock
        if (l.free()) return true;
        if (ownsSelf(player, licenseId)) return true;
        // licences are shared inside a Burgeria team
        for (UUID mate : teammates.apply(player)) if (!mate.equals(player) && ownsSelf(mate, licenseId)) return true;
        return false;
    }

    /** Whether the player may put this ingredient on a menu. */
    public boolean maySell(UUID player, String item) {
        BurgeriaData.Ingredient ing = data.ingredient(item);
        return ing == null || ing.license() == null || owns(player, ing.license());
    }

    /** Ingredient ids covered by a licence, in ingredients.json order. */
    public List<String> itemsOf(String licenseId) {
        List<String> out = new ArrayList<>();
        for (BurgeriaData.Ingredient ing : data.ingredients().values()) {
            if (licenseId.equals(ing.license())) out.add(ing.item());
        }
        return out;
    }

    /** Buys a licence, paid from the player's BunBank balance (0.8.5). Returns the message to show. */
    public String buy(UUID player, String licenseId, Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        BurgeriaData.License l = data.license(licenseId);
        if (l == null) return "That licence no longer exists.";
        if (owns(player, licenseId)) return "You already own the " + l.name() + ".";
        for (String req : l.requires()) {
            if (!owns(player, req)) {
                BurgeriaData.License r = data.license(req);
                return "Unlock the " + (r == null ? req : r.name()) + " first.";
            }
        }
        // 0.8.5: every Manager PC purchase is paid from the BunBank balance (not coins in your pockets)
        long have = Bank.get().balance(player);
        if (have < l.price()) return "The " + l.name() + " costs " + Coins.format(l.price()) + " - your BunBank balance is "
                + Coins.format(have) + ". Put coins on your card at a BunBank ATM.";
        if (!Bank.get().add(player, -l.price())) return "Could not take " + Coins.format(l.price()) + " from your BunBank balance.";
        owned.computeIfAbsent(player, k -> ConcurrentHashMap.newKeySet()).add(licenseId);
        save();
        onPaid.accept(player, (long) l.price());
        announce(player, l);
        return "Bought the " + l.name() + "! You can now sell: " + String.join(", ", names(itemsOf(licenseId))) + ".";
    }

    /** Can this player buy the licence now (not owned, every required licence owned)? */
    public boolean unlockable(UUID player, String licenseId) {
        BurgeriaData.License l = data.license(licenseId);
        if (l == null || owns(player, licenseId)) return false;
        for (String req : l.requires()) if (!owns(player, req)) return false;
        return true;
    }

    /** Admin: give or take away a licence without paying. */
    public void set(UUID player, String licenseId, boolean own) {
        if (own) owned.computeIfAbsent(player, k -> ConcurrentHashMap.newKeySet()).add(licenseId);
        else {
            Set<String> s = owned.get(player);
            if (s != null) s.remove(licenseId);
        }
        save();
    }

    /** Dev mode (Manager PC Dev Tools): takes every bought licence away from every player. Returns {licences, players}. */
    public int[] resetAll() {
        int count = 0, players = 0;
        for (Set<String> set : owned.values()) {
            if (set.isEmpty()) continue;
            count += set.size();
            players++;
        }
        owned.clear();
        save();
        log.atInfo().log("Burgeria: dev mode reset %d licences of %d players", count, players);
        return new int[]{count, players};
    }

    /** How many licences this player (with their team) owns, free ones included. */
    public int ownedCount(UUID player) {
        int n = 0;
        for (BurgeriaData.License l : data.licenses().values()) if (owns(player, l.id())) n++;
        return n;
    }

    private static List<String> names(List<String> items) {
        Set<String> out = new LinkedHashSet<>();
        for (String i : items) out.add(Names.plain(i));
        return new ArrayList<>(out);
    }
}
