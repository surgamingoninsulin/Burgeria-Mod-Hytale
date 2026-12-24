package dev.burgeria.counter;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import dev.burgeria.game.Burgerias;
import dev.burgeria.game.Staff;
import dev.burgeria.station.Blocks;
import dev.burgeria.station.DoorKeeper;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 0.8.5 staff at work. Every hired employee (game/Staff) of a Burgeria whose shop is open and who isn't off sick
 * walks in as an NPC (role Burgeria_Worker_<look>, tools/generate_assets.build_worker_roles) and works one job:
 *
 *   Register / Drive-through: stands behind the nearest Cash Register (else behind the Burger Counter), takes the
 *     front customer's order and charges it at once (the owner's BunBank balance; the customer is prepaid).
 *   Kitchen: makes the oldest order nobody is making (its time follows the layers and the employee's speed) and puts
 *     it on a free Pickup Counter (the customer collects it there as usual); with no Pickup Counter it is handed over.
 *
 * Energy runs down while they work (stamina: longer shifts). Tired, they finish their task and take a break: out
 * through the staff door (a door with Burgeria Staff Floor on one side and no Burgeria floor on the other; never
 * through the restrooms or the customer floors), gone for BREAK_MS, then back to work. Without such a door they
 * simply step out of sight for the break. World thread only.
 */
final class Workers {

    private static final HytaleLogger log = HytaleLogger.forEnclosingClass();
    /** A break: 15 in-game minutes, about 75 real seconds. */
    static final long BREAK_MS = 75_000;
    static final double REGISTER_RANGE = 12, DOOR_RANGE = 20;
    static final String REGISTER = "Burgeria_Cash_Register", STAFF_FLOOR = "Burgeria_Staff_Floor";

    static final class Worker {
        Staff.Employee emp;
        final String team, key;
        Ref<EntityStore> ref;
        /** work / toBreak / away / back */
        String state = "back";
        double energy = -1, busy, walkTime;
        Customer task;
        long backAt;
        double[] exit, target;
        boolean arrived;
        /** 0.8.5: the job spot as computed and its free version (Spots), so the search runs only when it moves. */
        double[] rawSpot, freeSpot;
        /** 0.8.5: the busy-hands loop (animation + dust puffs) while working. */
        final BusyHands hands = new BusyHands();
        /** 0.8.5: kitchen stations to walk between while cooking (a free floor spot beside each), rescanned now and then. */
        List<double[]> stations = List.of();
        long stationsAt;
        int stationIdx;
        double stationTime;
        /** 24-12-2026: a cook's order made visibly: the stations walked in turn (spot + what to face), where they are
         *  in it and how long each takes; then the spot at the Pickup Counter they carry the tray to. */
        List<double[]> route;
        int routeIdx;
        double perStation;
        double[] deliver;
        /** the tray carried in front of them on the way to the Pickup Counter */
        final dev.burgeria.station.ItemDisplay carry = new dev.burgeria.station.ItemDisplay();

        Worker(Staff.Employee emp, String team, String key) {
            this.emp = emp;
            this.team = team;
            this.key = key;
        }
    }

    private final CounterManager cm;
    private final Map<String, Worker> workers = new ConcurrentHashMap<>();
    /** worker key -> the counter ("world:x,y,z") they work at (the first open counter of their Burgeria that ticks). */
    private final Map<String, String> assigned = new ConcurrentHashMap<>();
    private final java.util.Set<String> warned = ConcurrentHashMap.newKeySet();

    Workers(CounterManager cm) {
        this.cm = cm;
    }

    private static double maxEnergy(Staff.Employee e) {
        return 150 + 90 * e.stamina();   // 4 to 10 real minutes of work between breaks
    }

    /** Where the employees stand now (DoorKeeper opens their doors too). */
    List<Vector3d> positions(Store<EntityStore> store) {
        List<Vector3d> out = new ArrayList<>();
        for (Worker w : workers.values()) {
            if (w.ref == null || !w.ref.isValid()) continue;
            TransformComponent tf = store.getComponent(w.ref, TransformComponent.getComponentType());
            if (tf != null) out.add(new Vector3d(tf.getPosition()));
        }
        return out;
    }

    void tick(World world, Store<EntityStore> store, CounterManager.Runtime rt, CounterBlock block, double dt) {
        Staff staff = Staff.get();
        if (staff == null || block.team == null) return;
        String ck = world.getName() + ":" + rt.x + "," + rt.y + "," + rt.z;
        Staff.TeamStaff t = staff.of(block.team);
        boolean working = block.open && !t.sick();
        java.util.Set<String> hired = new java.util.HashSet<>();
        int kitchenIndex = 0, registerIndex = 0;
        for (Staff.Employee e : t.hired) {
            String key = block.team + "/" + e.look;
            hired.add(key);
            String at = assigned.get(key);
            if (at == null) {
                if (!block.open) continue;   // they go to an open counter of their Burgeria
                assigned.put(key, ck);
            } else if (!at.equals(ck)) continue;
            Worker w = workers.computeIfAbsent(key, k -> new Worker(e, block.team, k));
            w.emp = e;
            if (!working) {
                despawn(store, w);
                w.state = "back";
                w.task = null;
                w.busy = 0;
                w.route = null;
                continue;
            }
            if (w.energy < 0) w.energy = maxEnergy(e);
            try {
                step(world, store, rt, block, w, dt, "Kitchen".equals(e.job) ? kitchenIndex++ : registerIndex++);
            } catch (RuntimeException ex) {
                log.atWarning().withCause(ex).log("Burgeria: employee %s at counter %s", e.name, ck);
            }
        }
        // let go (or the Burgeria changed): gone
        for (Iterator<Map.Entry<String, Worker>> it = workers.entrySet().iterator(); it.hasNext(); ) {
            Worker w = it.next().getValue();
            if (!w.team.equals(block.team) || hired.contains(w.key) || !ck.equals(assigned.get(w.key))) continue;
            despawn(store, w);
            if (w.task != null) w.task.staffClaimed = false;
            assigned.remove(w.key);
            it.remove();
        }
    }

    /** index: this employee's number among the cooks (kitchen) or among the register staff (their register). */
    private void step(World world, Store<EntityStore> store, CounterManager.Runtime rt, CounterBlock block, Worker w,
                      double dt, int kitchenIndex) {
        long now = System.currentTimeMillis();
        CounterManager.Lane lane = cm.laneOf(rt, block);
        if ("away".equals(w.state)) {
            if (now < w.backAt) return;
            w.state = "back";
            w.energy = maxEnergy(w.emp);
        }
        double[] spot = safeSpot(world, w, jobSpot(world, rt, lane, w.emp, kitchenIndex));
        if (w.ref == null || !w.ref.isValid()) {
            double[] from = w.exit != null ? w.exit : spot;
            if (!spawn(store, w, from, lane)) return;
        }
        if ("toBreak".equals(w.state)) {
            walk(store, w, w.exit, dt);
            if (w.arrived || w.walkTime > 25) {
                despawn(store, w);
                w.state = "away";
                w.backAt = now + BREAK_MS;
            }
            return;
        }
        // 0.8.5: a cook walks from station to station while making an order (it showed nothing before: they just stood)
        double[] goal = spot;
        boolean cook = "Kitchen".equals(w.emp.job);
        if (cook && "work".equals(w.state) && w.busy > 0 && w.task != null) {
            // 24-12-2026: the order is made visibly: station by station, then carried to the Pickup Counter
            if (w.route == null) startRoute(world, rt, w, spot, kitchenIndex);
            if (w.routeIdx < w.route.size()) goal = w.route.get(w.routeIdx);
            else goal = w.deliver != null ? w.deliver : spot;
        }
        walk(store, w, goal, dt);
        if (!"work".equals(w.state) || w.busy <= 0) hands(store, w, false, null, dt);
        if ("back".equals(w.state)) {
            if (!w.arrived && w.walkTime < 25) return;
            w.state = "work";
        }
        w.energy -= dt;
        if (w.busy > 0 && cook) {
            if (w.task == null || !w.task.ref.isValid()) {   // the customer left
                endRoute(store, w);
                w.task = null;
                return;
            }
            if (w.routeIdx < w.route.size()) {
                // at a station: hands busy, facing it, until this station's share of the order is done
                hands(store, w, w.arrived, new double[]{goal[3], goal[4]}, dt);
                if (w.arrived || w.walkTime > 12) {
                    w.stationTime += dt * (1 + 0.15 * w.emp.training);
                    if (w.stationTime >= w.perStation) {
                        w.routeIdx++;
                        w.stationTime = 0;
                        hands(store, w, false, null, dt);
                    }
                }
                return;
            }
            // done: carry the tray to the Pickup Counter and put it down there
            hands(store, w, false, null, dt);
            showCarry(store, w, goal);
            if (w.deliver == null || w.arrived || w.walkTime > 15) {
                endRoute(store, w);
                finish(world, store, rt, block, w);   // on the Pickup Counter (ding), or served straight away
            }
            return;
        }
        if (w.busy > 0) {
            if (w.task == null || !w.task.ref.isValid()) {   // the customer left
                w.busy = 0;
                w.task = null;
                return;
            }
            w.busy -= dt * (1 + 0.15 * w.emp.training);
            // 0.8.5: at work with their hands: face the station (cooks) or the register, the loop and its dust
            double[] face = goal.length >= 5 ? new double[]{goal[3], goal[4]} : registerFace(rt, kitchenIndex, w);
            hands(store, w, w.arrived, face, dt);
            if (w.busy <= 0) {
                hands(store, w, false, null, dt);
                finish(world, store, rt, block, w);
            }
            return;
        }
        if (w.energy <= 0) {
            w.exit = Spots.safe(world, staffDoorOutside(world, rt));
            w.state = w.exit != null ? "toBreak" : "away";
            if (w.exit == null) {
                despawn(store, w);
                w.backAt = now + BREAK_MS;
            }
            return;
        }
        // a new task
        boolean register = !"Kitchen".equals(w.emp.job);
        int myReg = rt.registers.isEmpty() ? -1 : kitchenIndex % rt.registers.size();
        if (register && myReg >= 0)   // 0.8.5: the customer at this employee's own register first
            for (Customer c : rt.customers)
                if (!c.staffClaimed && c.ref.isValid() && c.phase == Customer.Phase.WAITING_ORDER && c.reg == myReg) {
                    c.staffClaimed = true;
                    w.task = c;
                    w.busy = Math.max(1.5, 6.5 - w.emp.speed());
                    return;
                }
        for (Customer c : rt.customers) {
            if (c.staffClaimed || !c.ref.isValid()) continue;
            if (register && c.phase == Customer.Phase.WAITING_ORDER) {
                c.staffClaimed = true;
                w.task = c;
                w.busy = Math.max(1.5, 6.5 - w.emp.speed());
                return;
            }
            if (!register && c.phase == Customer.Phase.WAITING_FOOD && c.pickup == null && !c.staffMade) {
                c.staffClaimed = true;
                w.task = c;
                w.busy = Math.max(4, c.order.size() * Math.max(1.0, 5.5 - 0.7 * w.emp.speed()));
                return;
            }
        }
    }

    private void finish(World world, Store<EntityStore> store, CounterManager.Runtime rt, CounterBlock block, Worker w) {
        Customer c = w.task;
        w.task = null;
        w.busy = 0;
        if (c == null || !c.ref.isValid()) return;
        c.staffClaimed = false;
        Burgerias b = cm.burgeriasRef();
        Burgerias.Team team = b == null ? null : b.team(block.team);
        UUID owner = team == null ? null : team.owner();
        if (c.phase == Customer.Phase.WAITING_ORDER) {
            // took the order at the register and charged it straight away
            c.phase = Customer.Phase.WAITING_FOOD;
            long price = cm.orderPrice(block, c);
            if (owner != null && price > 0 && dev.burgeria.game.Bank.get() != null) {
                dev.burgeria.game.Bank.get().add(owner, price);
                c.prepaid = true;
                block.earned += price;
            }
            dev.burgeria.station.Sounds.at(store, CounterUseInteraction.KACHING, rt.x + 0.5, rt.y + 1, rt.z + 0.5, 1f);
            cm.changedAt(world, rt.x, rt.y, rt.z);
            return;
        }
        if (c.phase != Customer.Phase.WAITING_FOOD || c.pickup != null) return;
        c.staffMade = true;
        CounterManager.PlateSource plates = cm.plateSource();
        if (plates != null) {
            for (int[] p : plates.pickupsNear(world, rt.x, rt.y, rt.z, CounterManager.PICKUP_RANGE)) {
                if (plates.fillPickup(world, p[0], p[1], p[2], new ArrayList<>(c.order))) {
                    if (owner != null) cm.setPickupOwner(world, p, owner);
                    dev.burgeria.station.Sounds.at(store, dev.burgeria.station.Sounds.DING, p[0] + 0.5, p[1] + 1, p[2] + 0.5, 1f);
                    return;
                }
            }
            if (!plates.pickupsNear(world, rt.x, rt.y, rt.z, CounterManager.PICKUP_RANGE).isEmpty()) {
                c.staffMade = false;   // every Pickup Counter is full: try again in a moment
                return;
            }
        }
        cm.staffServe(world, store, rt, block, c, owner);
    }

    // ---- a cook's order, made visibly (24-12-2026) -------------------------------------------------------------

    /** The kitchen in order of making a burger: cook the patty, cut, build, fries, keep warm. */
    private static final String[] ROUTE = {"Burgeria_Grill_Pan", "Burgeria_Stove", "Burgeria_Cutting_Table",
            "Burgeria_Prep_Station", "Burgeria_Fryer", "Burgeria_Food_Warmer"};

    /** Plans the order: the nearest spot at each kind of station (grill or stove, not both), then the Pickup Counter. */
    private void startRoute(World world, CounterManager.Runtime rt, Worker w, double[] spot, int kitchenIndex) {
        long now = System.currentTimeMillis();
        if (now - w.stationsAt > 20_000 || w.stations.isEmpty()) {
            w.stationsAt = now;
            w.stations = stationSpots(world, rt);
        }
        List<double[]> route = new ArrayList<>();
        boolean cooked = false;
        for (int k = 0; k < ROUTE.length; k++) {
            if (k == 1 && cooked) continue;   // a grill pan already cooks the patty
            double[] best = null;
            double bd = Double.MAX_VALUE;
            for (double[] st : w.stations) {
                if ((int) st[5] != k) continue;
                double dx = st[0] - spot[0], dz = st[2] - spot[2], d = dx * dx + dz * dz + kitchenIndex * 0.01;
                if (d < bd) {
                    bd = d;
                    best = st;
                }
            }
            if (best != null) {
                route.add(best);
                if (k == 0) cooked = true;
            }
        }
        if (route.isEmpty())   // no stations near: make it at their spot, facing the counter
            route.add(new double[]{spot[0], spot[1], spot[2], rt.x + 0.5, rt.z + 0.5, -1});
        w.route = route;
        w.routeIdx = 0;
        w.stationTime = 0;
        w.perStation = Math.max(2.5, w.busy / route.size());
        w.deliver = pickupSpot(world, rt);
    }

    private static void endRoute(Store<EntityStore> store, Worker w) {
        hands(store, w, false, null, 0);
        w.carry.clear(store);
        w.route = null;
        w.routeIdx = 0;
        w.stationTime = 0;
        w.deliver = null;
        w.busy = 0;
    }

    /** The floor spot beside the nearest Pickup Counter, staff side first (spot + the counter to face); null: none. */
    private double[] pickupSpot(World world, CounterManager.Runtime rt) {
        CounterManager.PlateSource plates = cm.plateSource();
        if (plates == null) return null;
        List<int[]> ps = plates.pickupsNear(world, rt.x, rt.y, rt.z, CounterManager.PICKUP_RANGE);
        if (ps.isEmpty()) return null;
        int[] p = ps.get(0);
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        double[] any = null;
        for (int[] d : dirs) {
            int nx = p[0] + d[0], nz = p[2] + d[1];
            if (!Spots.standable(world, nx, p[1], nz)) continue;
            double[] at = {nx + 0.5, p[1], nz + 0.5, p[0] + 0.5, p[2] + 0.5};
            if (STAFF_FLOOR.equals(Blocks.idAt(world, nx, p[1] - 1, nz))) return at;
            if (any == null) any = at;
        }
        return any;
    }

    /** The finished order on a tray, held in front of them at belly height while they walk it over. */
    private static void showCarry(Store<EntityStore> store, Worker w, double[] goal) {
        if (w.ref == null || !w.ref.isValid()) return;
        TransformComponent tf = store.getComponent(w.ref, TransformComponent.getComponentType());
        if (tf == null) return;
        Vector3d p = tf.getPosition();
        float yaw = tf.getRotation().yaw();
        double fx = -Math.sin(yaw), fz = -Math.cos(yaw);   // Hytale heading: forward is (-sin, -cos)
        w.carry.sync(store, List.of(new dev.burgeria.station.ItemDisplay.Placed(CARRY_TRAY,
                p.x + fx * 0.5, p.y + 0.85, p.z + fz * 0.5, yaw, 1f)));
    }

    static final String CARRY_TRAY = "Burgeria_Tray_Burger_Menu";

    // ---- places ------------------------------------------------------------------------------------------------

    /** The job spot moved to a free place (behind the register is often inside the counter row: they suffocated). */
    private static double[] safeSpot(World world, Worker w, double[] raw) {
        boolean blocked = w.freeSpot != null && !Spots.standable(world, (int) Math.floor(w.freeSpot[0]),
                (int) Math.floor(w.freeSpot[1] + 0.01), (int) Math.floor(w.freeSpot[2]));   // built over since
        if (blocked || w.rawSpot == null || !java.util.Arrays.equals(w.rawSpot, raw)) {
            w.rawSpot = raw;
            w.freeSpot = Spots.safe(world, raw);
        }
        return w.freeSpot;
    }

    /** Where the employee works: behind the nearest Cash Register / the counter, or in the kitchen behind it. */
    private double[] jobSpot(World world, CounterManager.Runtime rt, CounterManager.Lane lane, Staff.Employee e, int kitchenIndex) {
        double bx = -lane.fx(), bz = -lane.fz();   // away from the customers
        if (!"Kitchen".equals(e.job)) {
            double side = "Drive-through".equals(e.job) ? 1.2 : 0;
            if (!rt.registers.isEmpty()) {   // 0.8.5: behind their own register (registers spread over the staff)
                int i = kitchenIndex % rt.registers.size();
                int[] reg = rt.registers.get(i);
                CounterManager.Lane q = rt.regLanes.get(i);
                return new double[]{reg[0] + 0.5 - q.fx() + q.wx() * side, rt.y, reg[2] + 0.5 - q.fz() + q.wz() * side};
            }
            return new double[]{rt.x + 0.5 + bx * 1.2 + lane.wx() * side, rt.y, rt.z + 0.5 + bz * 1.2 + lane.wz() * side};
        }
        double off = (kitchenIndex % 3 - 1) * 1.3;
        return new double[]{rt.x + 0.5 + bx * 2.6 + lane.wx() * off, rt.y, rt.z + 0.5 + bz * 2.6 + lane.wz() * off};
    }

    static final double KITCHEN_RANGE = 10, STATION_SECONDS = 4.5;
    private static final String[] STATIONS = {"Prep_Station", "Cutting_Table", "Burgeria_Stove", "Burgeria_Fryer",
            "Burgeria_Grill", "Burgeria_Food_Warmer", "Burgeria_Kitchen_Mixer"};

    /** A free floor spot (air for the body, something to stand on) beside every kitchen station near the counter. */
    private static List<double[]> stationSpots(World world, CounterManager.Runtime rt) {
        List<double[]> out = new ArrayList<>();
        int r = (int) KITCHEN_RANGE, y = rt.y;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++)
                for (int dy = -1; dy <= 2; dy++) {
                    int x = rt.x + dx, sy = rt.y + dy, z = rt.z + dz;
                    String id = Blocks.idAt(world, x, sy, z);
                    if (id == null || !id.startsWith("Burgeria_") || Blocks.isFiller(world, x, sy, z)) continue;
                    int kind = -1;
                    for (int k = 0; k < ROUTE.length && kind < 0; k++) if (id.contains(ROUTE[k])) kind = k;
                    boolean station = kind >= 0;
                    for (String k : STATIONS) station |= id.contains(k);
                    if (!station) continue;
                    for (int[] d : dirs) {
                        int nx = x + d[0], nz = z + d[1];
                        if (Blocks.idAt(world, nx, y, nz) == null && Blocks.idAt(world, nx, y + 1, nz) == null
                                && Blocks.idAt(world, nx, y - 1, nz) != null) {
                            out.add(new double[]{nx + 0.5, y, nz + 0.5, x + 0.5, z + 0.5, kind});   // spot + what to face + kind
                            break;
                        }
                    }
                }
        return out;
    }

    private static int[] nearest(World world, CounterManager.Runtime rt, String id, double range) {
        int r = (int) range;
        int[] best = null;
        double bd = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++)
                for (int dy = -1; dy <= 2; dy++) {
                    String at = Blocks.idAt(world, rt.x + dx, rt.y + dy, rt.z + dz);
                    if (at == null || !at.startsWith(id)) continue;
                    double d = dx * dx + dz * dz;
                    if (d < bd) {
                        bd = d;
                        best = new int[]{rt.x + dx, rt.y + dy, rt.z + dz};
                    }
                }
        return best;
    }

    /**
     * The point just outside the staff door: a door with Burgeria Staff Floor under one side and no Burgeria floor
     * under the other (so never the restroom or the customer floors), nearest to the counter. Null when none.
     */
    private static double[] staffDoorOutside(World world, CounterManager.Runtime rt) {
        int r = (int) DOOR_RANGE;
        double[] best = null;
        double bd = Double.MAX_VALUE;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int dx = -r; dx <= r; dx++)
            for (int dz = -r; dz <= r; dz++)
                for (int dy = -1; dy <= 2; dy++) {
                    int x = rt.x + dx, y = rt.y + dy, z = rt.z + dz;
                    BlockType t = Blocks.type(world, x, y, z);
                    if (t == null || !DoorKeeper.isDoor(t) || Blocks.isFiller(world, x, y, z)) continue;
                    for (int[] d : dirs) {
                        String in = Blocks.idAt(world, x - d[0], y - 1, z - d[1]);
                        String out = Blocks.idAt(world, x + d[0], y - 1, z + d[1]);
                        if (!STAFF_FLOOR.equals(in) || (out != null && out.startsWith("Burgeria_"))) continue;
                        double dd = dx * dx + dz * dz;
                        if (dd < bd) {
                            bd = dd;
                            best = new double[]{x + 0.5 + d[0] * 2.5, y, z + 0.5 + d[1] * 2.5};
                        }
                    }
                }
        return best;
    }

    // ---- the NPC -----------------------------------------------------------------------------------------------

    private boolean spawn(Store<EntityStore> store, Worker w, double[] at, CounterManager.Lane lane) {
        String role = "Burgeria_Worker_" + w.emp.look;
        if (!NPCPlugin.get().hasRoleName(role)) {
            if (warned.add(role)) log.atWarning().log("Burgeria: no NPC role %s for employee %s", role, w.emp.name);
            return false;
        }
        try {
            at = Spots.safe(store.getExternalData().getWorld(), at);   // 0.8.5: never spawn inside a block
            var spawned = NPCPlugin.get().spawnNPC(store, role, null, new Vector3d(at[0], at[1], at[2]),
                    new Rotation3f(0f, lane.yawToCounter(), 0f));
            if (spawned == null || spawned.first() == null) return false;
            w.ref = spawned.first();
            // never written to the world save: they walk in again after a restart
            store.putComponent(w.ref, EntityStore.REGISTRY.getNonSerializedComponentType(),
                    com.hypixel.hytale.component.NonSerialized.get());
            // 0.8.5: never hurt (they suffocated when stuck in a block); Spots keeps them out of blocks
            store.putComponent(w.ref, com.hypixel.hytale.server.core.modules.entity.component.Invulnerable.getComponentType(),
                    com.hypixel.hytale.server.core.modules.entity.component.Invulnerable.INSTANCE);
            w.target = null;
            return true;
        } catch (RuntimeException e) {
            log.atWarning().withCause(e).log("Burgeria: spawning employee %s failed", w.emp.name);
            return false;
        }
    }

    static final String DUST = "Burgeria_Dust_Puff";

    /** What a register employee faces while taking an order: their register (null: no register, keep facing). */
    private static double[] registerFace(CounterManager.Runtime rt, int index, Worker w) {
        if ("Kitchen".equals(w.emp.job) || rt.registers.isEmpty()) return null;
        int[] reg = rt.registers.get(index % rt.registers.size());
        return new double[]{reg[0] + 0.5, reg[2] + 0.5};
    }

    /**
     * 0.8.5 the busy-hands loop: on = play the looping "BusyHands" animation (only once they stand at their spot:
     * turning a walking NPC sends it in circles), turn to face, and puff dust between the palms on every beat.
     */
    private static void hands(Store<EntityStore> store, Worker w, boolean on, double[] face, double dt) {
        if (w.ref == null || !w.ref.isValid()) {
            w.hands.cancel();
            return;
        }
        if (!on) {
            if (w.hands.cancel()) {
                try {
                    com.hypixel.hytale.server.core.entity.AnimationUtils.stopAnimation(w.ref,
                            com.hypixel.hytale.protocol.AnimationSlot.Action, store);
                } catch (RuntimeException ignored) { }
            }
            return;
        }
        if (w.hands.start()) {
            try {
                com.hypixel.hytale.server.core.entity.AnimationUtils.playAnimation(w.ref,
                        com.hypixel.hytale.protocol.AnimationSlot.Action, "BusyHands", store);
            } catch (RuntimeException e) {
                log.atWarning().withCause(e).log("Burgeria: the BusyHands animation failed for %s", w.emp.name);
            }
        }
        TransformComponent tf = store.getComponent(w.ref, TransformComponent.getComponentType());
        if (tf == null) return;
        Vector3d p = tf.getPosition();
        double fx = 0, fz = 0;
        if (face != null) {
            fx = face[0] - p.x;
            fz = face[1] - p.z;
            double l = Math.sqrt(fx * fx + fz * fz);
            if (l > 1e-3) {
                fx /= l;
                fz /= l;
                float yaw = com.hypixel.hytale.server.core.modules.physics.util.PhysicsMath.headingFromDirection(fx, fz);
                if (Math.abs(tf.getRotation().yaw() - yaw) > 0.05f) tf.teleportRotation(new Rotation3f(0f, yaw, 0f));
            }
        }
        int beats = w.hands.update((float) dt);
        for (int i = 0; i < beats; i++) {
            try {
                com.hypixel.hytale.server.core.universe.world.ParticleUtil.spawnParticleEffect(DUST,
                        new Vector3d(p.x + fx * BusyHands.FORWARD, p.y + BusyHands.WAIST_Y, p.z + fz * BusyHands.FORWARD), store);
            } catch (RuntimeException ignored) {
                return;   // no particle system: the hands still move
            }
        }
    }

    private static void despawn(Store<EntityStore> store, Worker w) {
        w.hands.cancel();
        w.carry.clear(store);
        if (w.ref != null && w.ref.isValid()) store.removeEntity(w.ref, RemoveReason.REMOVE);
        w.ref = null;
    }

    private static void walk(Store<EntityStore> store, Worker w, double[] to, double dt) {
        if (w.ref == null || !w.ref.isValid() || to == null) return;
        if (w.target == null || w.target[0] != to[0] || w.target[1] != to[1] || w.target[2] != to[2]) {
            w.target = to.clone();
            w.walkTime = 0;
            NPCComponent npc = store.getComponent(w.ref, NPCComponent.getComponentType());
            if (npc != null) npc.setLeashPoint(new Vector3d(to[0], to[1], to[2]));
        }
        TransformComponent tf = store.getComponent(w.ref, TransformComponent.getComponentType());
        if (tf == null) return;
        Vector3d p = tf.getPosition();
        double dx = p.x - to[0], dz = p.z - to[2];
        w.arrived = dx * dx + dz * dz < 0.6 * 0.6 && Math.abs(p.y - to[1]) < 0.9;
        if (w.arrived) return;
        w.walkTime += dt;
        if (w.walkTime > 30) {   // stuck: there in one step
            tf.teleportPosition(new Vector3d(to[0], to[1], to[2]));
            w.walkTime = 0;
        }
    }
}
