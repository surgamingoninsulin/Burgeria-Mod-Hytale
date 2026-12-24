package dev.burgeria.counter;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.NonSerialized;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.nameplate.Nameplate;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import com.hypixel.hytale.server.core.entity.entities.player.hud.HudManager;
import com.hypixel.hytale.server.core.modules.physics.util.PhysicsMath;
import dev.burgeria.ui.ReceiptHud;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Coins;
import dev.burgeria.game.Names;
import dev.burgeria.game.OrderLogic;
import it.unimi.dsi.fastutil.Pair;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Drives every loaded Burger Counter: customer spawning, walking, ordering, serving, payment.
 * Ported from the pack's counter.js (tableTick / customerAI / BlockEvents.rightClicked).
 * Players drive it through the counter UI (dev.burgeria.ui.CounterPage), opened with the Burgeria Spatula.
 *
 * Layout: the counter remembers the direction its placer faced (CounterBlock.facing). The shopkeeper stands on the
 * placing side; customers use a lane queueOffsetZ blocks beyond the counter on the far side. They come in from the
 * shopkeeper's left, queue up facing the counter, order at the spot right in front of it, then walk on to the
 * right and vanish.
 */
public final class CounterManager {

    /** Runtime state of one counter block (customers are not saved: they are recreated after a restart). */
    static final class Runtime {
        final int x, y, z;
        long lastTick;
        /** Why no customer can come right now (shown in the counter UI), or null. */
        String problem;
        /** The last problem written to the server log, so each one is logged once. */
        String loggedProblem;
        double spawnCooldown = 2;
        int version;
        int lastHour = -1;
        /** hashCode of the burger last seen on the nearest prep station (open screens redraw when it changes). */
        int plateHash;
        final List<Customer> customers = new ArrayList<>();
        /** The waiting area round this counter (WaitingArea.scan), rescanned every few seconds while in use. */
        List<WaitingArea.Spot> spots;
        /** 0.8.4: eat-in seats (booths, diner chairs) from the wider scan, and when it ran. */
        List<WaitingArea.Spot> eatSpots;
        long eatScanned;
        /** 0.8.5 sides: a Deep Fryer / Kitchen Mixer near this counter (customers only order what you can make). */
        boolean hasFryer, hasMixer;
        long sidesScanned;
        /** 0.8.5: the Cash Registers near this counter, each with its own queue on its open customer side
         *  (regLanes, same index), rescanned every 10 s. Empty: customers queue at the counter as before. */
        List<int[]> registers = List.of();
        List<Lane> regLanes = List.of();
        long registerScanned;
        java.util.Set<String> spotKeys = java.util.Set.of();
        long spotsScanned;
        /** The burger being built, shown on top of the counter. */
        final PlateDisplay display = new PlateDisplay();

        Runtime(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        Customer front() {
            for (Customer c : customers) if (c.atCounter()) return c;
            return null;
        }
    }

    private final BurgeriaData data;
    private final HytaleLogger log;
    private dev.burgeria.game.Licenses licenses;

    public void setLicenses(dev.burgeria.game.Licenses licenses) { this.licenses = licenses; }

    private dev.burgeria.game.Burgerias burgerias;

    public void setBurgerias(dev.burgeria.game.Burgerias burgerias) { this.burgerias = burgerias; }

    /**
     * May this player run the counter? A counter nobody runs yet becomes their Burgeria's; after that only its
     * members (and Burgeria admins) may use it. Returns null when allowed, else the reason.
     */
    public String access(World world, int x, int y, int z, UUID player, String name) {
        CounterBlock block = counterAt(world, x, y, z);
        if (block == null) return "The counter is gone.";
        if (burgerias == null) return null;
        dev.burgeria.game.Burgerias.Team mine = burgerias.teamOf(player, name);
        dev.burgeria.game.Burgerias.Team owner = burgerias.team(block.team);
        if (owner == null || owner.members().isEmpty()) {
            block.team = mine.id();
            changed(world, x, y, z);
            return null;
        }
        if (owner.id().equals(mine.id())) return null;
        if (com.hypixel.hytale.server.core.permissions.PermissionsModule.get().hasPermission(player, BurgeriaData.PERM_ADMIN)) return null;
        return "This counter belongs to " + owner.name() + ". Ask them to invite you (Manager PC > My Team).";
    }

    /** Name of the Burgeria running this counter, or null. */
    public String teamName(World world, int x, int y, int z) {
        CounterBlock block = counterAt(world, x, y, z);
        dev.burgeria.game.Burgerias.Team t = block == null || burgerias == null ? null : burgerias.team(block.team);
        return t == null ? null : t.name();
    }

    /** Burgers built in the world (the prep stations near a counter). */
    public interface PlateSource {
        /** The burger on the prep station nearest to the counter (bottom first), or an empty list. */
        List<String> plateNear(World world, int x, int y, int z);
        /** Removes that burger (it was served). */
        void clearPlateNear(World world, int x, int y, int z);
        /** The burger in a Food Warmer near the counter that fits this order best (bottom first), or an empty list. */
        default List<String> warmerBurger(World world, int x, int y, int z, List<String> order) { return List.of(); }
        /** Takes that burger out of its Food Warmer (it was served). */
        default void takeWarmerBurger(World world, int x, int y, int z, List<String> burger) {}

        /**
         * The kitchen stations missing around a counter (a shop opens only with at least one prep station, cutting
         * table and stove within kitchenRange), or an empty list.
         */
        default List<String> missingKitchen(World world, int x, int y, int z) { return List.of(); }

        /** 0.8.3: the Pickup Counters within range of a position (x, y, z each). */
        default List<int[]> pickupsNear(World world, int x, int y, int z, double range) { return List.of(); }
        /** The order lying on a Pickup Counter (bottom first), or an empty list. */
        default List<String> pickupItems(World world, int x, int y, int z) { return List.of(); }
        /** Takes the order off a Pickup Counter (the customer collected it). */
        default void clearPickup(World world, int x, int y, int z) {}
        /** 0.8.5 staff: puts a finished order on an empty Pickup Counter; false when it isn't empty / not one. */
        default boolean fillPickup(World world, int x, int y, int z, List<String> items) { return false; }
    }

    private PlateSource plates;

    public void setPlateSource(PlateSource plates) { this.plates = plates; }

    /** The burger to serve at this counter: the one on the counter, else the one on the nearest prep station. */
    private List<String> servingPlate(World world, Runtime rt, CounterBlock block) {
        if (!block.plate.isEmpty() || plates == null) return block.plate;
        List<String> prep = plates.plateNear(world, rt.x, rt.y, rt.z);
        if (!prep.isEmpty()) return prep;
        // nothing on the prep station: the burger in a Food Warmer nearby that fits the waiting order best
        Customer front = rt.front();
        return plates.warmerBurger(world, rt.x, rt.y, rt.z, front == null ? List.of() : front.order);
    }
    public dev.burgeria.game.Licenses licenses() { return licenses; }
    private ComponentType<ChunkStore, CounterBlock> counterType;
    private final Map<String, Map<Long, Runtime>> worlds = new ConcurrentHashMap<>();
    private final Map<String, AtomicBoolean> queued = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> combos = new ConcurrentHashMap<>();
    private final java.util.Set<String> warnedRoles = ConcurrentHashMap.newKeySet();

    public CounterManager(BurgeriaData data, HytaleLogger log) {
        this.data = data;
        this.log = log;
    }

    public void setCounterType(ComponentType<ChunkStore, CounterBlock> type) {
        this.counterType = type;
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | ((long) y & 0xFFF);
    }

    private Runtime runtime(World world, int x, int y, int z) {
        return worlds.computeIfAbsent(world.getName(), w -> new ConcurrentHashMap<>())
                .computeIfAbsent(key(x, y, z), k -> new Runtime(x, y, z));
    }

    /** Called by CounterTrackerSystem for loaded counter blocks, and whenever a counter is used. */
    void reportCounter(World world, int x, int y, int z) {
        track(world, x, y, z);
    }

    /** Remembers a counter (also across restarts, in counters.json) so the tick drives it. */
    public void track(World world, int x, int y, int z) {
        Map<Long, Runtime> counters = worlds.computeIfAbsent(world.getName(), w -> new ConcurrentHashMap<>());
        if (counters.containsKey(key(x, y, z))) return;
        counters.put(key(x, y, z), new Runtime(x, y, z));
        log.atInfo().log("Burgeria: tracking counter at %d %d %d in world %s", x, y, z, world.getName());
        saveKnown();
    }

    // ---- known counters, saved in the data folder so they work after a restart without being touched ----

    private java.nio.file.Path knownFile() {
        return data.dir().resolve("counters.json");
    }

    /** Loads counters.json (call once at start). Worlds that are not loaded yet are picked up when they are. */
    public void loadKnown() {
        try {
            if (!java.nio.file.Files.exists(knownFile())) return;
            Map<String, Object> root = dev.burgeria.data.Json.parseObject(java.nio.file.Files.readString(knownFile()));
            for (Map<String, Object> o : dev.burgeria.data.Json.objects(root, "counters")) {
                String w = dev.burgeria.data.Json.str(o, "world", null);
                if (w == null) continue;
                int x = dev.burgeria.data.Json.integer(o, "x", 0), y = dev.burgeria.data.Json.integer(o, "y", 0), z = dev.burgeria.data.Json.integer(o, "z", 0);
                worlds.computeIfAbsent(w, k -> new ConcurrentHashMap<>()).putIfAbsent(key(x, y, z), new Runtime(x, y, z));
            }
        } catch (Exception e) {
            log.atWarning().withCause(e).log("Burgeria: could not read counters.json");
        }
    }

    private synchronized void saveKnown() {
        List<Object> list = new ArrayList<>();
        for (Map.Entry<String, Map<Long, Runtime>> e : worlds.entrySet()) {
            for (Runtime rt : e.getValue().values()) {
                Map<String, Object> o = new java.util.LinkedHashMap<>();
                o.put("world", e.getKey());
                o.put("x", rt.x);
                o.put("y", rt.y);
                o.put("z", rt.z);
                list.add(o);
            }
        }
        try {
            java.nio.file.Files.createDirectories(data.dir());
            java.nio.file.Files.writeString(knownFile(), dev.burgeria.data.Json.write(Map.of("counters", list)));
        } catch (Exception e) {
            log.atWarning().withCause(e).log("Burgeria: could not write counters.json");
        }
    }

    private static boolean chunkLoaded(World world, int x, int z) {
        Ref<ChunkStore> ref = world.getChunkStore().getChunkReference(ChunkUtil.indexChunkFromBlock(x, z));
        return ref != null && ref.isValid();
    }

    // ---------------------------------------------------------------------------------
    // Ticking (scheduled; always executed on the world's own thread)
    // ---------------------------------------------------------------------------------

    /** Called by the plugin's scheduler; hops onto each world's thread (never queues twice). */
    public void scheduleTicks() {
        for (String name : worlds.keySet()) {
            World world = Universe.get().getWorld(name);
            if (world == null || !world.isAlive()) continue; // not loaded (yet): keep its counters
            AtomicBoolean flag = queued.computeIfAbsent(name, n -> new AtomicBoolean());
            if (!flag.compareAndSet(false, true)) continue;
            world.execute(() -> {
                try {
                    tickWorld(world);
                } catch (RuntimeException e) {
                    log.atWarning().withCause(e).log("Burgeria counter tick failed in world %s", name);
                } finally {
                    flag.set(false);
                }
            });
        }
    }

