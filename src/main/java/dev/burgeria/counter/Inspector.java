package dev.burgeria.counter;

import com.hypixel.hytale.component.NonSerialized;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Burgerias;
import dev.burgeria.station.Blocks;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 0.8.5 health inspector (Inspector Victor / Inspector Clara, tools/make_player_npcs.py INSPECTORS, roles
 * Burgeria_Visit_<look>). Comes to an open Burgeria when settings.inspectorBadReviews of its last 10 reviews are bad,
 * or now and then unannounced (settings.inspectorSurpriseChance per opening day); never twice within
 * settings.inspectorCooldownMinutes. Like the inspectors of other restaurant games, they look round the place and give
 * a hygiene grade:
 *
 *   walks in to the counter, then behind it into the kitchen, to the sink and to the toilets (when there are any),
 *   back to the counter, gives the grade and leaves.
 *
 * Score 100, minus: no Burgeria Sink (-25: nowhere to wash hands), no Toilet Stall (-20), no Bin (-15), under 6
 * Staff Floor tiles (-10: no proper kitchen floor), 5 per bad review of the last 10 (at most -30).
 * A (90+): +20 reputation. B (75+): +5. C (60+): -10 and a warning. F: -30 reputation and the fine
 * (settings.inspectorFine) from the owner's BunBank balance. The verdict is written in the Burgeria's reviews and told
 * to every team member on the server. World thread only.
 */
final class Inspector {

    private static final HytaleLogger log = HytaleLogger.forEnclosingClass();
    static final String[] LOOKS = {"Burgeria_Inspector_Male", "Burgeria_Inspector_Female"};
    static final String[] NAMES = {"Inspector Victor", "Inspector Clara"};
    static final int RANGE = 20;
    static final double LOOK_SECONDS = 4;

    private static final class Visit {
        final String team;
        final String counterKey;
        final String name;
        Ref<EntityStore> ref;
        final List<double[]> route = new ArrayList<>();
        int leg;
        double wait, walkTime;
        double[] target;
        boolean graded, leaving;
        double[] exit;

        Visit(String team, String counterKey, String name) {
            this.team = team;
            this.counterKey = counterKey;
            this.name = name;
        }
    }

    private final CounterManager cm;
    /** team -> the visit going on now. */
    private final Map<String, Visit> visits = new ConcurrentHashMap<>();
    /** team -> when the last visit started (ms), and the opening day the surprise roll was made for. */
    private final Map<String, Long> lastVisit = new ConcurrentHashMap<>();
    private final Map<String, Integer> rolledDay = new ConcurrentHashMap<>();
    private final java.util.Set<String> warned = ConcurrentHashMap.newKeySet();

    Inspector(CounterManager cm) {
        this.cm = cm;
    }

    /** Where the inspector stands now (doors open for them too). */
    List<Vector3d> positions(Store<EntityStore> store) {
        List<Vector3d> out = new ArrayList<>();
        for (Visit v : visits.values()) {
            if (v.ref == null || !v.ref.isValid()) continue;
            TransformComponent tf = store.getComponent(v.ref, TransformComponent.getComponentType());
            if (tf != null) out.add(new Vector3d(tf.getPosition()));
        }
        return out;
    }

    void tick(World world, Store<EntityStore> store, CounterManager.Runtime rt, CounterBlock block, double dt) {
        if (block.team == null) return;
        String ck = world.getName() + ":" + rt.x + "," + rt.y + "," + rt.z;
        Visit v = visits.get(block.team);
        if (v != null) {
            if (!v.counterKey.equals(ck)) return;
            try {
                step(world, store, rt, block, v, dt);
            } catch (RuntimeException e) {
                log.atWarning().withCause(e).log("Burgeria: health inspection at %s", ck);
                end(store, v);
            }
            return;
        }
        if (!block.open || !due(block)) return;
        start(world, store, rt, block, ck);
    }

    private boolean due(CounterBlock block) {
        BurgeriaData.Settings s = cm.dataRef().settings();
        long now = System.currentTimeMillis();
        Long last = lastVisit.get(block.team);
        if (last != null && now - last < s.inspectorCooldownMinutes * 60_000L) return false;
        Burgerias b = cm.burgeriasRef();
        Burgerias.Team t = b == null ? null : b.team(block.team);
        if (t == null) return false;
        int bad = 0, n = 0;
        for (Burgerias.Review r : t.reviews()) {   // newest first
            if (n++ >= 10) break;
            if ("health inspection".equals(r.servedBy())) break;   // only what came after the last inspection
            if (r.mood() == Burgerias.Mood.BAD) bad++;
        }
        if (bad >= s.inspectorBadReviews) return true;
        Integer rolled = rolledDay.put(block.team, block.day);
        return (rolled == null || rolled != block.day) && ThreadLocalRandom.current().nextDouble() < s.inspectorSurpriseChance;
    }