    private void tickWorld(World world) {
        Map<Long, Runtime> counters = worlds.get(world.getName());
        if (counters == null) return;
        Store<EntityStore> store = world.getEntityStore().getStore();
        long now = System.currentTimeMillis();
        int hour = store.getResource(WorldTimeResource.getResourceType()).getCurrentHour();
        Iterator<Runtime> it = counters.values().iterator();
        boolean removed = false;
        while (it.hasNext()) {
            Runtime rt = it.next();
            if (!chunkLoaded(world, rt.x, rt.z)) {
                // nobody near: pause this counter (its queue simply starts again when the chunk loads)
                for (Customer c : rt.customers) despawn(store, c);
                rt.customers.clear();
                rt.display.clear(store);
                rt.lastTick = 0;
                continue;
            }
            CounterBlock block = BlockModule.getComponent(counterType, world, rt.x, rt.y, rt.z);
            if (block == null) {
                // the chunk is loaded but the counter is gone: it was broken
                for (Customer c : rt.customers) despawn(store, c);
                rt.customers.clear();
                rt.display.clear(store);
                it.remove();
                removed = true;
                log.atInfo().log("Burgeria: counter at %d %d %d in world %s is gone", rt.x, rt.y, rt.z, world.getName());
                continue;
            }
            double dt = rt.lastTick == 0 ? 0 : Math.min(1.0, (now - rt.lastTick) / 1000.0);
            rt.lastTick = now;
            if (hour != rt.lastHour) {
                int closeHour = data.settings().closeHour;
                // the opening hours just ended: print the day's ticket
                if (rt.lastHour >= 0 && rt.lastHour < closeHour && hour >= closeHour && block.open) endDay(world, store, rt, block, false);
                rt.lastHour = hour;
                rt.version++;
            }
            Long owed = block.team == null ? null : paidToday.remove(block.team);
            if (owed != null) {
                block.paid += owed;
                Integer bought = boughtToday.remove(block.team);
                block.licences += bought == null ? 1 : bought;
                markDirty(world, rt.x, rt.y, rt.z);
            }
            if (block.open) registers(world, rt);   // 0.8.5: customers queue at the Cash Registers
            tickCounter(world, store, rt, block, hour, dt);
            workers.tick(world, store, rt, block, dt);   // 0.8.5 staff
            inspector.tick(world, store, rt, block, dt);   // 0.8.5 health inspector
        }
        if (removed) saveKnown();
        // 0.8.4: customers open (and close) doors on their way: Hytale's NPC walking does not open them
        List<Vector3d> walkers = new ArrayList<>();
        for (Runtime rt : counters.values())
            for (Customer c : rt.customers) {
                if (c.seated || c.phase == null || !c.ref.isValid()) continue;
                TransformComponent tf = store.getComponent(c.ref, TransformComponent.getComponentType());
                if (tf != null) walkers.add(new Vector3d(tf.getPosition()));
            }
        walkers.addAll(workers.positions(store));
        walkers.addAll(inspector.positions(store));   // employees open doors too (their staff door)
        dev.burgeria.station.DoorKeeper.tick(world, walkers);   // also with nobody walking: it closes doors again
        updateReceipts(world, store, counters);
        notifyWatchers(world);
    }

    private void tickCounter(World world, Store<EntityStore> store, Runtime rt, CounterBlock block, int hour, double dt) {
        BurgeriaData.Settings s = data.settings();
        rt.customers.removeIf(c -> {
            if (c.ref.isValid()) return false;
            // 0.8.5: died / despawned some other way: its thought bubble and tray props went on floating
            c.thought.clear(store);
            c.meal.clear(store);
            if (c.staffClaimed) c.staffClaimed = false;
            return true;
        });
        if (data.migrateMenu(block.menu)) {
            changed(world, rt.x, rt.y, rt.z);
            log.atInfo().log("Burgeria: counter %d %d %d menu switched to prepared ingredients: %s", rt.x, rt.y, rt.z, block.menu);
        }

        boolean menuOk = OrderLogic.validateMenu(block.menu, data) == null;
        boolean leaveTime = !block.open || !menuOk || hour >= s.closeHour || hour < s.openHour;
        ensureFacing(world, store, rt, block);
        Lane lane = lane(rt, block);

        // where everyone should stand: the queue in arrival order (slot 0 = in front of the counter),
        // leavers walk on past the counter. The NPC AI walks there by itself (see Customer).
        int[] slots = new int[rt.regLanes.size() + 1];   // 0.8.5: one line per register (last: the counter)
        for (Customer c : rt.customers) {
            if (leaveTime && c.phase != Customer.Phase.LEAVING) {
                c.phase = Customer.Phase.LEAVING;
                rt.version++;
            }
            if (c.phase == Customer.Phase.LEAVING && c.eatIn && eatIn(world, store, rt, c, dt)) continue;   // 0.8.4
            if (c.phase == Customer.Phase.LEAVING) {
                if (c.seated) stand(store, c);
                walkTo(store, c, lane.x(s.despawnDistance), rt.y, lane.z(s.despawnDistance), dt);
                if (c.arrived || c.walkTime > 40) {
                    despawn(store, c);
                    c.phase = null;
                    rt.version++;
                    if (!c.served) {
                        block.missed++;
                        block.missedValue += OrderLogic.price(c.order, data);
                        markDirty(world, rt.x, rt.y, rt.z);
                    }
                }
                continue;
            }
            if (drainPatience(world, rt, block, c, dt)) continue;   // 0.8.3: waited too long, walks out angry
            if (c.phase == Customer.Phase.WAITING_FOOD && c.pickup == null) claimWaitingPickup(world, rt, c);
            if (c.phase == Customer.Phase.WAITING_FOOD && c.pickup != null) {   // 0.8.3: to the Pickup Counter
                collect(world, store, rt, block, c, dt);
                continue;
            }
            if (c.phase == Customer.Phase.WAITING_FOOD && waitAside(world, store, rt, c, dt)) continue;   // in the waiting area
            if (c.phase == Customer.Phase.ARRIVING && c.atm != null) {   // BunBank: to the ATM first
                walkTo(store, c, c.atm[0], c.atm[1], c.atm[2], dt);
                if (c.arrived || c.walkTime > 15) {
                    if (c.atmTime < 0) dev.burgeria.station.Sounds.at(store, dev.burgeria.game.Bank.SFX_CARD, c.atm[3], c.atm[4], c.atm[5], 1f);
                    double before = c.atmTime;
                    c.atmTime = Math.max(0, c.atmTime) + dt;
                    if (before < 2.2 && c.atmTime >= 2.2)
                        dev.burgeria.station.Sounds.at(store, dev.burgeria.game.Bank.SFX_CASH, c.atm[3], c.atm[4], c.atm[5], 1f);
                    if (c.atmTime > 3.5) { c.atm = null; c.card = true; }
                }
                continue;
            }
            if (c.phase == Customer.Phase.ARRIVING && c.reg < 0 && !rt.regLanes.isEmpty()) c.reg = pickRegister(rt);
            Lane q = queueLane(rt, lane, c);
            int qi = c.reg >= 0 && c.reg < rt.regLanes.size() ? c.reg : slots.length - 1;
            int slot = slots[qi];
            c.slot = slot;
            walkTo(store, c, q.x(-slot * s.queueSpacing), rt.y, q.z(-slot * s.queueSpacing), dt);
            if (slot == 0 && c.phase == Customer.Phase.ARRIVING && c.arrived) {
                c.phase = Customer.Phase.WAITING_ORDER;
                rt.version++;
                // 0.8.4: the customer reads the prices; too expensive: buys nothing, walks out angry
                double f = markupFactor(block, c.order);
                if (f > c.priceLimit * (s.difficulty == 0 ? 1.6 : 1.0)) {
                    c.angry = true;
                    c.phase = Customer.Phase.LEAVING;
                    block.angryUntil.add(block.day + Math.max(1, s.angryDays));
                    if (burgerias != null) burgerias.tooExpensive(block.team, c.name);
                    markDirty(world, rt.x, rt.y, rt.z);
                    log.atInfo().log("Burgeria: %s found the prices too high (%.0f%%) and walked out", c.name, f * 100);
                    continue;
                }
            }
            slots[qi]++;
        }
        rt.customers.removeIf(c -> c.phase == null);

        // spawn
        rt.spawnCooldown -= dt;
        String problem;
        if (!block.open) problem = "The shop is closed.";
        else if (!menuOk) problem = OrderLogic.validateMenu(block.menu, data);
        else if (hour < s.openHour || hour >= s.lastSpawnHour)
            problem = "Outside opening hours: it is hour " + hour + ", customers come from " + s.openHour + " to " + s.lastSpawnHour + ".";
        else problem = rt.problem != null && rt.problem.startsWith("!") ? rt.problem : null; // keep spawn failures until one works
        if (problem == null && rt.spawnCooldown <= 0) {
            long waiting = rt.customers.stream().filter(c -> c.phase != Customer.Phase.LEAVING).count();
            if (waiting < s.queueLength) {
                problem = spawnCustomer(world, store, rt, block);
            }
            rt.spawnCooldown = ThreadLocalRandom.current().nextInt(s.spawnSecondsMin, s.spawnSecondsMax + 1) / spawnFactor(block);
        } else if (problem != null && problem.startsWith("!") && rt.spawnCooldown <= 0) {
            problem = spawnCustomer(world, store, rt, block); // retry a failed spawn
            rt.spawnCooldown = ThreadLocalRandom.current().nextInt(s.spawnSecondsMin, s.spawnSecondsMax + 1);
        }
        setProblem(world, rt, problem);

        // the burger on the nearest prep station changed: redraw open counter screens (they show it live)
        int plateHash = servingPlate(world, rt, block).hashCode();
        if (plateHash != rt.plateHash) {
            rt.plateHash = plateHash;
            rt.version++;
        }

        // the burger on the counter
        rt.display.sync(store, rt.x, rt.y, rt.z, lane.yawToCounter(), block.plate, data.stations());

        // nameplates; customers standing still turn to the counter (front) or along the queue (the rest)
        for (Customer c : rt.customers) {
            // Turn only customers whose AI has stopped walking (inside the role's leash range). Turning one that is
            // still walking made it run in circles (and climb onto the counter).
            if (c.settled && !c.seated && c.phase != Customer.Phase.LEAVING) {
                TransformComponent tf = store.getComponent(c.ref, TransformComponent.getComponentType());
                // in the waiting area they look at the counter; in the queue at the counter or along the queue
                float yaw = c.spot != null ? PhysicsMath.headingFromDirection(rt.x + 0.5 - c.spot.x(), rt.z + 0.5 - c.spot.z())
                        : c.slot == 0 ? queueLane(rt, lane, c).yawToCounter() : queueLane(rt, lane, c).yawAlong();
                if (tf != null && Math.abs(tf.getRotation().yaw() - yaw) > 0.01f) tf.teleportRotation(new Rotation3f(0f, yaw, 0f));
            }
            // the nameplate: the name and (0.8.3) a patience bar that runs out; the order is on the receipt HUD
            String text = patienceOn() && c.phase != Customer.Phase.LEAVING ? c.name + "  " + patienceBar(c.patience)
                    : c.angry ? c.name + "  (angry)" : c.name;
            thought(store, c, dt);
            if (!text.equals(c.shownNameplate)) {
                Nameplate np = store.getComponent(c.ref, Nameplate.getComponentType());
                if (np == null) store.putComponent(c.ref, Nameplate.getComponentType(), new Nameplate(text));
                else np.setText(text);
                c.shownNameplate = text;
            }
        }
    }

    // ---------------------------------------------------------------------------------
    // 0.8.4 menu prices: the owner sets each item on sale between 50% and 300% of its base price
    // ---------------------------------------------------------------------------------

    public static final int MARKUP_MIN = 50, MARKUP_MAX = 300;

    /** The order's price level: the items' own prices weighted by their base price (1 = base prices). */
    double markupFactor(CounterBlock block, List<String> order) {
        double base = 0, marked = 0;
        for (String id : order) {
            BurgeriaData.Ingredient ing = data.ingredient(id);
            double p = ing == null ? 1 : Math.max(0.1, ing.price());
            base += p;
            marked += p * block.markup.getOrDefault(id, 100) / 100.0;
        }
        return base <= 0 ? 1 : marked / base;
    }

    /** The price of one item on a counter's menu, in percent of its base price. */
    public int markup(World world, int x, int y, int z, String item) {
        CounterBlock b = counterAt(world, x, y, z);
        return b == null ? 100 : b.markup.getOrDefault(item, 100);
    }

    /** Sets an item's price (percent, clamped); 100 removes the override. Owners and teammates only. */
    public String setMarkup(World world, int x, int y, int z, String item, int pct, UUID player) {
        CounterBlock b = counterAt(world, x, y, z);
        if (b == null) return "This counter no longer exists.";
        String denied = access(world, x, y, z, player, null);
        if (denied != null) return denied;
        pct = Math.max(MARKUP_MIN, Math.min(MARKUP_MAX, pct));
        if (pct == 100) b.markup.remove(item);
        else b.markup.put(item, pct);
        changed(world, x, y, z);
        return null;
    }

    // ---------------------------------------------------------------------------------
    // 0.8.3 patience and moods
    // ---------------------------------------------------------------------------------

    /** Patience runs unless the difficulty is Chill (0). */
    private boolean patienceOn() {
        return data.settings().difficulty > 0;
    }

    /** Seconds a customer waits from walking in until they walk out angry, by difficulty (1 easy, 2 normal, 3 hard). */
    private double patienceSeconds() {
        BurgeriaData.Settings s = data.settings();
        return switch (s.difficulty) {
            case 1 -> s.patienceEasy;
            case 3 -> s.patienceHard;
            default -> s.patienceNormal;
        };
    }

    /**
     * Runs a customer's patience down: half speed while they sit on a bench, not at all while they use an ATM or
     * once their order waits on a Pickup Counter. At zero they walk out angry: a bad review, less reputation, and
     * for some days fewer customers come (see angryDrop). True when they just walked out.
     */
    private boolean drainPatience(World world, Runtime rt, CounterBlock block, Customer c, double dt) {
        if (!patienceOn() || c.pickup != null || (c.phase == Customer.Phase.ARRIVING && c.atm != null)) return false;
        double rate = dt / Math.max(10, patienceSeconds());
        if (c.seated) rate *= 0.5;
        double before = c.patience;
        c.patience = Math.max(0, c.patience - rate);
        if (patienceStep(before) != patienceStep(c.patience)) rt.version++;
        if (c.patience > 0) return false;
        c.angry = true;
        c.phase = Customer.Phase.LEAVING;
        BurgeriaData.Settings s = data.settings();
        block.angryUntil.add(block.day + Math.max(1, s.angryDays));
        block.reputation = Math.max(0, block.reputation - 2);
        if (burgerias != null) burgerias.walkedOut(block.team, c.name);
        markDirty(world, rt.x, rt.y, rt.z);
        rt.version++;
        log.atInfo().log("Burgeria: %s waited too long at counter %d %d %d and walked out angry", c.name, rt.x, rt.y, rt.z);
        return true;
    }

    private static int patienceStep(double p) {
        return (int) Math.ceil(p * 10);
    }

    /** "[#######---]": the patience left, in ten steps. */
    static String patienceBar(double p) {
        int n = patienceStep(p);
        return "[" + "#".repeat(n) + "-".repeat(10 - n) + "]";
    }

    /** Happy over 60% patience, Okay over 25%, Angry below. */
    static String mood(Customer c) {
        if (c.angry || c.patience <= 0.25) return "Angry";
        return c.patience > 0.6 ? "Happy" : "Okay";
    }

    /**
     * The thought bubble over a customer's head: a cloud coloured by mood with, inside it, the foods of their order
     * one after another (every 2 s). None while they leave happy, or in Chill mode.
     */
    private void thought(Store<EntityStore> store, Customer c, double dt) {
        boolean show = c.ref.isValid() && (c.angry || (patienceOn() && c.phase != Customer.Phase.LEAVING));
        if (!show) {
            c.thought.clear(store);
            return;
        }
        TransformComponent tf = store.getComponent(c.ref, TransformComponent.getComponentType());
        if (tf == null) return;
        Vector3d p = tf.getPosition();
        float yaw = tf.getRotation().yaw();
        double y = p.y + 2.25;
        List<dev.burgeria.station.ItemDisplay.Placed> want = new ArrayList<>();
        want.add(new dev.burgeria.station.ItemDisplay.Placed("Burgeria_Thought_" + mood(c), p.x, y, p.z, yaw, 1f));
        if (!c.angry && !c.order.isEmpty()) {
            c.thoughtClock += dt;
            List<String> foods = c.order;
            if (c.side != null) {
                foods = new ArrayList<>(c.order);
                foods.add(c.side);
                if (c.dip != null) foods.add(c.dip);
            }
            String food = foods.get((int) (c.thoughtClock / 2) % foods.size());
            // 0.8.5: a flat 2D icon (tools/make_board_sprites.py Burgeria_Bubble_<item>), like the Order Board
            String flat = "Burgeria_Bubble_" + food;
            if (com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset(flat) != null) {
                want.add(new dev.burgeria.station.ItemDisplay.Placed(flat, p.x, y, p.z, yaw, 1f));   // placed like the cloud
            } else {   // no icon for it (an ingredient added later): the food itself
                var st = data.stations();
                float sc = st == null ? 0.3f : st.fit(food, 0.3);
                want.add(new dev.burgeria.station.ItemDisplay.Placed(food, p.x, y + 0.42 - 0.05, p.z, yaw, sc));
            }
        }
        c.thought.sync(store, want);
    }

    /**
     * Points the customer's AI at a spot (its leash point; the role seeks it with the pathfinder) and tracks
     * whether it got there. An NPC that is stuck for 20 s is put on its spot, so a queue never jams.
     */
    // ---------------------------------------------------------------------------------
    // The waiting area: customers who have ordered wait on a Waiting Area Floor tile or a Waiting Bench seat
    // ---------------------------------------------------------------------------------

    /**
     * A customer who has ordered: finds them a free waiting spot (now and then, while none is free) and walks them
     * there, sitting them down on a bench seat. False while they wait at the counter (no waiting area / all spots
     * taken): then they keep their place in the queue.
     */
    private boolean waitAside(World world, Store<EntityStore> store, Runtime rt, Customer c, double dt) {
        refreshSpots(world, rt, false);
        if (c.spot != null && !rt.spotKeys.contains(c.spot.key())) {   // the tile or bench was taken away
            if (c.seated) stand(store, c);
            c.spot = null;
        }
        if (c.spot == null) {
            c.spotRetry -= dt;
            if (c.spotRetry > 0) return false;
            c.spotRetry = 3;
            c.spot = pickSpot(world, rt);
            if (c.spot == null) return false;
            rt.version++;
        }
        if (c.seated) {
            // the NPC's own AI can pull it off the seat again: then it walks back and sits down once more
            if (store.getComponent(c.ref, com.hypixel.hytale.builtin.mounts.MountedComponent.getComponentType()) != null) return true;
            c.seated = false;
            c.seatLost++;
            log.atInfo().log("Burgeria: %s got off the bench seat (%d times); sitting down again", c.name, c.seatLost);
        }
        if (c.seatLost > 3) return true;   // it will not stay seated: wait standing next to the bench instead
        WaitingArea.Spot sp = c.spot;
        walkTo(store, c, sp.x(), sp.y(), sp.z(), dt);
        if (sp.seat()) {
            TransformComponent tf = store.getComponent(c.ref, TransformComponent.getComponentType());
            if (tf != null) {
                Vector3d p = tf.getPosition();
                double dx = p.x - sp.x(), dz = p.z - sp.z();
                // the seat is inside the bench's box, so the AI only gets next to it: close enough is good
                if (dx * dx + dz * dz < 1.6 * 1.6 || c.walkTime > 15) {
                    if (!sit(store, c)) c.spot = null;   // taken meanwhile (a player sat down): look again
                }
            }
        }
        return true;
    }

    private void refreshSpots(World world, Runtime rt, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && rt.spots != null && now - rt.spotsScanned < 5000) return;
        rt.spots = WaitingArea.scan(world, rt.x, rt.y, rt.z, (int) Math.round(data.settings().waitingRange));
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (WaitingArea.Spot sp : rt.spots) keys.add(sp.key());
        rt.spotKeys = keys;
        rt.spotsScanned = now;
    }