    private void start(World world, Store<EntityStore> store, CounterManager.Runtime rt, CounterBlock block, String ck) {
        int k = ThreadLocalRandom.current().nextInt(LOOKS.length);
        String role = "Burgeria_Visit_" + LOOKS[k];
        if (!NPCPlugin.get().hasRoleName(role)) {
            if (warned.add(role)) log.atWarning().log("Burgeria: no NPC role %s for the health inspector", role);
            return;
        }
        BurgeriaData.Settings s = cm.dataRef().settings();
        CounterManager.Lane lane = cm.laneOf(rt, block);
        double[] in = Spots.safe(world, lane.x(-s.spawnDistance), rt.y, lane.z(-s.spawnDistance));
        Visit v = new Visit(block.team, ck, NAMES[k]);
        try {
            var spawned = NPCPlugin.get().spawnNPC(store, role, null, new Vector3d(in[0], in[1], in[2]),
                    new Rotation3f(0f, lane.yawAlong(), 0f));
            if (spawned == null || spawned.first() == null) return;
            v.ref = spawned.first();
            store.putComponent(v.ref, EntityStore.REGISTRY.getNonSerializedComponentType(), NonSerialized.get());
            // 0.8.5: never hurt (they suffocated when stuck in a block); Spots keeps them out of blocks
            store.putComponent(v.ref, com.hypixel.hytale.server.core.modules.entity.component.Invulnerable.getComponentType(),
                    com.hypixel.hytale.server.core.modules.entity.component.Invulnerable.INSTANCE);
        } catch (RuntimeException e) {
            log.atWarning().withCause(e).log("Burgeria: spawning the health inspector failed");
            return;
        }
        v.exit = in;
        // the round: the counter (customer side, next to the queue), the kitchen behind it, the sink, the toilets, back
        double[] front = Spots.safe(world, lane.x(1.3), rt.y, lane.z(1.3));   // 0.8.5: never a spot inside a block
        v.route.add(front);
        v.route.add(Spots.safe(world, rt.x + 0.5 - lane.fx() * 2.5, rt.y, rt.z + 0.5 - lane.fz() * 2.5));
        int[] sink = nearest(world, rt, "Burgeria_Sink");
        if (sink != null) v.route.add(Spots.safe(world, beside(world, sink)));
        int[] toilet = nearest(world, rt, "Burgeria_Toilet_Stall");
        if (toilet != null) v.route.add(Spots.safe(world, beside(world, toilet)));
        v.route.add(front);
        visits.put(block.team, v);
        lastVisit.put(block.team, System.currentTimeMillis());
        tell(world, block.team, v.name + " from the health department just walked into your Burgeria for an inspection!");
        log.atInfo().log("Burgeria: health inspection of %s at %s (%s)", block.team, ck, v.name);
    }

    private void step(World world, Store<EntityStore> store, CounterManager.Runtime rt, CounterBlock block, Visit v, double dt) {
        if (v.ref == null || !v.ref.isValid()) {
            end(store, v);
            return;
        }
        if (v.leaving) {
            if (walk(store, v, v.exit, dt) || v.walkTime > 30) end(store, v);
            return;
        }
        double[] at = v.route.get(v.leg);
        if (!walk(store, v, at, dt) && v.walkTime < 30) return;
        v.wait += dt;
        if (v.wait < LOOK_SECONDS) return;
        v.wait = 0;
        v.leg++;
        if (v.leg < v.route.size()) return;
        if (!v.graded) {
            v.graded = true;
            grade(world, rt, block, v);
        }
        v.leaving = true;
    }

    private void grade(World world, CounterManager.Runtime rt, CounterBlock block, Visit v) {
        List<String> notes = new ArrayList<>();
        int score = 100;
        if (nearest(world, rt, "Burgeria_Sink") == null) { score -= 25; notes.add("no sink to wash hands"); }
        if (nearest(world, rt, "Burgeria_Toilet_Stall") == null) { score -= 20; notes.add("no toilets"); }
        if (nearest(world, rt, "Burgeria_Bin") == null) { score -= 15; notes.add("no bin"); }
        if (count(world, rt, "Burgeria_Staff_Floor", 6) < 6) { score -= 10; notes.add("no proper kitchen floor (Staff Floor)"); }
        Burgerias b = cm.burgeriasRef();
        Burgerias.Team t = b == null ? null : b.team(block.team);
        if (t != null) {
            int bad = 0, n = 0;
            for (Burgerias.Review r : t.reviews()) {
                if (n++ >= 10 || "health inspection".equals(r.servedBy())) break;
                if (r.mood() == Burgerias.Mood.BAD) bad++;
            }
            int minus = Math.min(30, bad * 5);
            if (minus > 0) { score -= minus; notes.add(bad + " bad review" + (bad == 1 ? "" : "s")); }
        }
        score = Math.max(0, score);
        String grade = score >= 90 ? "A" : score >= 75 ? "B" : score >= 60 ? "C" : "F";
        int rep = switch (grade) { case "A" -> 20; case "B" -> 5; case "C" -> -10; default -> -30; };
        block.reputation = Math.max(0, block.reputation + rep);
        String fined = "";
        if ("F".equals(grade) && t != null && dev.burgeria.game.Bank.get() != null) {
            var bank = dev.burgeria.game.Bank.get();
            long fine = cm.dataRef().settings().inspectorFine;
            long take = Math.min(fine, bank.balance(t.owner()));
            if (take > 0 && bank.add(t.owner(), -take)) fined = " Fined " + dev.burgeria.game.Coins.format(take) + " (BunBank).";
        }
        String why = notes.isEmpty() ? "Spotless. Clean kitchen, sink, toilets and bin." : "Found: " + String.join(", ", notes) + ".";
        String text = "Hygiene grade " + grade + " (" + score + "/100). " + why;
        Burgerias.Mood mood = "A".equals(grade) || "B".equals(grade) ? Burgerias.Mood.GOOD : "C".equals(grade) ? Burgerias.Mood.MEH : Burgerias.Mood.BAD;
        if (b != null) b.inspected(block.team, v.name, mood, text, score);
        cm.changedAt(world, rt.x, rt.y, rt.z);
        tell(world, block.team, v.name + ": " + text + " " + (rep >= 0 ? "+" : "") + rep + " reputation." + fined);
    }