    /**
     * A free waiting spot: by chance (settings sitChance) a bench seat, else a floor tile; when the one kind is all
     * taken, the other. Null when the counter has no waiting area or it is full.
     */
    private WaitingArea.Spot pickSpot(World world, Runtime rt) {
        refreshSpots(world, rt, false);
        if (rt.spots.isEmpty()) return null;
        java.util.Set<String> taken = new java.util.HashSet<>();
        Map<Long, Runtime> all = worlds.get(world.getName());
        for (Runtime o : all == null ? List.of(rt) : all.values())
            for (Customer other : o.customers) if (other.spot != null) taken.add(other.spot.key());
        List<WaitingArea.Spot> seats = new ArrayList<>(), floor = new ArrayList<>();
        for (WaitingArea.Spot sp : rt.spots) {
            if (taken.contains(sp.key()) || sp.eat()) continue;   // booths / diner chairs are for eating in
            (sp.seat() ? seats : floor).add(sp);
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        boolean sit = data.settings().sitChance > 0;   // 0.8.4: a free bench seat first, standing only when all are taken
        List<WaitingArea.Spot> first = sit ? seats : floor, second = sit ? floor : seats;
        WaitingArea.Spot pick = !first.isEmpty() ? first.get(r.nextInt(first.size()))
                : !second.isEmpty() ? second.get(r.nextInt(second.size())) : null;
        if (pick != null) log.atInfo().log("Burgeria: waiting area of counter %d %d %d: %d free seats, %d free floor tiles -> %s",
                rt.x, rt.y, rt.z, seats.size(), floor.size(), pick == null ? "wait at the counter" : pick.seat() ? "a bench seat" : "a floor tile");
        return pick;
    }

    /** Sits the customer down on their spot's bench seat (Hytale's own block seats, as players sit). */
    /**
     * 0.8.4 eat-in: walks a served customer to a free booth / diner chair, sits them down and lets them eat their tray
     * (shown on the Diner Table next to the seat, or on their lap) for 20-35 s. False when done or no seat is free:
     * then they leave as usual.
     */
    /** 0.8.4: booths / diner chairs this far round the counter (and up to 8 blocks up: a balcony) count for eating in. */
    private static final int EAT_RANGE = 24;

    private boolean eatIn(World world, Store<EntityStore> store, Runtime rt, Customer c, double dt) {
        if (c.spot == null || !c.spot.eat()) {
            if (c.seated) stand(store, c);   // got up from the waiting bench
            refreshSpots(world, rt, false);
            java.util.Set<String> taken = new java.util.HashSet<>();
            Map<Long, Runtime> all = worlds.get(world.getName());
            for (Runtime o : all == null ? List.of(rt) : all.values())
                for (Customer other : o.customers) if (other != c && other.spot != null) taken.add(other.spot.key());
            List<WaitingArea.Spot> free = new ArrayList<>();
            if (rt.eatSpots == null || System.currentTimeMillis() - rt.eatScanned > 5000) {
                rt.eatSpots = WaitingArea.scanEat(world, rt.x, rt.y, rt.z, EAT_RANGE);
                rt.eatScanned = System.currentTimeMillis();
            }
            for (WaitingArea.Spot sp : rt.eatSpots) if (!taken.contains(sp.key())) free.add(sp);
            if (free.isEmpty()) { c.eatIn = false; return false; }
            c.spot = free.get(ThreadLocalRandom.current().nextInt(free.size()));
            c.walkTime = 0;
        }
        WaitingArea.Spot sp = c.spot;
        if (!c.seated) {
            walkTo(store, c, sp.x(), sp.y(), sp.z(), dt);
            TransformComponent tf = store.getComponent(c.ref, TransformComponent.getComponentType());
            if (tf == null) return true;
            Vector3d p = tf.getPosition();
            double dx = p.x - sp.x(), dz = p.z - sp.z();
            if (dx * dx + dz * dz < 1.6 * 1.6 || c.walkTime > 15) {
                if (!sit(store, c)) { c.spot = null; c.eatIn = false; return false; }
                c.eatTime = 0;
            }
            return true;
        }
        c.eatTime += dt;
        double[] table = WaitingArea.tableNear(world, sp.bx(), sp.by(), sp.bz());
        double tx = table != null ? table[0] : sp.x(), ty = table != null ? table[1] : sp.by() + 0.62, tz = table != null ? table[2] : sp.z();
        c.meal.sync(store, List.of(new dev.burgeria.station.ItemDisplay.Placed("Burgeria_Tray_Burger_Menu", tx, ty, tz, 0f, 1f)));
        if (c.eatTime < 20 + (c.name.hashCode() & 15)) return true;
        c.meal.clear(store);
        stand(store, c);
        c.spot = null;
        c.eatIn = false;
        return false;
    }

    private boolean sit(Store<EntityStore> store, Customer c) {
        WaitingArea.Spot sp = c.spot;
        boolean[] ok = {false};
        try {
            dev.burgeria.station.Ecs.withBuffer(store, cb -> {
                var result = com.hypixel.hytale.builtin.mounts.BlockMountAPI.mountOnBlock(c.ref, cb,
                        new org.joml.Vector3i(sp.bx(), sp.by(), sp.bz()), new Vector3d(sp.x(), sp.by() + 0.5, sp.z()));
                ok[0] = !(result instanceof com.hypixel.hytale.builtin.mounts.BlockMountAPI.DidNotMount);
                log.atInfo().log("Burgeria: %s %s (%s)", c.name, ok[0] ? "sits down on the bench" : "could not sit down", result);
            });
        } catch (RuntimeException e) {
            log.atWarning().withCause(e).log("Burgeria: sitting a customer down failed");
        }
        c.seated = ok[0];
        return ok[0];
    }

    /** Gets a seated customer up again (served, or leaving). */
    private void stand(Store<EntityStore> store, Customer c) {
        c.seated = false;
        if (!c.ref.isValid()) return;
        try {
            dev.burgeria.station.Ecs.withBuffer(store, cb ->
                    cb.tryRemoveComponent(c.ref, com.hypixel.hytale.builtin.mounts.MountedComponent.getComponentType()));
        } catch (RuntimeException e) {
            log.atWarning().withCause(e).log("Burgeria: getting a customer up failed");
        }
    }

    private void walkTo(Store<EntityStore> store, Customer c, double x, double y, double z, double dt) {
        if (!c.ref.isValid()) return;
        if (x != c.targetX || y != c.targetY || z != c.targetZ) {
            c.targetX = x;
            c.targetY = y;
            c.targetZ = z;
            c.walkTime = 0;
            NPCComponent npc = store.getComponent(c.ref, NPCComponent.getComponentType());
            if (npc != null) npc.setLeashPoint(new Vector3d(x, y, z));
        }
        TransformComponent tf = store.getComponent(c.ref, TransformComponent.getComponentType());
        if (tf == null) return;
        Vector3d p = tf.getPosition();
        double dx = p.x - x, dz = p.z - z, d2 = dx * dx + dz * dz;
        boolean level = Math.abs(p.y - y) < 0.75; // standing on the floor, not on top of the counter
        c.arrived = d2 < ARRIVE_DIST * ARRIVE_DIST && level;
        c.settled = d2 < SETTLE_DIST * SETTLE_DIST && level;
        if (!level && d2 < 1.0) {
            // got up onto the counter (or a block next to its spot): put it back on its spot (0.8.5: a free one)
            double[] safe = Spots.safe(store.getExternalData().getWorld(), x, y, z);
            tf.teleportPosition(new Vector3d(safe[0], safe[1], safe[2]));
            return;
        }
        if (c.arrived) return;
        c.walkTime += dt;
        if (c.walkTime > 20) {
            double[] safe = Spots.safe(store.getExternalData().getWorld(), x, y, z);   // 0.8.5: not into a block
            tf.teleportPosition(new Vector3d(safe[0], safe[1], safe[2]));
            c.walkTime = 0;
        }
    }

    private static final double ARRIVE_DIST = 0.6;
    /** Inside this the role's Seek is off (its Leash sensor range is 0.5, see generate_assets.build_customer_role). */
    private static final double SETTLE_DIST = 0.45;

    /**
     * The customers' walkway: a straight line queueOffsetZ blocks beyond the counter, seen from the placer.
     * Positions are given as a distance along it: 0 = in front of the counter, negative = where they come from
     * (the shopkeeper's left), positive = where they leave (the right).
     */
    record Lane(double cx, double cz, double fx, double fz, double wx, double wz) {
        double x(double along) { return cx + wx * along; }
        double z(double along) { return cz + wz * along; }
        /** Looking at the counter (back toward the shopkeeper). */
        float yawToCounter() { return PhysicsMath.headingFromDirection(-fx, -fz); }
        /** Looking along the walkway, toward the front of the queue. */
        float yawAlong() { return PhysicsMath.headingFromDirection(wx, wz); }
    }

    private Lane lane(Runtime rt, CounterBlock block) {
        int f = block.facing < 0 ? 0 : block.facing;
        double fx = f == 1 ? 1 : f == 3 ? -1 : 0, fz = f == 0 ? -1 : f == 2 ? 1 : 0;
        double d = data.settings().queueOffsetZ;
        // walking direction = the placer's right-hand side (north -> east, east -> south, ...)
        return new Lane(rt.x + 0.5 + fx * d, rt.z + 0.5 + fz * d, fx, fz, -fz, fx);
    }

    /** The queue a customer stands in: their Cash Register's (0.8.5), else the counter's. */
    private Lane queueLane(Runtime rt, Lane counter, Customer c) {
        return c.reg >= 0 && c.reg < rt.regLanes.size() ? rt.regLanes.get(c.reg) : counter;
    }

    /** 0.8.5: the register with the shortest queue for a new customer (-1: no registers, queue at the counter). */
    private int pickRegister(Runtime rt) {
        if (rt.regLanes.isEmpty()) return -1;
        int[] n = new int[rt.regLanes.size()];
        for (Customer c : rt.customers)
            if (c.reg >= 0 && c.reg < n.length && (c.phase == Customer.Phase.ARRIVING || c.phase == Customer.Phase.WAITING_ORDER)) n[c.reg]++;
        int best = 0;
        for (int i = 1; i < n.length; i++) if (n[i] < n[best]) best = i;
        return best;
    }

    /**
     * 0.8.5: every Cash Register within REGISTER_RANGE of the counter (+-1 floor) that has an open customer side,
     * each with its queue (Lane: head 1.3 blocks out on the customer side, the line running along the free side).
     * The customer side: free floor right in front (and ideally 2 out) that is not Staff Floor, never a wall.
     * Cached for 10 s.
     */
    void registers(World world, Runtime rt) {
        long now = System.currentTimeMillis();
        if (now - rt.registerScanned < 10_000) return;
        rt.registerScanned = now;
        int r = (int) Workers.REGISTER_RANGE;
        List<int[]> regs = new ArrayList<>();
        List<Lane> lanes = new ArrayList<>();
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++)
                for (int dy = -1; dy <= 1; dy++) {
                    int x = rt.x + dx, y = rt.y + dy, z = rt.z + dz;
                    String id = dev.burgeria.station.Blocks.idAt(world, x, y, z);
                    if (id == null || !id.startsWith(Workers.REGISTER) || dev.burgeria.station.Blocks.isFiller(world, x, y, z)) continue;
                    int fy = rt.y;   // customers stand on the counter's floor
                    int[] side = null;
                    int bestScore = 1;
                    for (int[] d : dirs) {
                        int ax = x + d[0], az = z + d[1];
                        if (!Spots.standable(world, ax, fy, az)) continue;
                        String floor = dev.burgeria.station.Blocks.idAt(world, ax, fy - 1, az);
                        if (Workers.STAFF_FLOOR.equals(floor)) continue;   // the staff side
                        int score = 2 + (Spots.standable(world, ax + d[0], fy, az + d[1]) ? 1 : 0)
                                + (floor != null && floor.startsWith("Burgeria_") ? 1 : 0);
                        if (score > bestScore) { bestScore = score; side = d; }
                    }
                    if (side == null) continue;
                    double fx = side[0], fz = side[1];
                    double hx = x + 0.5 + fx * 1.3, hz = z + 0.5 + fz * 1.3;
                    // the line runs to the freer side (slots are at -along): count free spots each way
                    int plus = 0, minus = 0;
                    for (int k = 1; k <= 3; k++) {
                        if (Spots.standable(world, (int) Math.floor(hx - fz * k), fy, (int) Math.floor(hz + fx * k))) minus++;
                        if (Spots.standable(world, (int) Math.floor(hx + fz * k), fy, (int) Math.floor(hz - fx * k))) plus++;
                    }
                    // Lane(wx, wz): slot n stands at head - n * w, so w points away from the freer side
                    double wx = plus >= minus ? -fz : fz, wz = plus >= minus ? fx : -fx;
                    regs.add(new int[]{x, y, z});
                    lanes.add(new Lane(hx, hz, fx, fz, wx, wz));
                }
        boolean same = regs.size() == rt.registers.size();
        for (int i = 0; same && i < regs.size(); i++) same = java.util.Arrays.equals(regs.get(i), rt.registers.get(i));
        if (!same) {
            rt.version++;
            for (Customer c : rt.customers) if (c.reg >= regs.size()) c.reg = -1;   // its register is gone
        }
        rt.registers = regs;
        rt.regLanes = lanes;
    }

    /** The register lane index nearest x,y,z (the one a player or employee uses), or -1. */
    int registerIndex(Runtime rt, int x, int y, int z) {
        int best = -1;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < rt.registers.size(); i++) {
            int[] p = rt.registers.get(i);
            double d = Math.pow(p[0] - x, 2) + Math.pow(p[1] - y, 2) + Math.pow(p[2] - z, 2);
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    /** The counter whose Cash Register is at x,y,z (or the nearest counter within REGISTER_RANGE), or null. */
    public int[] counterForRegister(World world, int x, int y, int z) {
        return nearest(world, x + 0.5, y + 0.5, z + 0.5, Workers.REGISTER_RANGE);
    }

    /**
     * 0.8.5 Use (E) on the Cash Register: takes the front customer's order and charges it at once (like a Register
     * employee). The message for the player, and whether an order was taken (for the ka-ching).
     */
    public Action registerAction(World world, int x, int y, int z, PlayerRef player) {
        return registerAction(world, x, y, z, player, null);
    }

    /** reg: the register block that was used (its queue goes first), or null. */
    public Action registerAction(World world, int x, int y, int z, PlayerRef player, int[] reg) {
        CounterBlock block = counterAt(world, x, y, z);
        if (block == null) return new Action("No Burger Counter within " + (int) Workers.REGISTER_RANGE + " blocks of this register.", false);
        String denied = access(world, x, y, z, player.getUuid(), player.getUsername());
        if (denied != null) return new Action(denied, false);
        if (!block.open) return new Action("The shop is closed. Open it on the Manager PC (My Burgeria).", false);
        Runtime rt = runtime(world, x, y, z);
        int regAt = reg == null ? -2 : registerIndex(rt, reg[0], reg[1], reg[2]);
        Customer orderer = null;
        for (Customer c : rt.customers)   // the customer at this register first, else anyone waiting to order
            if (c.phase == Customer.Phase.WAITING_ORDER && !c.staffClaimed && c.reg == regAt
                    && (orderer == null || orderer.reg != regAt)) orderer = c;
            else if (orderer == null && c.phase == Customer.Phase.WAITING_ORDER && !c.staffClaimed) orderer = c;
        if (orderer == null) return new Action("Nobody is waiting at the register yet.", false);
        orderer.phase = Customer.Phase.WAITING_FOOD;
        long price = orderPrice(block, orderer);
        dev.burgeria.game.Burgerias.Team team = burgerias == null || block.team == null ? null : burgerias.team(block.team);
        UUID payee = team != null && team.owner() != null ? team.owner() : player.getUuid();
        if (price > 0 && dev.burgeria.game.Bank.get() != null) {
            dev.burgeria.game.Bank.get().add(payee, price);
            orderer.prepaid = true;
            block.earned += price;
        }
        changed(world, x, y, z);
        return new Action(orderer.name + " ordered and paid " + dev.burgeria.game.Coins.format(price) + " (see the receipt, top left)"
                + (orderer.wellDone ? ", well done" : "") + (orderer.side != null ? ", plus " + sideText(orderer) : "")
                + ". Build it on the prep station, then hand it over at the counter or the Pickup Counter.", true);
    }

    /**
     * A counter placed with this version learns its direction from the nearest player (who just placed it):
     * the direction from that player to the counter. Older counters do the same the first time a player is near.
     */
    private void ensureFacing(World world, Store<EntityStore> store, Runtime rt, CounterBlock block) {
        if (block.facing >= 0) return;
        double best = 10 * 10, bx = 0, bz = 0;
        boolean found = false;
        for (PlayerRef p : world.getPlayerRefs()) {
            Ref<EntityStore> r = p.getReference();
            if (r == null || !r.isValid()) continue;
            TransformComponent tf = store.getComponent(r, TransformComponent.getComponentType());
            if (tf == null) continue;
            Vector3d pos = tf.getPosition();
            double dx = rt.x + 0.5 - pos.x, dz = rt.z + 0.5 - pos.z, d = dx * dx + dz * dz;
            if (d < best && d > 0.01) {
                best = d;
                bx = dx;
                bz = dz;
                found = true;
            }
        }
        if (!found) return;
        block.facing = Math.abs(bx) > Math.abs(bz) ? (bx > 0 ? 1 : 3) : (bz > 0 ? 2 : 0);
        markDirty(world, rt.x, rt.y, rt.z);
        log.atInfo().log("Burgeria: counter %d %d %d faces %s", rt.x, rt.y, rt.z, new String[]{"north", "east", "south", "west"}[block.facing]);
    }

    // ---- the order receipt HUD (top-left) for players near a counter with a customer ----

    private final Map<UUID, String> receiptShown = new ConcurrentHashMap<>();

    private void updateReceipts(World world, Store<EntityStore> store, Map<Long, Runtime> counters) {
        for (PlayerRef p : world.getPlayerRefs()) {
            Ref<EntityStore> r = p.getReference();
            if (r == null || !r.isValid()) continue;
            Player player = store.getComponent(r, Player.getComponentType());
            TransformComponent tf = store.getComponent(r, TransformComponent.getComponentType());
            if (player == null || tf == null) continue;
            Vector3d pos = tf.getPosition();
            Runtime best = null;
            CounterBlock bestBlock = null;
            // 0.8.4: kitchen info only for staff: the receipt shows while the player stands on Staff Floor
            boolean onStaffFloor = STAFF_FLOOR.equals(dev.burgeria.station.Blocks.idAt(world,
                    (int) Math.floor(pos.x), (int) Math.floor(pos.y - 0.05), (int) Math.floor(pos.z)));
            double bd = onStaffFloor ? RECEIPT_RANGE * RECEIPT_RANGE : 0;
            for (Runtime rt : counters.values()) {
                double dx = rt.x + 0.5 - pos.x, dy = rt.y + 0.5 - pos.y, dz = rt.z + 0.5 - pos.z;
                double d = dx * dx + dy * dy + dz * dz;
                if (d >= bd) continue;
                CounterBlock b = BlockModule.getComponent(counterType, world, rt.x, rt.y, rt.z);
                if (b == null || !b.open) continue;
                bd = d;
                best = rt;
                bestBlock = b;
            }
            ReceiptHud.Content content = null;
            if (best != null) {
                Customer c = best.front();
                List<String> built = List.copyOf(servingPlate(world, best, bestBlock));
                List<String> order = c == null ? List.of() : List.copyOf(c.order);
                List<String> keys = new ArrayList<>();
                List<Boolean> raw = new ArrayList<>();
                for (BurgeriaData.Layer l : data.resolveAll(built, order)) {
                    keys.add(l.key());
                    raw.add(l.raw());
                }
                String waiting = best.problem != null ? (best.problem.startsWith("!") ? best.problem.substring(1) : best.problem)
                        : best.customers.isEmpty() ? "Waiting for customers..." : best.customers.size() + " on the way...";
                content = new ReceiptHud.Content(c == null ? null : c.name, c != null && c.phase == Customer.Phase.WAITING_FOOD,
                        order, built, keys, raw, waiting);
            }
            String sig = content == null ? null : content.toString();
            if (java.util.Objects.equals(sig, receiptShown.get(p.getUuid()))) continue;
            HudManager huds = player.getHudManager();
            try {
                if (content == null) {
                    huds.removeCustomHud(p, ReceiptHud.KEY);
                    receiptShown.remove(p.getUuid());
                } else {
                    if (huds.getCustomHud(ReceiptHud.KEY) instanceof ReceiptHud hud) hud.show(content);
                    else huds.addCustomHud(p, new ReceiptHud(p, content));
                    receiptShown.put(p.getUuid(), sig);
                }
            } catch (RuntimeException e) {
                log.atWarning().withCause(e).log("Burgeria: could not update the order receipt");
                receiptShown.put(p.getUuid(), sig == null ? "" : sig);
            }
        }
    }

    /** 0.8.4: how far a counter may be from a player standing on Staff Floor for its receipt to show. */
    private static final double RECEIPT_RANGE = 40;
    static final String STAFF_FLOOR = "Burgeria_Staff_Floor";

    private void setProblem(World world, Runtime rt, String problem) {
        if (java.util.Objects.equals(problem, rt.problem)) return;
        rt.problem = problem;
        rt.version++;
        if (problem != null && !problem.equals(rt.loggedProblem)) {
            rt.loggedProblem = problem;
            log.atInfo().log("Burgeria counter %d %d %d (%s): no customers - %s", rt.x, rt.y, rt.z, world.getName(),
                    problem.startsWith("!") ? problem.substring(1) : problem);
        }
    }

    /** Spawns one customer; returns null on success or a problem text starting with "!" (a failure worth retrying). */
    /** How much faster customers come: 1 normal, more with ads running (0.8.3), less after angry walk-outs. */
    private double spawnFactor(CounterBlock block) {
        dev.burgeria.game.Ads ads = dev.burgeria.game.Ads.get();
        double f = 1 + (ads == null ? 0 : ads.boost(block.team));
        return f * (1 - angryDrop(block));
    }

    /** The share of customers kept away by angry walk-outs in the last days (0 in Chill mode). */
    double angryDrop(CounterBlock block) {
        BurgeriaData.Settings s = data.settings();
        if (s.difficulty == 0) return 0;
        int live = 0;
        for (int until : block.angryUntil) if (until > block.day) live++;
        return Math.min(s.angryMaxDrop, live * s.angryDrop);
    }

    /**
     * 0.8.5: where a customer walks in from: spawnDistance back along the walkway, moved further out (up to 12
     * blocks more) while that spot is not free or lies on Staff / Restroom Floor, then to the nearest free spot.
     */
    private static double[] customerSpawn(World world, Lane lane, Runtime rt, double dist) {
        for (int extra = 0; extra <= 12; extra++) {
            double x = lane.x(-dist - extra), z = lane.z(-dist - extra);
            double[] p = Spots.safe(world, x, rt.y, z);
            String floor = dev.burgeria.station.Blocks.idAt(world, (int) Math.floor(p[0]), (int) Math.floor(p[1] + 0.01) - 1, (int) Math.floor(p[2]));
            boolean staffOnly = STAFF_FLOOR.equals(floor) || "Burgeria_Restroom_Floor".equals(floor);
            if (!staffOnly && Spots.standable(world, (int) Math.floor(p[0]), (int) Math.floor(p[1] + 0.01), (int) Math.floor(p[2]))) return p;
        }
        return new double[]{lane.x(-dist), rt.y, lane.z(-dist)};
    }

    private String spawnCustomer(World world, Store<EntityStore> store, Runtime rt, CounterBlock block) {
        List<BurgeriaData.CustomerType> types = data.customers();
        if (types.isEmpty()) return "!customers.json has no customer types.";
        List<String> order = OrderLogic.randomOrder(block.menu, data);
        if (order.isEmpty()) return "!Could not make an order from this menu.";
        ThreadLocalRandom r = ThreadLocalRandom.current();
        BurgeriaData.CustomerType type = types.get(r.nextInt(types.size()));
        if (!NPCPlugin.get().hasRoleName(type.role())) {
            if (warnedRoles.add(type.role())) log.atWarning().log("Burgeria: unknown NPC role '%s' in customers.json", type.role());
            return "!Customer type '" + type.role() + "' does not exist (customers.json).";
        }
        BurgeriaData.Settings s = data.settings();
        Lane lane = lane(rt, block);
        double[] at = customerSpawn(world, lane, rt, s.spawnDistance);   // 0.8.5: never on staff / restroom floor
        Vector3d pos = new Vector3d(at[0], at[1], at[2]);
        Rotation3f rot = new Rotation3f(0f, lane.yawAlong(), 0f);
        Pair<Ref<EntityStore>, ?> spawned;
        try {
            spawned = NPCPlugin.get().spawnNPC(store, type.role(), null, pos, rot);
        } catch (RuntimeException e) {
            log.atWarning().withCause(e).log("Burgeria: spawning customer '%s' failed", type.role());
            return "!Spawning a customer failed (see the server log).";
        }
        if (spawned == null || spawned.first() == null) return "!The game refused to spawn customer '" + type.role() + "'.";
        Ref<EntityStore> ref = spawned.first();
        // never written to the world save: a restart simply starts with an empty queue
        store.putComponent(ref, EntityStore.REGISTRY.getNonSerializedComponentType(), NonSerialized.get());
        String name = type.names().get(r.nextInt(type.names().size()));
        Customer cust = new Customer(ref, name, order);
        if (block.arrived == 0) block.repStart = block.reputation;
        cust.number = block.nextOrder;
        block.nextOrder = block.nextOrder % 99999 + 1;
        block.arrived++;
        markDirty(world, rt.x, rt.y, rt.z);
        cust.wellDone = r.nextDouble() < data.stations().wellDoneChance;
        pickSide(world, rt, cust, r);
        BurgeriaData.Settings st = data.settings();
        double atmChance = st.atmChanceMin + r.nextDouble() * Math.max(0, st.atmChanceMax - st.atmChanceMin);
        if (r.nextDouble() < atmChance) cust.atm = atmSpot(world, rt);
        rt.customers.add(cust);
        rt.version++;
        log.atInfo().log("Burgeria: customer %s (%s) arrives at counter %d %d %d", name, type.role(), rt.x, rt.y, rt.z);
        return null;
    }

    static final String[] SIDES = {"Burgeria_Fries", "Burgeria_Nuggets"};
    static final String[] DIPS = {"Burgeria_Ketchup", "Burgeria_Mayo", "Burgeria_Mustard", "Burgeria_BBQ_Sauce"};

    /** 0.8.5: some customers also want fries or nuggets (with a Deep Fryer near the counter), often with a dip (with a
     *  Kitchen Mixer near). Nuggets: Fried Chicken cut on a Cutting Board. */
    private void pickSide(World world, Runtime rt, Customer c, ThreadLocalRandom r) {
        BurgeriaData.Settings s = data.settings();
        long now = System.currentTimeMillis();
        if (now - rt.sidesScanned > 30_000) {
            rt.sidesScanned = now;
            rt.hasFryer = false;
            rt.hasMixer = false;
            int range = (int) Math.max(8, s.waitingRange);
            for (int dx = -range; dx <= range && !(rt.hasFryer && rt.hasMixer); dx++)
                for (int dz = -range; dz <= range; dz++)
                    for (int dy = -2; dy <= 3; dy++) {
                        String id = dev.burgeria.station.Blocks.idAt(world, rt.x + dx, rt.y + dy, rt.z + dz);
                        if (id == null || !id.startsWith("Burgeria_")) continue;
                        if (id.contains("Fryer")) rt.hasFryer = true;
                        else if (id.contains("Kitchen_Mixer")) rt.hasMixer = true;
                    }
        }
        if (!rt.hasFryer || r.nextDouble() >= s.sideChance) return;
        c.side = SIDES[r.nextInt(SIDES.length)];
        if (rt.hasMixer && r.nextDouble() < s.dipChance) c.dip = DIPS[r.nextInt(DIPS.length)];
    }

    /** "Fries with a Ketchup dip", or "" without a side. */
    String sideText(Customer c) {
        if (c.side == null) return "";
        String n = itemName(c.side);
        return c.dip == null ? n : n + " with a " + itemName(c.dip) + " dip";
    }

    private static String itemName(String id) {
        return switch (id) {
            case "Burgeria_Fries" -> "Fries";
            case "Burgeria_Nuggets" -> "Chicken Nuggets";
            case "Burgeria_BBQ_Sauce" -> "BBQ";
            default -> id.replace("Burgeria_", "").replace('_', ' ');
        };
    }

    private void despawn(ComponentAccessor<EntityStore> store, Customer c) {
        if (store instanceof Store<EntityStore> st) { c.thought.clear(st); c.meal.clear(st); }
        if (c.ref.isValid()) {
            if (store instanceof Store<EntityStore> st) st.removeEntity(c.ref, RemoveReason.REMOVE);
            else if (store instanceof com.hypixel.hytale.component.CommandBuffer<EntityStore> cb) cb.removeEntity(c.ref, RemoveReason.REMOVE);
        }
    }

    // ---------------------------------------------------------------------------------
    // Player actions (world thread). Called from the counter UI; each returns a notice for it.
    // ---------------------------------------------------------------------------------

    /** What the counter UI shows. customer is null when nobody is at the counter. */
    public record CounterView(boolean open, int reputation, List<String> menu, List<String> plate,
                              String customer, boolean orderTaken, List<String> order, int queue, int hour, String problem) {}

    public CounterBlock counterAt(World world, int x, int y, int z) {
        return BlockModule.getComponent(counterType, world, x, y, z);
    }

    public void markDirty(World world, int x, int y, int z) {
        BlockModule.BlockStateInfo info = BlockModule.getComponent(BlockModule.BlockStateInfo.getComponentType(), world, x, y, z);
        if (info != null) info.markNeedsSaving();
    }

    /** Bumped whenever something the UI shows changes; open pages compare it to know when to redraw. */
    public int version(World world, int x, int y, int z) {
        Runtime rt = existing(world, x, y, z);
        return rt == null ? -1 : rt.version;
    }

    public CounterView view(World world, int x, int y, int z) {
        CounterBlock block = counterAt(world, x, y, z);
        if (block == null) return null;
        track(world, x, y, z);
        Runtime rt = runtime(world, x, y, z);
        Customer front = rt.front();
        int hour = world.getEntityStore().getStore().getResource(WorldTimeResource.getResourceType()).getCurrentHour();
        return new CounterView(block.open, block.reputation, List.copyOf(block.menu), List.copyOf(servingPlate(world, rt, block)),
                front == null ? null : front.name, front != null && front.phase == Customer.Phase.WAITING_FOOD,
                front == null ? List.of() : List.copyOf(front.order), rt.customers.size(), hour,
                rt.problem == null ? null : rt.problem.startsWith("!") ? rt.problem.substring(1) : rt.problem);
    }

    /** Puts an ingredient on the menu or takes it off (menu page). */
    public String setOnMenu(World world, int x, int y, int z, String item, boolean on, UUID player) {
        CounterBlock block = counterAt(world, x, y, z);
        if (block == null) return "The counter is gone.";
        String denied = access(world, x, y, z, player, null);
        if (denied != null) return denied;
        if (block.open) return "Close the shop before changing the menu.";
        BurgeriaData.Ingredient ing = data.ingredient(item);
        if (ing == null) return Names.plain(item) + " is not a Burgeria ingredient.";
        if (on == block.menu.contains(item)) return "";
        if (on && licenses != null && !licenses.maySell(player, item)) {
            BurgeriaData.License l = data.license(ing.license());
            return "You need the " + (l == null ? ing.license() : l.name()) + " to sell " + Names.plain(item)
                    + ". Buy it in the Licences app on the Manager PC.";
        }
        if (on) block.menu.add(item); else block.menu.remove(item);
        changed(world, x, y, z);
        return (on ? "Now selling " : "Stopped selling ") + Names.plain(item) + ".";
    }

    // ---------------------------------------------------------------------------------
    // End of the day: the ticket
    // ---------------------------------------------------------------------------------

    /** Coins a Burgeria paid (licences) since its counter last ticked, by team id; booked on its counter's ticket. */
    private final Map<String, Long> paidToday = new ConcurrentHashMap<>();
    /** How many licences each Burgeria bought since its counter last ticked. */
    private final Map<String, Integer> boughtToday = new ConcurrentHashMap<>();

    /** A Burgeria paid coins (a licence): shows under "Paid" on its next day ticket. */
    public void paid(String team, long amount) {
        if (team != null && amount > 0) {
            paidToday.merge(team, amount, Long::sum);
            boughtToday.merge(team, 1, Integer::sum);
        }
    }

    /** How far from the counter a Burgeria's players see its day ticket. */
    private static final double TICKET_RANGE = 64;

    /**
     * Prints the day's ticket for the Burgeria's players near this counter, then starts a new day (takings cleared,
     * order numbers back to 00001). A day without customers or costs is skipped unless the shop is closed by hand.
     */
    private void endDay(World world, Store<EntityStore> store, Runtime rt, CounterBlock block, boolean forceTicket) {
        if (forceTicket || block.hadDay()) {
            double rating = block.served == 0 ? 0 : block.scoreSum / (double) block.served / 100.0 * 5.0;
            int last = block.arrived == 0 ? 0 : (block.nextOrder + 99998) % 99999 + 1;
            dev.burgeria.ui.DayTicketPage.Ticket ticket = new dev.burgeria.ui.DayTicketPage.Ticket(block.day, 1, last,
                    block.arrived, block.served, block.perfect, block.missed, block.missedValue, block.earned,
                    block.underpaid, block.paid, block.licences, block.reputation - block.repStart, rating, block.open);
            dev.burgeria.game.Burgerias.Team team = burgerias == null ? null : burgerias.team(block.team);
            for (PlayerRef p : world.getPlayerRefs()) {
                Ref<EntityStore> r = p.getReference();
                if (r == null || !r.isValid()) continue;
                if (team != null && !team.members().isEmpty() && !team.members().contains(p.getUuid())) continue;
                TransformComponent tf = store.getComponent(r, TransformComponent.getComponentType());
                if (tf == null) continue;
                Vector3d pos = tf.getPosition();
                double dx = rt.x + 0.5 - pos.x, dy = rt.y + 0.5 - pos.y, dz = rt.z + 0.5 - pos.z;
                if (dx * dx + dy * dy + dz * dz > TICKET_RANGE * TICKET_RANGE) continue;
                try {
                    dev.burgeria.ui.DayTicketPage.open(p, r, store, this, world, rt.x, rt.y, rt.z, ticket);
                } catch (RuntimeException e) {
                    log.atWarning().withCause(e).log("Burgeria: could not show the day ticket");
                }
            }
            log.atInfo().log("Burgeria: day %d ends at counter %d %d %d: %d/%d served, earned %d, lost %d, paid %d",
                    block.day, rt.x, rt.y, rt.z, block.served, block.arrived, block.earned, block.missedValue + block.underpaid, block.paid);
        }
        if (dev.burgeria.game.Ads.get() != null) dev.burgeria.game.Ads.get().dayEnded(block.team);
        if (dev.burgeria.game.Staff.get() != null && block.team != null) {   // 0.8.5: wages, new candidates
            dev.burgeria.game.Burgerias.Team team = burgerias == null ? null : burgerias.team(block.team);
            dev.burgeria.game.Staff.get().dayEnded(block.team, team == null ? null : team.owner());
        }
        block.newDay();
        markDirty(world, rt.x, rt.y, rt.z);
        rt.version++;
    }

    /** Result of opening / closing a counter; ticketShown tells the counter UI not to redraw over the day ticket. */
    public record OpenResult(String message, boolean ticketShown) {}

    public String setOpen(World world, int x, int y, int z, boolean open) {
        // Closing from the day-ticket itself must not print a second, fresh ticket.
        return setOpen(world, x, y, z, open, false).message();
    }

    /** Called by the counter screen: closing by hand always shows the day's ticket. */
    public OpenResult setOpenDetailed(World world, int x, int y, int z, boolean open) {
        return setOpen(world, x, y, z, open, true);
    }

    private OpenResult setOpen(World world, int x, int y, int z, boolean open, boolean printTicketOnClose) {
        CounterBlock block = counterAt(world, x, y, z);
        if (block == null) return new OpenResult("The counter is gone.", false);
        if (open) {
            if (plates != null) {
                List<String> missing = plates.missingKitchen(world, x, y, z);
                if (!missing.isEmpty()) return new OpenResult("The shop can't open yet: a Burgeria kitchen needs at least one of each station within "
                        + (int) data.stations().kitchenRange + " blocks of this counter. Missing: " + String.join(", ", missing) + ".", false);
            }
            String problem = OrderLogic.validateMenu(block.menu, data);
            if (problem != null) return new OpenResult(problem, false);
        }
        boolean wasOpen = block.open;
        block.open = open;
        changed(world, x, y, z);
        boolean ticketShown = false;
        if (wasOpen && !open && (printTicketOnClose || block.hadDay())) {
            Runtime rt = existing(world, x, y, z);
            if (rt != null) {
                // From the counter screen, even an empty day prints a ticket; the day-ticket's own Close button does not.
                endDay(world, world.getEntityStore().getStore(), rt, block, printTicketOnClose);
                ticketShown = true;
            }
        }
        BurgeriaData.Settings s = data.settings();
        String msg = open ? "Shop open! Customers come from hour " + s.openHour + " to " + s.lastSpawnHour + "."
                : "Shop closed. Customers in the queue will leave.";
        return new OpenResult(msg, ticketShown);
    }

    /** What a counter action did: the message, and whether a burger was handed over (then: ka-ching). */
    public record Action(String message, boolean served, boolean card) {
        public Action(String message, boolean served) { this(message, served, false); }
    }

    /** Where a customer stands to use the nearest BunBank ATM round this counter (x, y, z, then the ATM's centre),
     *  or null when there is none. World thread. */
    private double[] atmSpot(World world, Runtime rt) {
        int range = (int) Math.round(data.settings().waitingRange);
        double[] best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -range; dx <= range; dx++)
            for (int dz = -range; dz <= range; dz++) {
                if (dx * dx + dz * dz > range * range) continue;
                for (int dy = -3; dy <= 1; dy++) {
                    int x = rt.x + dx, y = rt.y + dy, z = rt.z + dz;
                    var t = dev.burgeria.station.Blocks.type(world, x, y, z);
                    if (t == null || !dev.burgeria.game.Bank.ATM.equals(t.getId()) || dev.burgeria.station.Blocks.isFiller(world, x, y, z)) continue;
                    for (int[] o : new int[][]{{0, 1}, {1, 0}, {0, -1}, {-1, 0}}) {   // a free cell next to it, nearest the counter
                        int sx = x + o[0], sz = z + o[1];
                        if (dev.burgeria.station.Blocks.type(world, sx, y, sz) != null || dev.burgeria.station.Blocks.type(world, sx, y + 1, sz) != null) continue;
                        double d = (sx - rt.x) * (sx - rt.x) + (sz - rt.z) * (sz - rt.z);
                        if (d < bestD) { bestD = d; best = new double[]{sx + 0.5, y, sz + 0.5, x + 0.5, y + 1, z + 0.5}; }
                    }
                }
            }
        return best;
    }