    // ---- helpers -----------------------------------------------------------------------------------------------

    private void end(Store<EntityStore> store, Visit v) {
        if (v.ref != null && v.ref.isValid()) store.removeEntity(v.ref, RemoveReason.REMOVE);
        v.ref = null;
        visits.remove(v.team, v);
    }

    /** Tells every online member of the team (notification). */
    private void tell(World world, String team, String text) {
        Burgerias b = cm.burgeriasRef();
        Burgerias.Team t = b == null ? null : b.team(team);
        if (t == null) return;
        for (PlayerRef pr : world.getPlayerRefs()) {
            UUID id = pr.getUuid();
            if (!id.equals(t.owner()) && !t.members().contains(id)) continue;
            try {
                com.hypixel.hytale.server.core.util.NotificationUtil.sendNotification(pr.getPacketHandler(), Message.raw(text),
                        com.hypixel.hytale.protocol.packets.interface_.NotificationStyle.Warning);
            } catch (RuntimeException ignored) {
                pr.sendMessage(Message.raw(text));
            }
        }
    }

    private static int[] nearest(World world, CounterManager.Runtime rt, String prefix) {
        int[] best = null;
        double bd = Double.MAX_VALUE;
        for (int dx = -RANGE; dx <= RANGE; dx++)
            for (int dz = -RANGE; dz <= RANGE; dz++)
                for (int dy = -3; dy <= 4; dy++) {
                    String id = Blocks.idAt(world, rt.x + dx, rt.y + dy, rt.z + dz);
                    if (id == null || !id.startsWith(prefix)) continue;
                    double d = dx * dx + dz * dz + dy * dy;
                    if (d < bd) {
                        bd = d;
                        best = new int[]{rt.x + dx, rt.y + dy, rt.z + dz};
                    }
                }
        return best;
    }

    private static int count(World world, CounterManager.Runtime rt, String id, int enough) {
        int n = 0;
        for (int dx = -RANGE; dx <= RANGE; dx++)
            for (int dz = -RANGE; dz <= RANGE; dz++)
                for (int dy = -3; dy <= 2; dy++)
                    if (id.equals(Blocks.idAt(world, rt.x + dx, rt.y + dy, rt.z + dz)) && ++n >= enough) return n;
        return n;
    }

    /** A free spot next to a block (where the inspector stands to look at it). */
    private static double[] beside(World world, int[] p) {
        for (int[] o : new int[][]{{0, 1}, {1, 0}, {0, -1}, {-1, 0}}) {
            int x = p[0] + o[0], z = p[2] + o[1];
            if (Blocks.type(world, x, p[1], z) == null && Blocks.type(world, x, p[1] + 1, z) == null)
                return new double[]{x + 0.5, p[1], z + 0.5};
        }
        return new double[]{p[0] + 0.5, p[1], p[2] + 1.5};
    }

    /** Points the NPC at a spot; true once it stands there. A stuck inspector is helped along after 30 s. */
    private static boolean walk(Store<EntityStore> store, Visit v, double[] to, double dt) {
        if (v.target == null || v.target != to) {
            v.target = to;
            v.walkTime = 0;
            NPCComponent npc = store.getComponent(v.ref, NPCComponent.getComponentType());
            if (npc != null) npc.setLeashPoint(new Vector3d(to[0], to[1], to[2]));
        }
        TransformComponent tf = store.getComponent(v.ref, TransformComponent.getComponentType());
        if (tf == null) return false;
        Vector3d p = tf.getPosition();
        double dx = p.x - to[0], dz = p.z - to[2];
        if (dx * dx + dz * dz < 0.8 * 0.8 && Math.abs(p.y - to[1]) < 1.2) return true;
        v.walkTime += dt;
        if (v.walkTime > 30) {
            tf.teleportPosition(new Vector3d(to[0], to[1], to[2]));
            v.walkTime = 0;
            return true;
        }
        return false;
    }
}