    /**
     * Use (E) with the Spatula on the counter, or the counter screen's customer button: takes the waiting customer's
     * order; once it is taken, serves the burger built on the nearest prep station.
     */
    public Action customerAction(World world, int x, int y, int z, PlayerRef player,
                                 Ref<EntityStore> playerEntity, ComponentAccessor<EntityStore> accessor) {
        CounterBlock block = counterAt(world, x, y, z);
        if (block == null) return new Action("The counter is gone.", false);
        String denied = access(world, x, y, z, player.getUuid(), player.getUsername());
        if (denied != null) return new Action(denied, false);
        if (!block.open) return new Action("The shop is closed. Open it on the Manager PC (Shop Counter app).", false);
        Runtime rt = runtime(world, x, y, z);
        // the customer at the counter waiting to order, and the oldest one waiting for food (maybe in the waiting area)
        Customer orderer = null, cooking = null;
        for (Customer c : rt.customers) {
            if (orderer == null && c.phase == Customer.Phase.WAITING_ORDER) orderer = c;
            if (cooking == null && c.phase == Customer.Phase.WAITING_FOOD) cooking = c;
        }
        if (orderer == null && cooking == null) return new Action("Nobody is at the counter yet.", false);
        if (plates != null && !plates.pickupsNear(world, x, y, z, PICKUP_RANGE).isEmpty()) {
            // 0.8.3: with a Pickup Counter, orders go out there; this counter only takes orders
            if (orderer == null) return new Action("Orders go out on the Pickup Counter: pick the burger up from the Prep Station"
                    + " with the Spatula, then Use (E) the Pickup Counter.", false);
        } else {
        List<String> burger = servingPlate(world, rt, block);
        // a burger ready: it goes to the waiting customer whose order it fits best; else take the next order
        if (cooking != null && (burger.size() >= 2 || orderer == null)) {
            if (burger.size() < 2)
                return new Action("Build " + cooking.name + "'s burger on a Burger Prep Station near this counter (at least 2 layers),"
                        + " or keep one ready in a Food Warmer, then Use (E) the counter with the Spatula.", false);
            List<String> built = List.copyOf(burger);
            Customer to = cooking;
            double best = -1;
            for (Customer c : rt.customers) {
                if (c.phase != Customer.Phase.WAITING_FOOD) continue;
                double sc = OrderLogic.scoreBuilt(built, c.order, data);
                if (sc > best + 1e-9) { best = sc; to = c; }
            }
            return new Action(serve(world, x, y, z, block, to, built, false, player, playerEntity, accessor), true, to.card);
        }
        }
        orderer.phase = Customer.Phase.WAITING_FOOD;
        changed(world, x, y, z);
        boolean pickupMode = plates != null && !plates.pickupsNear(world, x, y, z, PICKUP_RANGE).isEmpty();
        return new Action(orderer.name + " placed an order (see the receipt, top left)"
                + (orderer.wellDone ? " and likes it well done" : "")
                + (orderer.side != null ? ", plus " + sideText(orderer) + " (carry it when you serve)" : "") + ". Build it on the prep station,"
                + (pickupMode ? " bottom to top, pick it up with the Spatula and put it on the Pickup Counter."
                        : " bottom to top, then Use (E) this counter with the Spatula again."), false);
    }

    // ---------------------------------------------------------------------------------
    // 0.8.3 Pickup Counter: an order put down there calls the waiting customer it fits best
    // ---------------------------------------------------------------------------------

    /** How far a Pickup Counter may be from the order counter (blocks). */
    static final double PICKUP_RANGE = 16;
    /** Who put the order on each Pickup Counter ("world:x,y,z" -> player): they get paid. */
    private final Map<String, UUID> pickupOwners = new ConcurrentHashMap<>();

    private static String pickupKey(World world, int x, int y, int z) {
        return world.getName() + ":" + x + "," + y + "," + z;
    }

    /** An order was put on the Pickup Counter at x,y,z: the waiting customer it fits best comes for it. Their name, or null. */
    public String orderReady(World world, int x, int y, int z, List<String> burger, PlayerRef player) {
        pickupOwners.put(pickupKey(world, x, y, z), player.getUuid());
        Customer best = bestFor(world, x, y, z, burger);
        if (best == null) return null;
        best.pickup = new int[]{x, y, z};
        best.pickupStand = null;
        best.pickupBy = player.getUuid();
        return best.name;
    }

    /** True when a customer is on the way to the order on this Pickup Counter. */
    public boolean pickupClaimed(World world, int x, int y, int z) {
        Map<Long, Runtime> all = worlds.get(world.getName());
        if (all == null) return false;
        for (Runtime rt : all.values())
            for (Customer c : rt.customers)
                if (c.pickup != null && c.pickup[0] == x && c.pickup[1] == y && c.pickup[2] == z) return true;
        return false;
    }

    private Customer bestFor(World world, int x, int y, int z, List<String> burger) {
        Map<Long, Runtime> all = worlds.get(world.getName());
        if (all == null) return null;
        Customer best = null;
        double bestScore = -1;
        for (Runtime rt : all.values()) {
            double dx = rt.x - x, dz = rt.z - z;
            if (dx * dx + dz * dz > PICKUP_RANGE * PICKUP_RANGE) continue;
            for (Customer c : rt.customers) {
                if (c.phase != Customer.Phase.WAITING_FOOD || c.pickup != null) continue;
                double sc = OrderLogic.scoreBuilt(burger, c.order, data);
                if (sc > bestScore + 1e-9) { bestScore = sc; best = c; }
            }
        }
        return best;
    }

    /** A customer who ordered: is an order waiting, unclaimed, on a Pickup Counter near this counter? */
    private void claimWaitingPickup(World world, Runtime rt, Customer c) {
        if (plates == null) return;
        for (int[] p : plates.pickupsNear(world, rt.x, rt.y, rt.z, PICKUP_RANGE)) {
            if (pickupClaimed(world, p[0], p[1], p[2])) continue;
            List<String> items = plates.pickupItems(world, p[0], p[1], p[2]);
            if (items.isEmpty() || bestFor(world, p[0], p[1], p[2], items) != c) continue;
            c.pickup = p;
            c.pickupStand = null;
            c.pickupBy = pickupOwners.get(pickupKey(world, p[0], p[1], p[2]));
            rt.version++;
            return;
        }
    }

    /** Walks the customer to their Pickup Counter; there they take the order, pay and leave. */
    private void collect(World world, Store<EntityStore> store, Runtime rt, CounterBlock block, Customer c, double dt) {
        if (c.seated) stand(store, c);
        int[] p = c.pickup;
        if (c.pickupStand == null) {
            // the free side of the Pickup Counter nearest to the customer
            TransformComponent tf = store.getComponent(c.ref, TransformComponent.getComponentType());
            Vector3d at = tf == null ? new Vector3d(p[0], p[1], p[2]) : tf.getPosition();
            double bd = Double.MAX_VALUE;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = p[0] + d[0], nz = p[2] + d[1];
                if (dev.burgeria.station.Blocks.type(world, nx, p[1], nz) != null
                        || dev.burgeria.station.Blocks.type(world, nx, p[1] + 1, nz) != null) continue;
                double ddx = nx + 0.5 - at.x, ddz = nz + 0.5 - at.z, dd = ddx * ddx + ddz * ddz;
                if (dd < bd) { bd = dd; c.pickupStand = new double[]{nx + 0.5, p[1], nz + 0.5}; }
            }
            if (c.pickupStand == null) c.pickupStand = new double[]{p[0] + 0.5, p[1] + 1, p[2] + 0.5};
        }
        walkTo(store, c, c.pickupStand[0], c.pickupStand[1], c.pickupStand[2], dt);
        if (!c.arrived && c.walkTime < 20) return;
        List<String> items = plates == null ? List.of() : plates.pickupItems(world, p[0], p[1], p[2]);
        if (items.isEmpty()) {   // somebody took it back: wait again
            c.pickup = null;
            return;
        }
        plates.clearPickup(world, p[0], p[1], p[2]);
        pickupOwners.remove(pickupKey(world, p[0], p[1], p[2]));
        PlayerRef payee = null;
        for (PlayerRef pr : world.getPlayerRefs()) {
            if (pr.getUuid().equals(c.pickupBy)) { payee = pr; break; }
            if (payee == null) payee = pr;
        }
        Ref<EntityStore> pref = payee == null ? null : payee.getReference();
        if (payee == null || pref == null || !pref.isValid()) {   // nobody online to pay: they take it and go
            c.phase = Customer.Phase.LEAVING;
            c.served = true;
            block.served++;
            changed(world, rt.x, rt.y, rt.z);
            return;
        }
        serve(world, rt.x, rt.y, rt.z, block, c, items, true, payee, pref, store);
        dev.burgeria.station.Sounds.at(store, c.card ? dev.burgeria.game.Bank.SFX_CARD : CounterUseInteraction.KACHING,
                p[0] + 0.5, p[1] + 1, p[2] + 0.5, 1f);
    }

    /** The burger that would be served at this counter right now (bottom first), for the counter screen. */
    public List<String> burgerForCounter(World world, int x, int y, int z) {
        CounterBlock block = counterAt(world, x, y, z);
        if (block == null) return List.of();
        return List.copyOf(servingPlate(world, runtime(world, x, y, z), block));
    }

    // ---- 0.8.5 staff (Workers) ----
    private final Workers workers = new Workers(this);
    private final Inspector inspector = new Inspector(this);

    void changedAt(World world, int x, int y, int z) { changed(world, x, y, z); }
    PlateSource plateSource() { return plates; }
    dev.burgeria.game.Burgerias burgeriasRef() { return burgerias; }
    BurgeriaData dataRef() { return data; }
    Lane laneOf(Runtime rt, CounterBlock block) { return lane(rt, block); }
    void setPickupOwner(World world, int[] p, UUID id) { pickupOwners.put(pickupKey(world, p[0], p[1], p[2]), id); }

    /** What this order costs the customer at this counter now (reputation bonus and the owner's prices). */
    long orderPrice(CounterBlock block, Customer c) {
        int level = OrderLogic.reputationLevel(block.reputation);
        long side = c.side == null ? 0 : data.settings().sidePrice + (c.dip == null ? 0 : data.settings().dipPrice);
        return Math.round(OrderLogic.price(c.order, data) * (1 + data.settings().reputationPriceBonusPerLevel * level)
                * markupFactor(block, c.order)) + side;
    }

    /** An employee made the order and there is no Pickup Counter: handed over directly (paid to the owner if online). */
    void staffServe(World world, Store<EntityStore> store, Runtime rt, CounterBlock block, Customer c, UUID owner) {
        PlayerRef payee = null;
        for (PlayerRef pr : world.getPlayerRefs()) if (pr.getUuid().equals(owner)) payee = pr;
        Ref<EntityStore> pref = payee == null ? null : payee.getReference();
        if (payee == null || pref == null || !pref.isValid()) {
            c.phase = Customer.Phase.LEAVING;
            c.served = true;
            block.served++;
            changed(world, rt.x, rt.y, rt.z);
            return;
        }
        serve(world, rt.x, rt.y, rt.z, block, c, new ArrayList<>(c.order), true, payee, pref, store);
    }

    private void changed(World world, int x, int y, int z) {
        markDirty(world, x, y, z);
        Runtime rt = existing(world, x, y, z);
        if (rt != null) rt.version++;
    }

    private String serve(World world, int x, int y, int z, CounterBlock block, Customer c, List<String> burger, boolean carriedBurger,
                         PlayerRef player, Ref<EntityStore> playerEntity, ComponentAccessor<EntityStore> accessor) {
        double score = OrderLogic.scoreBuilt(burger, c.order, data);
        // 0.8.5 sides: the server hands over the fries / nuggets and the dip from their inventory (staff make their own)
        long sideMoney = 0;
        String sideNote = "";
        if (c.side != null) {
            BurgeriaData.Settings ss = data.settings();
            boolean gotSide = c.staffMade || Stock.take(playerEntity, accessor, c.side);
            boolean gotDip = c.dip == null || (gotSide && (c.staffMade || Stock.take(playerEntity, accessor, c.dip)));
            if (gotSide) sideMoney += ss.sidePrice;
            if (gotSide && c.dip != null && gotDip) sideMoney += ss.dipPrice;
            if (!gotSide) {
                score = Math.max(0, score - 0.15);
                sideNote = "  (no " + itemName(c.side) + " for " + c.name + ": carry them when you serve)";
            } else if (!gotDip) {
                score = Math.max(0, score - 0.07);
                sideNote = "  (" + c.name + " wanted a " + itemName(c.dip) + " dip)";
            } else {
                sideNote = "  +" + sideText(c);
            }
        }
        int overcooked = 0;
        for (BurgeriaData.Layer l : data.resolveAll(burger, c.order)) if (l.overcooked()) overcooked++;
        // overcooked food still sells, but a customer who didn't want it well done gains you nothing and reviews badly
        boolean complains = overcooked > 0 && !c.wellDone;
        double quality = OrderLogic.quality(data.resolveAll(burger, c.order));
        int level = OrderLogic.reputationLevel(block.reputation);
        long money = Math.round(Math.min(OrderLogic.price(c.order, data), OrderLogic.priceBuilt(burger, c.order, data))
                * score * (1 + data.settings().reputationPriceBonusPerLevel * level) * markupFactor(block, c.order))
                + sideMoney;
        int rep = OrderLogic.reputationGain(c.order, data);
        boolean blocked = OrderLogic.menuBlocksReputation(block.menu, block.reputation, data);
        UUID id = player.getUuid();
        int combo = combos.getOrDefault(id, 0);

        String mood;
        int delta = 0;
        if (score >= 0.999) {
            mood = "Perfect! " + c.name + " is delighted.";
            if (!blocked) delta = (int) Math.floor(rep * (1 + 0.1 * combo));
            combos.put(id, combo + 1);
        } else {
            combos.put(id, 0);
            if (score >= 0.75) { mood = c.name + " is happy."; if (!blocked) delta = rep; }
            else if (score >= 0.5) mood = c.name + " is not very satisfied...";
            else if (score > 0) { mood = c.name + " is angry!"; delta = -rep; }
            else { mood = c.name + " is furious!!"; delta = -2 * rep; }
        }
        if (complains) {
            mood = c.name + " complains: " + (overcooked == 1 ? "a layer was" : overcooked + " layers were") + " overcooked!";
            delta = Math.min(delta, 0);
            combos.put(id, 0);
        } else if (overcooked > 0) {
            mood = mood + " (" + c.name + " likes it well done.)";
        }
        block.reputation = Math.max(0, block.reputation + delta);
        if (!carriedBurger) {
            if (!block.plate.isEmpty()) block.plate.clear();
            else if (plates != null) {
                if (!plates.plateNear(world, x, y, z).isEmpty()) plates.clearPlateNear(world, x, y, z);
                else plates.takeWarmerBurger(world, x, y, z, burger);   // it came out of a Food Warmer
            }
        }
        if (money > 0 && !c.prepaid) {   // 0.8.5: register customers paid when they ordered
            dev.burgeria.game.Bank bank = dev.burgeria.game.Bank.get();
            if (c.card && bank != null) bank.add(id, money);   // paid by bank card: onto the server's BunBank balance
            else Coins.pay(data, money, playerEntity, accessor);
        }
        c.phase = Customer.Phase.LEAVING;
        c.served = true;
        // 0.8.4: most customers with a carried tray eat in when there is a booth or diner chair free
        if (ThreadLocalRandom.current().nextDouble() < (c.prepaid ? 0.75 : 0.6)) {   // 0.8.4 / 0.8.5: register customers eat in more
            c.eatIn = true;
        }
        long full = Math.round(OrderLogic.price(c.order, data) * (1 + data.settings().reputationPriceBonusPerLevel * level)
                * markupFactor(block, c.order));
        block.served++;
        if (score >= 0.999) block.perfect++;
        block.earned += money;
        block.underpaid += Math.max(0, full - money);
        block.scoreSum += Math.round(Math.max(0, Math.min(1, complains ? Math.min(score, 0.3) : score)) * 100);
        changed(world, x, y, z);

        StringBuilder msg = new StringBuilder(mood).append("  Score ").append(Math.round(score * 100)).append("%  +")
                .append(Coins.format(money));
        if (delta != 0) msg.append("  ").append(delta > 0 ? "+" : "").append(delta).append(" rep");
        if (combo > 0 && score >= 0.999) msg.append("  Combo x").append(combo + 1);
        msg.append(sideNote);
        if (quality < 0.999) msg.append("  (raw layers only count half: cut and grill them first)");
        if (blocked && delta >= 0) msg.append("  (Add newer-chapter ingredients to the menu to keep gaining reputation.)");
        if (burgerias != null) {
            dev.burgeria.game.Burgerias.Review review = burgerias.served(id, player.getUsername(), block.team, c.name,
                    complains ? Math.min(score, 0.3) : score, money, block.reputation);
            msg.append("  Review (").append(review.mood().label).append("): \"").append(review.text()).append('"');
        }
        try {
            com.hypixel.hytale.server.core.util.NotificationUtil.sendNotification(player.getPacketHandler(), Message.raw(msg.toString()),
                    score >= 0.75 ? com.hypixel.hytale.protocol.packets.interface_.NotificationStyle.Success
                            : score >= 0.5 ? com.hypixel.hytale.protocol.packets.interface_.NotificationStyle.Warning
                            : com.hypixel.hytale.protocol.packets.interface_.NotificationStyle.Danger);
        } catch (RuntimeException e) {
            log.atWarning().withCause(e).log("Burgeria: could not send the serve notification");
        }
        return msg.toString();
    }

    /** The customer at the counter nearest a prep station: their name, whether the order is taken, the order. */
    public record NearOrder(String customer, boolean taken, List<String> order, List<String> menu) {}

    /** The customer waiting at the nearest counter within range, or null (no counter / nobody there). */
    public NearOrder orderNear(World world, double px, double py, double pz, double range) {
        int[] pos = nearest(world, px, py, pz, range);
        if (pos == null) return null;
        CounterBlock block = counterAt(world, pos[0], pos[1], pos[2]);
        if (block == null) return null;
        Runtime rt = existing(world, pos[0], pos[1], pos[2]);
        Customer front = rt == null ? null : rt.front();
        if (front == null) return new NearOrder(null, false, List.of(), List.copyOf(block.menu));
        return new NearOrder(front.name, front.phase == Customer.Phase.WAITING_FOOD, List.copyOf(front.order), List.copyOf(block.menu));
    }

    /** True when the nearest counter within range is open and someone stands at it (the Spatula then serves). */
    public boolean customerWaitingNear(World world, double px, double py, double pz, double range) {
        int[] pos = nearest(world, px, py, pz, range);
        if (pos == null) return false;
        CounterBlock block = counterAt(world, pos[0], pos[1], pos[2]);
        if (block == null || !block.open) return false;
        Runtime rt = existing(world, pos[0], pos[1], pos[2]);
        return rt != null && rt.front() != null;
    }

    /**
     * Hit with the Spatula: the customer walks off without ordering (like the broom of the old modpack).
     * target is the entity that was hit, if known; otherwise the nearest customer within range of the player.
     * Returns the customer's name, or null when nobody was shooed.
     */
    public String shoo(World world, Ref<EntityStore> target, double px, double py, double pz, double range) {
        Map<Long, Runtime> counters = worlds.get(world.getName());
        if (counters == null) return null;
        Store<EntityStore> store = world.getEntityStore().getStore();
        Runtime bestRt = null;
        Customer best = null;
        double bestD = range * range;
        for (Runtime rt : counters.values()) {
            for (Customer c : rt.customers) {
                if (c.phase == Customer.Phase.LEAVING || !c.ref.isValid()) continue;
                if (target != null && c.ref.equals(target)) {
                    best = c;
                    bestRt = rt;
                    bestD = -1;
                    break;
                }
                TransformComponent tf = store.getComponent(c.ref, TransformComponent.getComponentType());
                if (tf == null) continue;
                Vector3d p = tf.getPosition();
                double dx = p.x - px, dy = p.y - py, dz = p.z - pz;
                double d = dx * dx + dy * dy + dz * dz;
                if (d <= bestD) {
                    bestD = d;
                    best = c;
                    bestRt = rt;
                }
            }
            if (bestD < 0) break;
        }
        if (best == null) return null;
        best.phase = Customer.Phase.LEAVING;
        bestRt.version++;
        return best.name;
    }

    /** True when ref is a customer of a counter in this world (waiting, ordering or walking up). */
    public boolean isCustomer(World world, Ref<EntityStore> ref) {
        Map<Long, Runtime> counters = worlds.get(world.getName());
        if (counters == null || ref == null) return false;
        for (Runtime rt : counters.values())
            for (Customer c : rt.customers)
                if (c.ref.equals(ref)) return true;
        return false;
    }

    private Runtime existing(World world, int x, int y, int z) {
        Map<Long, Runtime> counters = worlds.get(world.getName());
        return counters == null ? null : counters.get(key(x, y, z));
    }

    // ---- open counter pages (redrawn from the tick when their counter changes) --------------

    /** Something that shows a counter and wants a redraw when it changes. Called on the world thread. */
    public interface Watcher {
        String worldName();
        int[] counterPos();
        int seenVersion();
        void redraw();
    }

    private final java.util.Set<Watcher> watchers = ConcurrentHashMap.newKeySet();

    public void watch(Watcher w) { watchers.add(w); }

    public void unwatch(Watcher w) { watchers.remove(w); }

    private void notifyWatchers(World world) {
        for (Watcher w : watchers) {
            if (!w.worldName().equals(world.getName())) continue;
            int[] p = w.counterPos();
            Runtime rt = existing(world, p[0], p[1], p[2]);
            if (rt != null && rt.version != w.seenVersion()) {
                try {
                    w.redraw();
                } catch (RuntimeException e) {
                    watchers.remove(w);
                    log.atWarning().withCause(e).log("Burgeria: dropping a counter page that failed to redraw");
                }
            }
        }
    }

    /** An order at a counter, for the Order Board and the Order Number display. */
    public record OpenOrder(int number, String customer, boolean taken, List<String> order) {}

    /** The orders of the customers at the nearest counter within range (front first, leaving ones skipped). */
    public List<OpenOrder> ordersNear(World world, double px, double py, double pz, double range) {
        int[] pos = nearest(world, px, py, pz, range);
        if (pos == null) return null;
        Runtime rt = existing(world, pos[0], pos[1], pos[2]);
        List<OpenOrder> out = new ArrayList<>();
        if (rt == null) return out;
        for (Customer c : rt.customers) {
            if (c.phase == Customer.Phase.LEAVING) continue;
            out.add(new OpenOrder(c.number, c.name, c.phase == Customer.Phase.WAITING_FOOD, List.copyOf(c.order)));
        }
        return out;
    }

    /** True when a counter within range of this position has its shop open (the Burgeria Sign shows OPEN). */
    public boolean openNear(World world, double px, double py, double pz, double range) {
        Map<Long, Runtime> counters = worlds.get(world.getName());
        if (counters == null) return false;
        for (Runtime rt : counters.values()) {
            double dx = rt.x + 0.5 - px, dy = rt.y + 0.5 - py, dz = rt.z + 0.5 - pz;
            if (dx * dx + dy * dy + dz * dz > range * range) continue;
            CounterBlock b = counterAt(world, rt.x, rt.y, rt.z);
            if (b != null && b.open) return true;
        }
        return false;
    }

    /** Nearest tracked counter within range of a position in this world, as {x,y,z}, or null. */
    public int[] nearest(World world, double px, double py, double pz, double range) {
        Map<Long, Runtime> counters = worlds.get(world.getName());
        if (counters == null) return null;
        int[] best = null;
        double bestD = range * range;
        for (Runtime rt : counters.values()) {
            double dx = rt.x + 0.5 - px, dy = rt.y + 0.5 - py, dz = rt.z + 0.5 - pz;
            double d = dx * dx + dy * dy + dz * dz;
            if (d <= bestD) {
                bestD = d;
                best = new int[]{rt.x, rt.y, rt.z};
            }
        }
        return best;
    }

    /** Remove every customer NPC (plugin shutdown). */
    public void shutdown() {
        for (Map.Entry<String, Map<Long, Runtime>> e : worlds.entrySet()) {
            World world = Universe.get().getWorld(e.getKey());
            if (world == null) continue;
            List<Customer> all = new ArrayList<>();
            List<PlateDisplay> displays = new ArrayList<>();
            for (Runtime rt : e.getValue().values()) {
                all.addAll(rt.customers);
                displays.add(rt.display);
            }
            world.execute(() -> {
                Store<EntityStore> store = world.getEntityStore().getStore();
                for (Customer c : all) despawn(store, c);
                for (PlateDisplay d : displays) d.clear(store);
            });
        }
        worlds.clear();
    }
}
