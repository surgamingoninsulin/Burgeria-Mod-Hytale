package dev.burgeria.station;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.counter.CounterManager;
import dev.burgeria.counter.SpatulaInteraction;
import dev.burgeria.counter.Stock;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Names;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The Burgeria work stations: Cutting Table (place an item, chop it with the Kitchen Knife), Campfire Grill
 * (cooks what lies on it while a campfire burns below) and Burger Prep Station (stack a burger, serve it with the
 * Spatula). Recipes come from stations.json. Everything happens through the block's "Use" (E) with whatever the
 * player holds; the items lying on a station are shown in the world.
 */
public final class StationManager implements CounterManager.PlateSource {

    public static final String KNIFE = "Burgeria_Knife";
    /** Kitchen tongs: take one layer off the prep station. */
    public static final String TONGS = "Burgeria_Tongs";
    /** Size of food lying on the board / prep station / counter, in the pan and in the pot. */
    public static final float ITEM_SCALE = 0.6f;

    enum Kind {
        CUTTING, GRILL, POT, PREP, FRYER, SIGN, ARM, BIN, WARMER, DEPOT, DEPLOYER,
        GRILL_HOOD, BASIN, MIXER, BURNER, TANK, SPOUT, EJECTOR, BOARD, ORDER_NO, BELL, ATM, PICKUP, TOILET, SINK, CUP_DISPENSER, SODA, SHAKE, KITCHEN_MIXER;

        static Kind of(String blockId) {
            if (blockId == null) return null;
            if (blockId.contains("Burgeria_Pickup_Counter")) return PICKUP;
            if (blockId.contains("Burgeria_Toilet_Stall")) return TOILET;
            if (blockId.contains("Burgeria_Sink")) return SINK;
            if (blockId.contains("Burgeria_Cup_Dispenser")) return CUP_DISPENSER;
            if (blockId.contains("Burgeria_Soda_Machine")) return SODA;
            if (blockId.contains("Burgeria_Milkshake_Machine")) return SHAKE;
            if (blockId.contains("Burgeria_Grill_Hood")) return GRILL_HOOD;
            if (blockId.contains("Burgeria_Sauce_Basin")) return BASIN;
            if (blockId.contains("Burgeria_Sauce_Mixer")) return MIXER;
            if (blockId.contains("Burgeria_Kitchen_Mixer")) return KITCHEN_MIXER;
            if (blockId.contains("Burgeria_Trork_Burner")) return BURNER;
            if (blockId.contains("Burgeria_Sauce_Tank")) return TANK;
            if (blockId.contains("Burgeria_Sauce_Spout")) return SPOUT;
            if (blockId.contains("Burgeria_Ejector")) return EJECTOR;
            if (blockId.contains("Burgeria_Order_Board")) return BOARD;
            if (blockId.contains("Burgeria_ATM")) return ATM;
            if (blockId.contains("Burgeria_Order_Number")) return ORDER_NO;
            if (blockId.contains("Burgeria_Desk_Bell")) return BELL;
            if (blockId.contains("Burgeria_Deployer")) return DEPLOYER;
            if (blockId.contains("Burgeria_Depot")) return DEPOT;
            if (blockId.contains("Fryer")) return FRYER;
            if (blockId.contains("Burgeria_Sign")) return SIGN;
            if (blockId.contains("Mechanical_Arm")) return ARM;
            if (blockId.contains("Burgeria_Bin")) return BIN;
            if (blockId.contains("Food_Warmer")) return WARMER;
            if (blockId.contains("Cutting_Table")) return CUTTING;
            if (blockId.contains("Grill_Pan") || blockId.contains("Campfire_Grill")) return GRILL;
            if (blockId.contains("Cooking_Pot")) return POT;
            if (blockId.contains("Prep_Station")) return PREP;
            return null;
        }
    }

    static final class Runtime {
        final int x, y, z;
        Kind kind;
        /** Toilet Stall: the entity sitting on it (the door is shut while it does), or null. */
        Ref<EntityStore> sitter;
        /** 0.8.4 toilet: when they sat down and how far the sequence got (squeak, fart, plop, flush); sink: tap runs until. */
        long sitSince, tapUntil;
        int toiletStep;
        /** The block's id when last looked (the sign has three: standing, _Hanging, _Wall). */
        String blockId;
        RotationTuple rotation;
        long lastTick, nextSound;
        boolean lit;
        /** The pot is cooking a recipe right now (heat + a valid recipe): shows the soup and the spoon. */
        boolean cooking;
        /** When the kitchen timer ticks next, and whether that one is the lower 'tock'. */
        long nextTimerTick;
        boolean tock;
        /** Kitchen timer stage: 0 off, 1 cooking, 2 done (counting to well done), 3 well done (counting to burnt);
         *  timerFrac = how far through that stage (0..1). The ticks get faster and higher as it runs out. */
        int timerStage;
        double timerFrac;
        String loggedFire;
        /** Deep Fryer baskets: 0 = up out of the oil, 1 = down in it. Moves slowly toward where they should be. */
        double basket;
        boolean frying;
        /** Food just got done (a ding), or just overcooked / burnt (a hiss): sounds the tick plays once. */
        boolean ding;
        /** The warning to play once: Sounds.OVERCOOKED or Sounds.BURNT (null = none). */
        String alarm;
        long lastBasket;
        /** Burgeria Sign: what it shows, checked about once a second. */
        boolean signOpen;
        /** Which of the Bin's two swing states it is in (they alternate so each throw replays the swing). */
        long nextSignCheck;
        /** When the Food Warmer's filled pans puff steam next. */
        long nextSteam;
        /** Mechanical Arm: next time it may move an item, and the move it is showing: the item carried, from when,
         *  how long, the boom's yaw at rest, at the pickup and at the drop. */
        long nextArm;
        String armCarry;
        long armSwingStart, armSwingMs = 700;
        /** Deployer: how far down its hand pushes this time (model units, finger tips; below 0 = the block under it). */
        double deployTo = -20;
        float armRest = Float.NaN, armFrom, armTo;
        /** Sauce Mixer: the whisk's turn (radians), whether it stirs now, when it last turned. */
        float spin;
        boolean spinning;
        long lastSpin;
        /** Burger Ejector: the burger flying (its layers), where to, since when. */
        List<String> ejectLayers;
        int[] ejectTarget;
        long ejectStart;
        /** Depot under an Orbitech Mechanical Press: when the stamp comes down (0 = not pressing) and on what. */
        long pressAt;
        String pressItem;
        /** What lies in the Depot's slots (item, count), read every station tick for its display. */
        List<ItemStack> slotView = List.of();
        /** Order Board / Order Number: what they show, checked about once a second. */
        List<String> boardLines = List.of();
        /** Order Board: the open orders, which board of a joined row this is (0 = leftmost) and its piece state. */
        List<CounterManager.OpenOrder> boardOrders = List.of();
        int boardIndex;
        String boardState;
        final ItemDisplay display = new ItemDisplay();

        Runtime(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private final BurgeriaData data;
    private final HytaleLogger log;
    private CounterManager counters;
    private ComponentType<ChunkStore, StationBlock> type;
    private final Map<String, Map<Long, Runtime>> worlds = new ConcurrentHashMap<>();
    private final Map<String, AtomicBoolean> queued = new ConcurrentHashMap<>();

    public StationManager(BurgeriaData data, HytaleLogger log) {
        this.data = data;
        this.log = log;
    }

    public void setType(ComponentType<ChunkStore, StationBlock> type) { this.type = type; }

    public void setCounters(CounterManager counters) { this.counters = counters; }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | ((long) y & 0xFFF);
    }

    private Runtime runtime(World world, int x, int y, int z) {
        return worlds.computeIfAbsent(world.getName(), w -> new ConcurrentHashMap<>())
                .computeIfAbsent(key(x, y, z), k -> new Runtime(x, y, z));
    }

    /** From StationTrackerSystem: a loaded station block exists here. */
    void report(World world, int x, int y, int z) {
        runtime(world, x, y, z);
    }

    private StationBlock block(World world, int x, int y, int z) {
        return BlockModule.getComponent(type, world, x, y, z);
    }

    private static void markDirty(World world, int x, int y, int z) {
        BlockModule.BlockStateInfo info = BlockModule.getComponent(BlockModule.BlockStateInfo.getComponentType(), world, x, y, z);
        if (info != null) info.markNeedsSaving();
    }

    private Kind kind(World world, Runtime rt) {
        if (rt.kind == null) {
            rt.blockId = Blocks.idAt(world, rt.x, rt.y, rt.z);
            rt.kind = Kind.of(rt.blockId);
            rt.rotation = Blocks.rotationAt(world, rt.x, rt.y, rt.z);
        }
        return rt.kind;
    }

    // ---------------------------------------------------------------------------------
    // Use (E) on a station, world thread
    // ---------------------------------------------------------------------------------

    /** Handles Use with the held item (null = empty hand). Returns the message for the player, or null for none. */
    public String use(World world, int x, int y, int z, String held, int heldCount, PlayerRef player, Ref<EntityStore> entity,
                      ComponentAccessor<EntityStore> accessor, Vector3d playerPos) {
        StationBlock b = block(world, x, y, z);
        // the Bin keeps no data, so it still works if a swing-state change ever drops its station component
        if (b == null && !String.valueOf(Blocks.idAt(world, x, y, z)).contains("Burgeria_Bin")) return null;
        Runtime rt = runtime(world, x, y, z);
        Kind kind = kind(world, rt);
        if (kind == null) return "This station is not set up right (unknown block).";
        sound = null;
        soundPitch = 1f;
        if (Carry.carrying(player.getUuid()) && kind != Kind.PICKUP && kind != Kind.BIN) return tell(player, Carry.BUSY);
        String msg = switch (kind) {
            case CUTTING -> useCutting(b, held, heldCount, entity, accessor);
            case GRILL -> useGrill(world, rt, b, held, heldCount, entity, accessor);
            case POT -> usePot(world, rt, b, held, entity, accessor);
            case KITCHEN_MIXER -> useKitchenMixer(world, rt, b, held, entity, accessor);
            case PREP -> usePrep(world, x, y, z, b, held, player, entity, accessor, playerPos);
            case FRYER -> useFryer(b, held, heldCount, entity, accessor);
            case ARM -> useArm(world, x, y, z, b, held, entity, accessor);
            case BIN -> { carrier = player; String m = useBin(world, rt, held, heldCount, entity, accessor); carrier = null; yield m; }
            case WARMER -> tell(player, useWarmer(world, rt, b, held, heldCount, entity, accessor));
            case DEPOT -> tell(player, useDepot(world, x, y, z, b, held, heldCount, entity, accessor));
            case DEPLOYER -> tell(player, useDeployer(world, x, y, z, b, held, heldCount, entity, accessor));
            case GRILL_HOOD -> tell(player, useGrillHood(world, x, y, z));
            case BASIN -> tell(player, useBasin(world, rt, b, held, entity, accessor));
            case MIXER -> tell(player, useMixer(world, x, y, z));
            case BURNER -> tell(player, useBurner(world, rt, b, held, heldCount, entity, accessor));
            case TANK -> tell(player, useTank(world, x, y, z, b, held, heldCount, entity, accessor));
            case SPOUT -> tell(player, useSpout(world, x, y, z));
            case EJECTOR -> tell(player, useEjector(world, x, y, z, b, held, heldCount, entity, accessor));
            case BOARD, ORDER_NO -> tell(player, useBoard(world, x, y, z));
            case BELL -> tell(player, ringBell(world, x, y, z));
            case ATM -> null;   // the ATM has its own Use (AtmUseInteraction)
            case PICKUP -> tell(player, usePickup(world, x, y, z, b, player));
            case TOILET -> useToilet(world, rt, entity, accessor);
            case SINK -> {
                rt.tapUntil = System.currentTimeMillis() + 2500;
                sound(Sounds.SINK_TAP, 0.95f + (float) Math.random() * 0.1f);
                yield null;
            }
            case CUP_DISPENSER -> tell(player, useCupDispenser(rt, entity, accessor));
            case SODA -> tell(player, useSoda(rt, held, entity, accessor));
            case SHAKE -> tell(player, useShake(b, held, entity, accessor));
            case SIGN -> shopOpenNear(world, x, y, z) ? "The Burgeria is OPEN."
                    : "CLOSED: no open counter within " + (int) SIGN_RANGE + " blocks. Open the shop from the counter screen.";
        };
        if (sound != null) Sounds.at(accessor, sound, x + 0.5, y + (kind == Kind.GRILL ? 0.2 : kind == Kind.POT ? 0.6 : kind == Kind.FRYER ? 0.9 : 1.0), z + 0.5, soundPitch);
        markDirty(world, x, y, z);
        log.atInfo().log("Burgeria: %s used %s at %d %d %d holding %s -> %s", player.getUsername(), kind, x, y, z, held, msg);
        return msg;
    }

    /** The sound the current Use makes (played at the station afterwards), or null. */
    private String sound;
    /** The player using the Bin right now (it throws their carried order away first). */
    private PlayerRef carrier;
    private float soundPitch = 1f;

    private void sound(String id, float pitch) {
        sound = id;
        soundPitch = pitch;
    }

    /**
     * The Cutting Board holds ONE kind of food: Use with it puts the whole stack in your hand on the board (up to
     * boardMaxStack), more of the same tops it up. The knife chops the whole pile at once; an empty hand takes it back.
     */
    // ---- 0.8.4 drinks ----
    static final String CUP = "Burgeria_Cup", MILKSHAKE = "Burgeria_Milkshake";
    private static final double SHAKE_SECONDS = 6;

    private String useCupDispenser(Runtime rt, Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        long now = System.currentTimeMillis();
        if (now < rt.tapUntil) return null;   // one cup per push
        rt.tapUntil = now + 600;
        Player.giveItem(new ItemStack(CUP, 1), entity, accessor);
        sound(Sounds.CUP_DROP, 1.1f);
        return "Took a Burgeria Cup.";
    }

    /** 0.8.5 the Soda Machine's four taps, left to right on the model (tools/make_food_models.py SODA_DRINKS). */
    static final String[] SODA_FLAVOURS = {"Bunola", "Lemon_Zing", "Orange_Blaze", "Berry_Bash"};
    /** The taps' centres in model units (x; all at y 15, z 6.5 on the front). */
    private static final double[] SODA_TAP_X = {-7.75, -2.5, 2.75, 8.0};

    /**
     * 0.8.5: the tap (0..3) the player looks at on this Soda Machine, or -1: where their view ray hits the machine,
     * matched to the nearest tap (the block's rotation turns the taps with it). No more Flavour Sticks.
     */
    int sodaTap(Runtime rt, Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        Vector3d hit;
        try {
            hit = com.hypixel.hytale.server.core.util.TargetUtil.getTargetLocation(entity, 6, accessor);
        } catch (RuntimeException e) {
            return -1;
        }
        if (hit == null || hit.x < rt.x - 0.05 || hit.x > rt.x + 1.05 || hit.z < rt.z - 0.05 || hit.z > rt.z + 1.05
                || hit.y < rt.y - 0.05 || hit.y > rt.y + 1.05) return -1;
        int best = -1;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < SODA_TAP_X.length; i++) {
            ItemDisplay.Placed p = place(rt, "", SODA_TAP_X[i], 15, 6.5, 1f);
            double dx = p.x() - hit.x, dz = p.z() - hit.z;
            double d = dx * dx + dz * dz;
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    /** The Soda Machine: an empty cup at the tap you look at pours that drink. */
    private String useSoda(Runtime rt, String held, Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        int tap = sodaTap(rt, entity, accessor);
        if (tap < 0) return "Look at one of the four taps (Bunola, Lemon Zing, Orange Blaze, Berry Bash), then Use (E) with an empty Burgeria Cup.";
        String drink = "Burgeria_Soda_" + SODA_FLAVOURS[tap];
        if (CUP.equals(held)) {
            if (!Stock.take(entity, accessor, CUP)) return null;
            Player.giveItem(new ItemStack(drink, 1), entity, accessor);
            sound(Sounds.SODA_POUR, 1.35f);
            return "Poured a " + SODA_FLAVOURS[tap].replace('_', ' ') + ".";
        }
        return SODA_FLAVOURS[tap].replace('_', ' ') + " tap: Use (E) with an empty Burgeria Cup (from a Cup Dispenser).";
    }

    /** 0.8.5: the drink name HUD (bottom right) for players looking at a Soda Machine tap; checked a few times a second. */
    private final Map<java.util.UUID, String> drinkShown = new ConcurrentHashMap<>();
    private long drinkChecked;

    private void drinkHuds(World world, Store<EntityStore> store, Map<Long, Runtime> stations, long now) {
        if (now - drinkChecked < 250) return;
        drinkChecked = now;
        for (com.hypixel.hytale.server.core.universe.PlayerRef p : world.getPlayerRefs()) {
            Ref<EntityStore> ref = p.getReference();
            if (ref == null || !ref.isValid()) continue;
            String name = null;
            try {
                com.hypixel.hytale.server.core.modules.entity.component.TransformComponent tf =
                        store.getComponent(ref, com.hypixel.hytale.server.core.modules.entity.component.TransformComponent.getComponentType());
                if (tf != null) {
                    Vector3d pos = tf.getPosition();
                    for (Runtime rt : stations.values()) {
                        if (Math.abs(rt.x + 0.5 - pos.x) > 6 || Math.abs(rt.z + 0.5 - pos.z) > 6 || Math.abs(rt.y - pos.y) > 4) continue;
                        if (kind(world, rt) != Kind.SODA) continue;
                        int tap = sodaTap(rt, ref, store);
                        if (tap >= 0) { name = SODA_FLAVOURS[tap].replace('_', ' '); break; }
                    }
                }
                if (java.util.Objects.equals(name, drinkShown.get(p.getUuid()))) continue;
                Player player = store.getComponent(ref, Player.getComponentType());
                if (player == null) continue;
                var huds = player.getHudManager();
                if (name == null) {
                    huds.removeCustomHud(p, dev.burgeria.ui.DrinkHud.KEY);
                    drinkShown.remove(p.getUuid());
                } else {
                    if (huds.getCustomHud(dev.burgeria.ui.DrinkHud.KEY) instanceof dev.burgeria.ui.DrinkHud hud) hud.show(name);
                    else huds.addCustomHud(p, new dev.burgeria.ui.DrinkHud(p, name));
                    drinkShown.put(p.getUuid(), name);
                }
            } catch (RuntimeException e) {
                drinkShown.put(p.getUuid(), name == null ? "" : name);
            }
        }
    }

    /** The Milkshake Machine: one cup at a time; items[0] = the shake, progress[0] = when it started (epoch seconds). */
    private String useShake(StationBlock b, String held, Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        double now = System.currentTimeMillis() / 1000.0;
        if (!b.items.isEmpty()) {
            double left = SHAKE_SECONDS - (now - b.progress(0));
            if (left > 0) return "Mixing... ready in " + (int) Math.ceil(left) + "s.";
            b.items.clear();
            b.progress.clear();
            Player.giveItem(new ItemStack(MILKSHAKE, 1), entity, accessor);
            sound(Sounds.CUP_DROP, 0.9f);
            return "Your Burgeria Milkshake is ready!";
        }
        if (CUP.equals(held)) {
            if (!Stock.take(entity, accessor, CUP)) return null;
            b.add(MILKSHAKE);
            b.setProgress(0, now);
            sound(Sounds.SHAKE_MIX, 1.0f);
            return "Mixing a milkshake - ready in " + (int) SHAKE_SECONDS + "s. Use (E) again to take it.";
        }
        return "Use (E) it with an empty Burgeria Cup (from a Cup Dispenser) to mix a milkshake.";
    }

    private String useCutting(StationBlock b, String held, int heldCount, Ref<EntityStore> entity,
                              ComponentAccessor<EntityStore> accessor) {
        BurgeriaData.Stations st = data.stations();
        String onBoard = b.items.isEmpty() ? null : b.items.get(0);
        if (KNIFE.equals(held)) {
            if (onBoard == null) return "Put something on the board first: Use (E) while holding bread, raw meat, fish, vegetables, cheese or fruit.";
            BurgeriaData.Cut cut = st.cutting.get(onBoard);
            if (cut == null) return Names.plain(onBoard) + " can't be cut. Use (E) with an empty hand to take it back.";
            int chops = (int) b.progress(0) + 1;
            sound(Sounds.KNIFE, 0.9f + (float) Math.random() * 0.2f);
            if (chops < st.chops) {
                b.setProgress(0, chops);
                return "Chop! (" + chops + "/" + st.chops + ")";
            }
            int n = b.items.size();
            b.clear();
            StringBuilder got = new StringBuilder();
            for (Map.Entry<String, Integer> o : cut.output()) {
                int count = o.getValue() * n;
                Player.giveItem(new ItemStack(o.getKey(), count), entity, accessor);
                if (got.length() > 0) got.append(", ");
                got.append(count).append("x ").append(Names.plain(o.getKey()));
            }
            return "Chopped! You got " + got + ".";
        }
        if (held != null && st.cutting.containsKey(held)) {
            if (onBoard != null && !onBoard.equals(held))
                return "The board holds " + Names.plain(onBoard) + ". Chop it, or take it back with an empty hand.";
            int room = st.boardMaxStack - b.items.size();
            if (room <= 0) return "The board is full.";
            int got = Stock.take(entity, accessor, held, Math.max(1, Math.min(room, heldCount)));
            if (got <= 0) return null;
            double chops = b.progress(0);
            for (int i = 0; i < got; i++) b.items.add(held);
            b.progress.clear();
            b.setProgress(0, onBoard == null ? 0 : chops);
            sound(Sounds.PLACE, 1.2f);
            return b.items.size() + "x " + Names.plain(held) + " on the board. Now Use (E) it with a Kitchen Knife " + st.chops + " times.";
        }
        if (onBoard != null) {
            int n = b.items.size();
            b.clear();
            Player.giveItem(new ItemStack(onBoard, n), entity, accessor);
            return "Took " + n + "x " + Names.plain(onBoard) + " back.";
        }
        if (held != null) return Names.plain(held) + " can't be cut. Try bread, raw beef / pork / wild meat / chicken / fish, vegetables, cheese or fruit.";
        return "Use (E) with something to cut (bread, meat, vegetables, cheese, fruit), then with a Kitchen Knife.";
    }

    /**
     * The Grill Pan holds ONE kind of food: Use with it puts the whole stack in your hand in the pan (up to
     * panMaxStack), more of the same tops it up. It all cooks together; an empty hand takes the whole batch off.
     */
    private String useGrill(World world, Runtime rt, StationBlock b, String held, int heldCount, Ref<EntityStore> entity,
                            ComponentAccessor<EntityStore> accessor) {
        BurgeriaData.Stations st = data.stations();
        String inPan = b.items.isEmpty() ? null : b.items.get(0);
        if (held != null && st.grill.containsKey(held)) {
            if (inPan != null && !inPan.equals(held))
                return "The pan holds " + Names.plain(inPan) + ". Take it off with an empty hand first.";
            int room = st.panMaxStack - b.items.size();
            if (room <= 0) return "The pan is full.";
            int got = Stock.take(entity, accessor, held, Math.max(1, Math.min(room, heldCount)));
            if (got <= 0) return null;
            double t = b.progress(0);
            for (int i = 0; i < got; i++) b.items.add(held);
            b.progress.clear();
            b.setProgress(0, inPan == null ? 0 : t);
            sound(Sounds.ADD_FOOD, 1f);
            boolean lit = heatBelow(world, rt);
            BurgeriaData.Grill g = st.grill.get(held);
            return b.items.size() + "x " + Names.plain(held) + " in the pan" + (lit ? " - ready in " + (int) g.seconds() + "s."
                    : ", but there is no heat. Put the Grill Pan on a Kitchen Stove (or a burning Campfire).");
        }
        if (inPan != null) {
            int n = b.items.size();
            b.clear();
            Player.giveItem(new ItemStack(inPan, n), entity, accessor);
            return "Took " + n + "x " + Names.plain(inPan) + " off the grill" + (st.grill.containsKey(inPan) ? " (not cooked yet)." : ".");
        }
        if (held != null) return Names.plain(held) + " can't be grilled. Try raw patties, fillets, eggs, onion rings or aubergine slices"
                + (data.stations().fryer.containsKey(held) ? " (fry this one in a Deep Fryer)." : ".");
        return "Put the pan on a Kitchen Stove, then Use (E) with raw patties, fillets, eggs, onion rings or aubergine slices.";
    }

    /**
     * The Deep Fryer works like the Grill Pan (one kind of food, the whole stack in your hand, an empty hand takes the
     * batch out) but heats itself: the baskets go down into the oil while it fries and come up when it is done.
     */
    private String useFryer(StationBlock b, String held, int heldCount, Ref<EntityStore> entity,
                            ComponentAccessor<EntityStore> accessor) {
        BurgeriaData.Stations st = data.stations();
        String inside = b.items.isEmpty() ? null : b.items.get(0);
        if (held != null && st.fryer.containsKey(held)) {
            if (inside != null && !inside.equals(held))
                return "The baskets hold " + Names.plain(inside) + ". Take it out with an empty hand first.";
            int room = st.panMaxStack - b.items.size();
            if (room <= 0) return "The baskets are full.";
            int got = Stock.take(entity, accessor, held, Math.max(1, Math.min(room, heldCount)));
            if (got <= 0) return null;
            double t = b.progress(0);
            for (int i = 0; i < got; i++) b.items.add(held);
            b.progress.clear();
            b.setProgress(0, inside == null ? 0 : t);
            sound(Sounds.SIZZLE, 1.1f);
            return b.items.size() + "x " + Names.plain(held) + " in the fryer - ready in " + (int) st.fryer.get(held).seconds() + "s.";
        }
        if (inside != null) {
            int n = b.items.size();
            b.clear();
            Player.giveItem(new ItemStack(inside, n), entity, accessor);
            return "Took " + n + "x " + Names.plain(inside) + " out of the fryer" + (st.fryer.containsKey(inside) ? " (not fried yet)."
                    : inside.equals(st.burnt) ? ". Throw it in a Bin." : ".");
        }
        StringBuilder what = new StringBuilder();
        for (String in : st.fryer.keySet()) what.append(what.length() > 0 ? ", " : "").append(Names.plain(in));
        if (held != null) return Names.plain(held) + " can't be fried. Try: " + what + ".";
        return "Use (E) with something to fry: " + what + ".";
    }

    private String usePot(World world, Runtime rt, StationBlock b, String held, Ref<EntityStore> entity,
                          ComponentAccessor<EntityStore> accessor) {
        BurgeriaData.Stations st = data.stations();
        boolean done = !b.items.isEmpty() && st.potOutput(b.items.get(0));
        if (done) {
            String soup = b.items.get(0);
            String container = st.containerFor(soup);
            if (container != null && !container.isEmpty()) {
                if (!container.equals(held)) return Names.plain(soup) + " is ready (" + b.items.size() + " left). Use (E) with a "
                        + Names.plain(container) + " to fill it.";
                if (!Stock.take(entity, accessor, container)) return null;
            }
            b.remove(b.items.size() - 1);
            Player.giveItem(new ItemStack(soup, 1), entity, accessor);
            return "Took " + Names.plain(soup) + (b.items.isEmpty() ? ". The pot is empty." : " (" + b.items.size() + " left).");
        }
        if (held != null && st.potIngredient(held)) {
            if (b.items.size() >= st.potSlots) return "The pot is full.";
            if (!Stock.take(entity, accessor, held)) return null;
            b.add(held);
            sound(Sounds.ADD_FOOD, 0.8f);
            for (int i = 0; i < b.progress.size(); i++) b.setProgress(i, 0);
            BurgeriaData.Pot r = st.potRecipe(b.items);
            String heat = heatBelow(world, rt) ? "" : " (no heat: put the pot on a Kitchen Stove)";
            return r != null ? Names.plain(held) + " added - this makes " + Names.plain(r.output()) + " in " + (int) r.seconds() + "s." + heat
                    : Names.plain(held) + " added (" + b.items.size() + " in the pot)." + heat;
        }
        if (!b.items.isEmpty()) {
            String item = b.remove(b.items.size() - 1);
            Player.giveItem(new ItemStack(item, 1), entity, accessor);
            return "Took " + Names.plain(item) + " back out of the pot.";
        }
        if (held != null) return Names.plain(held) + " doesn't go in a soup.";
        StringBuilder sb = new StringBuilder("Soups: ");
        for (BurgeriaData.Pot p : st.pot) {
            sb.append(Names.plain(p.output())).append(" (");
            for (int i = 0; i < p.input().size(); i++) sb.append(i > 0 ? " + " : "").append(Names.plain(p.input().get(i).get(0)));
            sb.append(")  ");
        }
        return sb.toString().trim();
    }

    /**
     * 0.8.5 Kitchen Mixer: like the Cooking Pot, without heat. Use with an ingredient puts it in the bowl; once the
     * bowl holds a whole recipe (stations.json "mixer": sauces, butter, ...) it mixes for that many seconds; then Use
     * takes the result out (with its container, when the recipe names one). Empty hand takes the last thing back out.
     */
    private String useKitchenMixer(World world, Runtime rt, StationBlock b, String held, Ref<EntityStore> entity,
                                   ComponentAccessor<EntityStore> accessor) {
        BurgeriaData.Stations st = data.stations();
        if (!b.items.isEmpty() && st.mixerOutput(b.items.get(0))) {
            String made = b.items.get(0);
            String container = null;
            for (BurgeriaData.Pot p : st.mixer) if (p.output().equals(made)) container = p.container();
            if (container != null && !container.isEmpty()) {
                if (!container.equals(held)) return Names.plain(made) + " is ready (" + b.items.size() + " left). Use (E) with a "
                        + Names.plain(container) + " to fill it.";
                if (!Stock.take(entity, accessor, container)) return null;
            }
            b.remove(b.items.size() - 1);
            Player.giveItem(new ItemStack(made, 1), entity, accessor);
            return "Took " + Names.plain(made) + (b.items.isEmpty() ? ". The mixer is empty." : " (" + b.items.size() + " left).");
        }
        if (held != null && st.mixerIngredient(held)) {
            if (b.items.size() >= st.potSlots) return "The mixer bowl is full.";
            if (!Stock.take(entity, accessor, held)) return null;
            b.add(held);
            sound(Sounds.ADD_FOOD, 0.8f);
            b.setProgress(0, 0);
            BurgeriaData.Pot r = st.mixerRecipe(b.items);
            return r != null ? Names.plain(held) + " added - mixing " + Names.plain(r.output()) + " (" + (int) r.seconds() + "s)."
                    : Names.plain(held) + " added (" + b.items.size() + " in the bowl).";
        }
        if (!b.items.isEmpty()) {
            String item = b.remove(b.items.size() - 1);
            Player.giveItem(new ItemStack(item, 1), entity, accessor);
            return "Took " + Names.plain(item) + " back out of the mixer.";
        }
        if (held != null) return Names.plain(held) + " doesn't go in the mixer.";
        StringBuilder sb = new StringBuilder("Mixer: ");
        for (BurgeriaData.Pot p : st.mixer) {
            sb.append(Names.plain(p.output())).append(" (");
            for (int i = 0; i < p.input().size(); i++) sb.append(i > 0 ? " + " : "").append(Names.plain(p.input().get(i).get(0)));
            sb.append(")  ");
        }
        return sb.toString().trim();
    }

    /** Mixes the bowl (no heat needed); true while it whirs. */
    private boolean mixBowl(World world, Runtime rt, StationBlock b, double dt) {
        rt.cooking = false;
        BurgeriaData.Stations st = data.stations();
        if (b.items.isEmpty() || st.mixerOutput(b.items.get(0))) return false;
        BurgeriaData.Pot r = st.mixerRecipe(b.items);
        if (r == null) return false;
        rt.cooking = true;
        double t = b.progress(0) + dt;
        if (t >= r.seconds()) {
            b.clear();
            for (int i = 0; i < r.qty(); i++) b.add(r.output());
            b.setProgress(0, 0);
            markDirty(world, rt.x, rt.y, rt.z);
            rt.ding = true;
            rt.cooking = false;
            return false;
        }
        b.setProgress(0, t);
        return true;
    }

    /** The edible burger you get when packing a stack nobody ordered. */
    public static final String BURGER = "Burgeria_Burger";

    private String usePrep(World world, int x, int y, int z, StationBlock b, String held, PlayerRef player,
                           Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor, Vector3d playerPos) {
        BurgeriaData.Stations st = data.stations();
        boolean sneak = sneaking(entity, accessor);
        if (TONGS.equals(held)) {
            // the tongs lift one item (the top layer) off the burger
            if (b.items.isEmpty()) return tell(player, "There is no burger on the station.");
            return tell(player, prepUndo(world, x, y, z, entity, accessor));
        }
        if (SpatulaInteraction.ITEM.equals(held)) {
            if (sneak) return prepUndo(world, x, y, z, entity, accessor);   // sneak + Spatula: lift the top layer off
            if (counters != null && counters.customerWaitingNear(world, x + 0.5, y + 0.5, z + 0.5, st.serveRange)) {
                if (!pickupsNear(world, x, y, z, PICKUP_RANGE).isEmpty()) {
                    // 0.8.3: pick the order up (both hands) and take it to a Pickup Counter
                    // 0.8.4: only a finished burger: the Bun Top must be the last layer
                    if (b.items.size() < 2 || !"Burgeria_Bun_Top".equals(b.items.get(b.items.size() - 1)))
                        return tell(player, b.items.isEmpty() ? "Stack the burger here first."
                                : "Finish the burger first: put the Bun Top on it.");
                    Carry.start(player.getUuid(), world.getName(), b.items);
                    b.clear();
                    markDirty(world, x, y, z);
                    sound(Sounds.layerSound("Burgeria_Bun_Top"), 1.2f);
                    return tell(player, "You pick the order up with both hands. Put it on a Pickup Counter (Use E).");
                }
                // no Pickup Counter: the burger stays here and is served from the order counter (as before 0.8.3)
                return tell(player, "A customer is waiting: Use (E) the counter with the Spatula to serve this burger."
                        + " Place a Pickup Counter to hand orders out there instead.");
            }
            if (b.items.size() < 2) return tell(player, b.items.isEmpty()
                    ? "Stack a burger here first (at least 2 layers)."
                    : "Add at least one more layer before packing the burger.");
            int layers = b.items.size();
            // nobody waiting (or the shop is closed): pack the stack into a burger for yourself
            b.clear();
            markDirty(world, x, y, z);
            Player.giveItem(new ItemStack(BURGER, 1), entity, accessor);
            sound(Sounds.layerSound("Burgeria_Bun_Top"), 1.2f);
            return tell(player, "Nobody is waiting: packed the " + layers + "-layer burger for yourself to eat.");
        }
        if (BurgerBuild.ITEM.equals(held)) return tell(player, putBuild(world, x, y, z, b, entity, accessor));
        if (held != null && data.isLayer(held)) return prepAdd(world, x, y, z, held, entity, accessor);
        if (held == null) {
            if (sneak && !b.items.isEmpty()) return prepUndo(world, x, y, z, entity, accessor);
            // empty hand: the prep station's own menu (stack from your inventory, undo, the customer's order)
            dev.burgeria.ui.PrepStationPage.open(this, counters, data, world, new int[]{x, y, z}, player, entity,
                    world.getEntityStore().getStore());
            return "opened the prep menu";
        }
        return Names.plain(held) + " doesn't go on a burger.";
    }

    /**
     * 0.8.3 Pickup Counter: Use while carrying an order puts it down here (shown on top), rings the bell and calls the
     * waiting customer it fits best. Use with empty hands on a waiting order picks it back up.
     */
    private String usePickup(World world, int x, int y, int z, StationBlock b, PlayerRef player) {
        Carry.Order carried = Carry.of(player.getUuid());
        if (carried != null) {
            if (!b.items.isEmpty()) return "There is already an order on this Pickup Counter: use another one.";
            Carry.drop(player.getUuid());
            b.items.addAll(carried.burger());
            markDirty(world, x, y, z);
            sound(Sounds.DING, 1.6f);
            String who = counters == null ? null : counters.orderReady(world, x, y, z, b.items, player);
            return who == null ? "Order ready! Nobody is waiting for it yet: it stays here until someone orders it."
                    : "Order ready! *ding* " + who + " comes to pick it up.";
        }
        if (b.items.isEmpty()) return "Put finished orders here: pick the burger up from the Prep Station with the Spatula,"
                + " then Use (E) this Pickup Counter.";
        if (counters != null && counters.pickupClaimed(world, x, y, z))
            return "A customer is on the way to pick this order up.";
        Carry.start(player.getUuid(), world.getName(), b.items);
        b.clear();
        markDirty(world, x, y, z);
        return "You pick the order back up.";
    }

    /**
     * Toilet Stall: Use sits you down on the toilet, facing the door. The door squeaks shut, the lock clicks, then (on
     * the tick) a random fart and a plop. Use again: the flush, the lock, the door squeaks open, you stand outside.
     */
    private String useToilet(World world, Runtime rt, Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        if (!(accessor instanceof Store<EntityStore> store)) return null;
        if (rt.sitter != null && rt.sitter.isValid()) {
            if (rt.sitter.equals(entity)) {
                world.execute(() -> standUp(world, world.getEntityStore().getStore(), rt));   // not inside the Use
                return null;
            }
            return "Occupied! Somebody is in there.";
        }
        // 24-12-2026 (2): seat the player on the next world step. Inside the Use interaction the store is busy, so
        // forEachChunk never ran the mount ("not free (null)" in the log, nothing happened)
        rt.sitter = entity;   // claimed now, so a second press doesn't race it
        rt.sitSince = System.currentTimeMillis();
        rt.toiletStep = 0;
        world.execute(() -> {
            boolean[] ok = {false};
            Object[] why = {null};
            try {
                Store<EntityStore> st = world.getEntityStore().getStore();
                Ecs.withBuffer(st, cb -> {
                    if (cb.getComponent(entity, com.hypixel.hytale.builtin.mounts.MountedComponent.getComponentType()) != null)
                        cb.tryRemoveComponent(entity, com.hypixel.hytale.builtin.mounts.MountedComponent.getComponentType());
                    var result = com.hypixel.hytale.builtin.mounts.BlockMountAPI.mountOnBlock(entity, cb,
                            new org.joml.Vector3i(rt.x, rt.y, rt.z), new Vector3d(rt.x + 0.5, rt.y + 0.5, rt.z + 0.5));
                    ok[0] = !(result instanceof com.hypixel.hytale.builtin.mounts.BlockMountAPI.DidNotMount);
                    why[0] = result;
                });
            } catch (RuntimeException e) {
                log.atWarning().withCause(e).log("Burgeria: sitting down on the toilet failed");
            }
            if (!ok[0]) {
                log.atWarning().log("Burgeria: could not sit down on the toilet at %d %d %d: %s", rt.x, rt.y, rt.z, why[0]);
                if (entity.equals(rt.sitter)) rt.sitter = null;
                return;
            }
            rt.sitSince = System.currentTimeMillis();
            rt.toiletStep = 0;
            Sounds.at(world.getEntityStore().getStore(), Sounds.DOOR_CLOSE, rt.x + 0.5, rt.y + 1, rt.z + 0.5, 1f);
        });
        return null;
    }

    /** Gets the sitter off the toilet and puts them just outside the stall's door; the door squeaks open. */
    private void standUp(World world, Store<EntityStore> store, Runtime rt) {
        Ref<EntityStore> who = rt.sitter;
        rt.sitter = null;
        // 0.8.5: flush, unlock (click), the door squeaks open
        Sounds.at(store, Sounds.TOILET_FLUSH, rt.x + 0.5, rt.y + 0.5, rt.z + 0.5, 1f);
        Sounds.at(store, Sounds.FLAVOUR_CLICK, rt.x + 0.5, rt.y + 1, rt.z + 0.5, 0.6f);
        Sounds.at(store, Sounds.DOOR_OPEN, rt.x + 0.5, rt.y + 1, rt.z + 0.5, 1f);
        if (who == null || !who.isValid()) return;
        Vector3d v = new Vector3d(0, 0, 56 / 32.0);
        try {
            if (rt.rotation != null) v = rt.rotation.rotatedVector(v);
        } catch (RuntimeException ignored) {
            // unrotated
        }
        Vector3d to = new Vector3d(rt.x + 0.5 + v.x, rt.y, rt.z + 0.5 + v.z);
        try {
            Ecs.withBuffer(store, cb -> {
                cb.tryRemoveComponent(who, com.hypixel.hytale.builtin.mounts.MountedComponent.getComponentType());
                var tf = store.getComponent(who, com.hypixel.hytale.server.core.modules.entity.component.TransformComponent.getComponentType());
                if (tf != null) cb.addComponent(who, com.hypixel.hytale.server.core.modules.entity.teleport.Teleport.getComponentType(),
                        com.hypixel.hytale.server.core.modules.entity.teleport.Teleport.createForPlayer(world, to, tf.getRotation()));
            });
        } catch (RuntimeException e) {
            log.atWarning().withCause(e).log("Burgeria: getting up from the toilet failed");
        }
    }

    /** True when this off-hand tool has something to do at the station (so it wins over food in the main hand). */
    public boolean toolHasWork(World world, int x, int y, int z, String tool) {
        StationBlock b = block(world, x, y, z);
        if (b == null) return false;
        Runtime rt = runtime(world, x, y, z);
        Kind k = kind(world, rt);
        if (k == null) return false;
        return switch (k) {
            case BIN, PICKUP, TOILET, SINK, SIGN, ATM, BOARD, ORDER_NO, BELL -> false;
            case PREP -> TONGS.equals(tool) ? !b.items.isEmpty()
                    : SpatulaInteraction.ITEM.equals(tool) ? b.items.size() >= 2 : !b.items.isEmpty();
            default -> !b.items.isEmpty();
        };
    }

    /** A short notification toast (stations don't use chat). */
    private static String tell(PlayerRef player, String text) {
        try {
            com.hypixel.hytale.server.core.util.NotificationUtil.sendNotification(player.getPacketHandler(), Message.raw(text),
                    com.hypixel.hytale.protocol.packets.interface_.NotificationStyle.Default);
        } catch (RuntimeException ignored) {
            // no toast
        }
        return text;
    }

    // ---- the prep station's menu (dev.burgeria.ui.PrepStationPage) --------------------------------

    /** The burger on a prep station, bottom layer first (empty when there is none). */
    public List<String> prepLayers(World world, int x, int y, int z) {
        StationBlock b = block(world, x, y, z);
        return b == null ? List.of() : List.copyOf(b.items);
    }

    /** Puts one item from the player's inventory on top of the burger. */
    public String prepAdd(World world, int x, int y, int z, String item, Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        StationBlock b = block(world, x, y, z);
        if (b == null) return "The prep station is gone.";
        if (!data.isLayer(item)) return Names.plain(item) + " doesn't go on a burger.";
        if (b.items.size() >= data.stations().prepMaxLayers) return "That burger is tall enough!";
        if (!Stock.take(entity, accessor, item)) return "You have no " + Names.plain(item) + " left.";
        b.add(item);
        markDirty(world, x, y, z);
        Sounds.at(accessor, Sounds.layerSound(item), x + 0.5, y + 1, z + 0.5, 1.5f);
        BurgeriaData.Layer l = data.resolve(item, null, -1);
        return "Layer " + b.items.size() + ": " + Names.plain(item) + (l.raw() ? "  (raw: counts half - cut or grill it first)" : "");
    }

    /** Lifts the top layer off and gives it back. */
    public String prepUndo(World world, int x, int y, int z, Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        StationBlock b = block(world, x, y, z);
        if (b == null || b.items.isEmpty()) return "There is no burger on the station.";
        String item = b.remove(b.items.size() - 1);
        markDirty(world, x, y, z);
        Player.giveItem(new ItemStack(item, 1), entity, accessor);
        Sounds.at(accessor, Sounds.layerSound(item), x + 0.5, y + 1, z + 0.5, 1.2f);
        return "Took " + Names.plain(item) + " off the top.";
    }

    /** Gives every layer back. */
    public String prepClear(World world, int x, int y, int z, Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        StationBlock b = block(world, x, y, z);
        if (b == null || b.items.isEmpty()) return "There is no burger on the station.";
        int n = b.items.size();
        for (String item : b.items) Player.giveItem(new ItemStack(item, 1), entity, accessor);
        b.clear();
        markDirty(world, x, y, z);
        return "Took back " + n + " ingredients.";
    }

    private static boolean sneaking(Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        MovementStatesComponent ms = accessor.getComponent(entity, MovementStatesComponent.getComponentType());
        return ms != null && ms.getMovementStates() != null
                && (ms.getMovementStates().crouching || ms.getMovementStates().forcedCrouching);
    }

    /** Is there a (burning) campfire right below the grill? Also remembered for the tick. */
    private boolean heatBelow(World world, Runtime rt) {
        BlockType t = Blocks.typeAt(world, rt.x, rt.y - 1, rt.z);
        String id = t == null ? null : t.getId();
        if (id != null && data.stations().heatSources.contains(id)) {
            rt.lit = true;
            return true;
        }
        boolean campfire = id != null && id.contains("Campfire");
        String state = t == null ? null : Blocks.stateOf(t);
        boolean burning = campfire && (("Processing".equals(state) || "ProcessCompleted".equals(state))
                || id.contains("Processing") || id.contains("ProcessCompleted"));
        boolean ok = data.stations().grillNeedsLitFire ? burning : campfire;
        String sig = id + "/" + state + "/" + ok;
        if (!sig.equals(rt.loggedFire)) {
            rt.loggedFire = sig;
            log.atInfo().log("Burgeria grill %d %d %d: block below '%s' state '%s' -> %s", rt.x, rt.y, rt.z, id, state,
                    ok ? "cooking" : "no fire");
        }
        rt.lit = ok;
        return ok;
    }

    // ---------------------------------------------------------------------------------
    // Ticking (scheduled; executed on each world's thread)
    // ---------------------------------------------------------------------------------

    private long nextBurn;

    public void scheduleTicks() {
        long now = System.currentTimeMillis();
        boolean burn = now >= nextBurn && data.stations().stoveDamage > 0;
        if (burn) {
            nextBurn = now + 1000;
            for (World world : Universe.get().getWorlds().values()) {
                if (world == null || !world.isAlive() || world.getPlayerRefs().isEmpty()) continue;
                world.execute(() -> {
                    try {
                        burnPlayers(world);
                    } catch (RuntimeException e) {
                        log.atWarning().withCause(e).log("Burgeria stove burn check failed");
                    }
                });
            }
        }
        for (String name : worlds.keySet()) {
            World world = Universe.get().getWorld(name);
            if (world == null || !world.isAlive()) continue;
            AtomicBoolean flag = queued.computeIfAbsent(name, n -> new AtomicBoolean());
            if (!flag.compareAndSet(false, true)) continue;
            world.execute(() -> {
                try {
                    tickWorld(world);
                } catch (RuntimeException e) {
                    log.atWarning().withCause(e).log("Burgeria station tick failed in world %s", name);
                } finally {
                    flag.set(false);
                }
            });
        }
    }

    /**
     * A Kitchen Stove is always hot: standing on it hurts (Farmer's Delight 1.20.1 burns for half a heart per hit).
     * Sneaking keeps you safe, like in Minecraft.
     */
    private void burnPlayers(World world) {
        Store<EntityStore> store = world.getEntityStore().getStore();
        DamageCause fire = DamageCause.getAssetMap().getAsset("Fire");
        for (PlayerRef p : world.getPlayerRefs()) {
            Ref<EntityStore> r = p.getReference();
            if (r == null || !r.isValid()) continue;
            TransformComponent tf = store.getComponent(r, TransformComponent.getComponentType());
            if (tf == null) continue;
            Vector3d pos = tf.getPosition();
            BlockType below = Blocks.typeAt(world, (int) Math.floor(pos.x), (int) Math.floor(pos.y - 0.05), (int) Math.floor(pos.z));
            if (below == null || !"Burgeria_Stove".equals(below.getId())) continue;
            MovementStatesComponent ms = store.getComponent(r, MovementStatesComponent.getComponentType());
            if (ms != null && ms.getMovementStates() != null
                    && (ms.getMovementStates().crouching || ms.getMovementStates().forcedCrouching)) continue;
            Damage d = fire != null ? new Damage(new Damage.EnvironmentSource("stove"), fire, (float) data.stations().stoveDamage)
                    : new Damage(new Damage.EnvironmentSource("stove"), DamageCause.ENVIRONMENT, (float) data.stations().stoveDamage);
            DamageSystems.executeDamage(r, store, d);
        }
    }

    private static boolean chunkLoaded(World world, int x, int z) {
        Ref<ChunkStore> ref = world.getChunkStore().getChunkReference(ChunkUtil.indexChunkFromBlock(x, z));
        return ref != null && ref.isValid();
    }

    private void tickWorld(World world) {
        Store<EntityStore> store = world.getEntityStore().getStore();
        Carry.tick(world, store, data.stations());   // orders carried in both hands (0.8.3)
        Map<Long, Runtime> stations = worlds.get(world.getName());
        if (stations == null) return;
        long now = System.currentTimeMillis();
        drinkHuds(world, store, stations, now);   // 0.8.5: the tap's drink name, bottom right
        Iterator<Runtime> it = stations.values().iterator();
        while (it.hasNext()) {
            Runtime rt = it.next();
            if (!chunkLoaded(world, rt.x, rt.z)) {
                rt.display.clear(store);
                it.remove(); // the tracker reports it again when the chunk loads
                continue;
            }
            StationBlock b = block(world, rt.x, rt.y, rt.z);
            if (b == null) {
                rt.display.clear(store);
                it.remove();
                continue;
            }
            double dt = rt.lastTick == 0 ? 0 : Math.min(1.0, (now - rt.lastTick) / 1000.0);
            rt.lastTick = now;
            Kind kind = kind(world, rt);
            if (kind == null) continue;
            if (kind == Kind.TOILET && rt.sitter != null) {
                // 24-12-2026: the seat is added a moment after Use (command buffer): give it 2 s before "got up"
                // counts, or the door flipped shut / open every tick (the flicker) and you never stayed seated
                if (!rt.sitter.isValid() || (now - rt.sitSince > 2000 && store.getComponent(rt.sitter,
                        com.hypixel.hytale.builtin.mounts.MountedComponent.getComponentType()) == null)) {
                    // got up some other way (sneak / jump): the door squeaks open
                    rt.sitter = null;
                    Sounds.at(store, Sounds.DOOR_OPEN, rt.x + 0.5, rt.y + 1, rt.z + 0.5, 1f);
                } else {
                    double t = (now - rt.sitSince) / 1000.0;
                    // 0.8.5: the door is shut: the lock clicks, then a random fart (and a plop); E again = flush
                    double[] at = {0.7, 1.6 + (rt.sitSince % 1000) / 1000.0, 3.4};
                    String[] what = {Sounds.FLAVOUR_CLICK, Sounds.TOILET_FART, Sounds.TOILET_PLOP};
                    float[] pitch = {0.6f, 0.75f + (float) Math.random() * 0.6f, 1f};
                    if (rt.toiletStep < at.length && t >= at[rt.toiletStep]) {
                        Sounds.at(store, what[rt.toiletStep], rt.x + 0.5, rt.y + 0.5, rt.z + 0.5, pitch[rt.toiletStep]);
                        rt.toiletStep++;
                    }
                }
            }
            if (kind == Kind.GRILL && cook(world, rt, b, dt) && now >= rt.nextSound) {
                Sounds.at(store, Sounds.SIZZLE, rt.x + 0.5, rt.y + 0.2, rt.z + 0.5, 0.9f + (float) Math.random() * 0.2f);
                rt.nextSound = now + 1500 + (long) (Math.random() * 1500);
            }
            if (kind == Kind.FRYER) {
                rt.frying = fry(world, rt, b, dt);
                advanceBasket(rt, now);
                if (rt.frying && rt.basket > 0.6 && now >= rt.nextSound) {
                    // hot oil: a sizzle, then a bubbling boil, at random intervals
                    boolean sizzle = Math.random() < 0.6;
                    Sounds.at(store, sizzle ? Sounds.SIZZLE : Sounds.BOIL, rt.x + 0.5, rt.y + 0.9, rt.z + 0.5,
                            (sizzle ? 1.05f : 1.2f) + (float) Math.random() * 0.2f);
                    rt.nextSound = now + 900 + (long) (Math.random() * 1200);
                }
            }
            if (kind == Kind.SIGN && now >= rt.nextSignCheck) {
                rt.signOpen = shopOpenNear(world, rt.x, rt.y, rt.z);
                String id = Blocks.idAt(world, rt.x, rt.y, rt.z);  // broken and placed again another way
                if (id != null && !id.equals(rt.blockId)) {
                    rt.blockId = id;
                    rt.rotation = Blocks.rotationAt(world, rt.x, rt.y, rt.z);
                }
                rt.nextSignCheck = now + 1000;
            }
            if (kind == Kind.ARM && now >= rt.nextArm) tickArm(world, store, rt, b, now);
            if (kind == Kind.DEPLOYER && b != null && now >= rt.nextArm) tickDeployer(world, store, rt, b, now);
            if (kind == Kind.GRILL_HOOD && now >= rt.nextArm) tickGrillHood(world, store, rt, now);
            if (kind == Kind.BASIN) tickBasin(world, store, rt, b, dt, now);
            if (kind == Kind.MIXER) {
                spinWhisk(world, rt, now);
                if (rt.spinning && now >= rt.nextSound) {   // the motor hums while it turns
                    Sounds.at(store, Sounds.MACHINE_WHIR, rt.x + 0.5, rt.y + 0.7, rt.z + 0.5, 0.95f + (float) Math.random() * 0.1f);
                    rt.nextSound = now + 1450;
                }
            }
            if (kind == Kind.BURNER) {
                tickBurner(world, rt, b, dt);
                rt.armTo = trorkLook(world, store, rt);
            }
            if (kind == Kind.SPOUT && now >= rt.nextArm) tickSpout(world, store, rt, now);
            if (kind == Kind.EJECTOR) tickEjector(world, store, rt, b, now);
            if (kind == Kind.DEPOT) tickDepotPress(world, store, rt, now);
            if (kind == Kind.ORDER_NO && now >= rt.nextSignCheck) {
                rt.boardLines = boardLines(world, rt, kind);
                rt.nextSignCheck = now + 1000;
            }
            if (kind == Kind.BOARD && now >= rt.nextSignCheck) {
                List<CounterManager.OpenOrder> orders = ordersNear(world, rt.x, rt.y, rt.z);
                rt.boardOrders = orders == null ? List.of() : orders;
                joinBoard(world, rt);
                rt.nextSignCheck = now + 1000;
            }
            if (kind == Kind.WARMER && b != null && now >= rt.nextSteam) {
                warmerSteam(store, rt, b);
                rt.nextSteam = now + 1300 + (long) (Math.random() * 700);
            }
            if (rt.cooking && rt.timerStage == 0) rt.timerStage = 1;
            if (rt.timerStage > 0 && (kind == Kind.GRILL || kind == Kind.POT || kind == Kind.FRYER) && now >= rt.nextTimerTick) {
                kitchenTimer(store, rt, now);
            }
            if (rt.ding) { // done: one long beep (then well done = beep-beep, burnt = the fail tune: overcook())
                rt.ding = false;
                Sounds.at(store, Sounds.TIMER_DONE, rt.x + 0.5, rt.y + 1, rt.z + 0.5, 1f);
            }
            if (rt.alarm != null) {
                Sounds.at(store, rt.alarm, rt.x + 0.5, rt.y + 1, rt.z + 0.5, 1f);
                rt.alarm = null;
            }
            if (kind == Kind.KITCHEN_MIXER && mixBowl(world, rt, b, dt) && now >= rt.nextSound) {
                Sounds.at(store, Sounds.SHAKE_MIX, rt.x + 0.5, rt.y + 0.7, rt.z + 0.5, 1.1f);
                rt.nextSound = now + 2500;
            }
            if (kind == Kind.POT && stew(world, rt, b, dt) && now >= rt.nextSound) {
                Sounds.at(store, Sounds.BOIL_SOUP, rt.x + 0.5, rt.y + 0.4, rt.z + 0.5, 0.9f + (float) Math.random() * 0.2f);
                rt.nextSound = now + 2000 + (long) (Math.random() * 2000);
            }
            rt.display.sync(store, placements(rt, b, kind));
        }
    }

    /**
     * The kitchen timer of a Grill Pan, Cooking Pot or Deep Fryer, more dramatic with every stage as time runs out:
     * cooking = a calm tick-tock once a second; done (counting to well done) = faster and a little higher, speeding up
     * from 650 to 330 ms; well done (counting to burnt) = the urgent tick with an alarm ting, louder, from 400 down to
     * 120 ms and rising in pitch. It stops when the food burns (the fail tune) or is taken off.
     */
    private static void kitchenTimer(Store<EntityStore> store, Runtime rt, long now) {
        double f = Math.max(0, Math.min(1, rt.timerFrac));
        String sound = Sounds.TIMER_TICK;
        float pitch;
        long gap;
        switch (rt.timerStage) {
            case 2 -> {
                gap = (long) (650 - 320 * f);
                pitch = (rt.tock ? 0.95f : 1.12f) + (float) (0.12 * f);
            }
            case 3 -> {
                sound = Sounds.TIMER_TICK_URGENT;
                gap = (long) (400 - 280 * f * f);
                pitch = (rt.tock ? 1.0f : 1.08f) + (float) (0.3 * f);
            }
            default -> {
                gap = 1000;
                pitch = rt.tock ? 0.82f : 1f;
            }
        }
        Sounds.at(store, sound, rt.x + 0.5, rt.y + 1, rt.z + 0.5, pitch);
        rt.tock = !rt.tock;
        rt.nextTimerTick = now + gap;
    }

    private int fireCheck;

    /** Cooks the batch in the pan (one timer); true while it is raw and sizzling on heat. */
    private boolean cook(World world, Runtime rt, StationBlock b, double dt) {
        rt.cooking = false;
        rt.timerStage = 0;
        if (b.items.isEmpty()) return false;
        BurgeriaData.Grill g = data.stations().grill.get(b.items.get(0));
        if (fireCheck++ % 5 == 0 || !rt.lit) heatBelow(world, rt);
        if (!rt.lit) return false;
        if (g == null) return overcook(world, rt, b, dt); // done: left on the heat it overcooks, then burns
        rt.cooking = true;
        double t = b.progress(0) + dt;
        if (t >= g.seconds()) {
            int n = b.items.size();
            b.clear();
            for (int i = 0; i < n; i++) b.items.add(g.output());
            b.setProgress(0, 0);
            markDirty(world, rt.x, rt.y, rt.z); // progress is only saved when the batch is done, to keep chunk writes rare
            rt.ding = true;
            rt.cooking = false;
        } else {
            b.setProgress(0, t);
        }
        return true;
    }

    /** How long the fryer baskets take to go down into the oil or come back up (not instant). */
    static final double BASKET_SECONDS = 2.4;

    /** Fries the batch (the fryer heats itself); true while there is something raw in it. Waits for the baskets. */
    private boolean fry(World world, Runtime rt, StationBlock b, double dt) {
        rt.cooking = false;
        rt.timerStage = 0;
        if (b.items.isEmpty()) return false;
        BurgeriaData.Grill g = data.stations().fryer.get(b.items.get(0));
        rt.cooking = g != null; // raw food in the fryer: the timer runs (also while the baskets go down)
        if (rt.basket < 0.999 && g != null) return true; // still lowering into the oil
        // done: the food stays in the hot oil until you take it out; it overcooks, then burns (the baskets come up)
        if (g == null) return overcook(world, rt, b, dt);
        double t = b.progress(0) + dt;
        if (t >= g.seconds()) {
            int n = b.items.size();
            b.clear();
            for (int i = 0; i < n; i++) b.items.add(g.output());
            b.setProgress(0, 0);
            markDirty(world, rt.x, rt.y, rt.z);
            rt.ding = true;
            rt.cooking = false;
            return true;
        }
        b.setProgress(0, t);
        return true;
    }

    /**
     * Cooked food still on the heat: after overcookSeconds it becomes Overcooked <food>, after burnSeconds more it is
     * Burnt Food. True while it is still cooking (sizzle / boil sounds go on); false once it is burnt (or when off).
     */
    private boolean overcook(World world, Runtime rt, StationBlock b, double dt) {
        BurgeriaData.Stations st = data.stations();
        String item = b.items.get(0);
        if (item.equals(st.burnt) || st.overcookSeconds <= 0) return false;
        String next = BurgeriaData.cookedOf(item) != null ? st.burnt : BurgeriaData.overcookedOf(item);
        double limit = BurgeriaData.cookedOf(item) != null ? st.burnSeconds : st.overcookSeconds;
        if (next == null || !itemExists(next)) { // no overcooked form (a vanilla food): it just burns, later
            next = st.burnt;
            limit = st.overcookSeconds + st.burnSeconds;
        }
        double t = b.progress(0) + dt;
        if (t < limit) {
            b.setProgress(0, t);
            if (next.equals(st.burnt) && limit > st.burnSeconds && t < st.overcookSeconds) { // no overcooked form:
                rt.timerStage = 2;                                                         // the first part counts
                rt.timerFrac = t / st.overcookSeconds;                                     // like "done"
            } else if (next.equals(st.burnt)) {
                double from = limit - st.burnSeconds;
                rt.timerStage = 3;
                rt.timerFrac = st.burnSeconds <= 0 ? 1 : (t - from) / st.burnSeconds;
            } else {
                rt.timerStage = 2;
                rt.timerFrac = t / limit;
            }
            return true;
        }
        int n = b.items.size();
        b.clear();
        for (int i = 0; i < n; i++) b.items.add(next);
        b.setProgress(0, 0);
        markDirty(world, rt.x, rt.y, rt.z);
        rt.alarm = next.equals(st.burnt) ? Sounds.BURNT : Sounds.OVERCOOKED;
        return !next.equals(st.burnt);
    }

    private static boolean itemExists(String id) {
        try {
            return com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset(id) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Cooks the soup; true while it is boiling. */
    private boolean stew(World world, Runtime rt, StationBlock b, double dt) {
        rt.cooking = false;
        rt.timerStage = 0;
        BurgeriaData.Stations st = data.stations();
        if (b.items.isEmpty()) return false;
        if (st.potOutput(b.items.get(0))) {
            if (fireCheck++ % 5 == 0 || !rt.lit) heatBelow(world, rt);
            return rt.lit && overcook(world, rt, b, dt); // the soup keeps boiling: it overcooks, then burns
        }
        BurgeriaData.Pot r = st.potRecipe(b.items);
        if (r == null) return false;
        if (fireCheck++ % 5 == 0 || !rt.lit) heatBelow(world, rt);
        if (!rt.lit) return false;
        rt.cooking = true;
        double t = b.progress(0) + dt;
        if (t >= r.seconds()) {
            b.clear();
            for (int i = 0; i < r.qty(); i++) b.add(r.output());
            b.setProgress(0, 0);
            markDirty(world, rt.x, rt.y, rt.z);
            rt.ding = true;
            rt.cooking = false;
        } else {
            b.setProgress(0, t);
        }
        return true;
    }

    // ---- where the items lie (model units: 32 per block, x/z from the block centre) ----

    /** 0.8.5 Kitchen Mixer: the bowl's inner floor and its z (model units; the bowl sits in front of the column). */
    static final double MIXER_BOWL_Y = 9, MIXER_BOWL_Z = 3;

    /** The soup surface and the wooden spoon shown in a Cooking Pot (content/models, made in the GLB editor). */
    static final String POT_SOUP = "Burgeria_Pot_Soup", POT_SPOON = "Burgeria_Pot_Spoon";
    /** Soups with their own coloured pot prop (Burgeria_Pot_Soup_<name>, tools/make_food_models.POT_SOUPS). */
    private static final List<String> POT_SOUP_KINDS = List.of("Tomato_Soup", "Vegetable_Soup", "Beef_Stew",
            "Chicken_Soup", "Fish_Stew", "Pumpkin_Soup");

    /** The pot prop for a soup (its output item id, also an overcooked one): its own colour, else the plain soup. */
    static String potSoupProp(String soup) {
        if (soup != null) for (String k : POT_SOUP_KINDS) if (soup.endsWith(k)) return POT_SOUP + "_" + k;
        return POT_SOUP;
    }
    /** A Deep Fryer basket (prop model) and where it hangs: up above the oil, down in it (model units). */
    static final String FRYER_BASKET = "Burgeria_Fryer_Basket";
    /** The Burgeria Sign's two panels, and how close the counter must be. */
    static final String SIGN_OPEN = "Burgeria_Sign_Open", SIGN_CLOSED = "Burgeria_Sign_Closed";
    static final double SIGN_RANGE = 10;

    private boolean shopOpenNear(World world, int x, int y, int z) {
        return counters != null && counters.openNear(world, x + 0.5, y + 0.5, z + 0.5, SIGN_RANGE);
    }
    static final double BASKET_UP = 33, BASKET_DOWN = 26.2;
    // Checked in game 2026-12-17 with the sign: item-drop props are drawn from the bottom of their model (a lift by
    // half the height put the OPEN/CLOSED panel half out of its frame), so ly is where the prop's bottom goes.

    /**
     * The basket model turned like this fryer (Burgeria_Fryer_Basket_R0..R3: item drops ignore the yaw we give).
     * Seen in game 2026-12-17: with the block's own turn the handles pointed at the console (the back), so item-drop
     * props are drawn a half turn from how the block is; ITEM_DROP_TURNS adds that half turn back.
     */
    static final int ITEM_DROP_TURNS = 2;

    private static String basketFor(Runtime rt) {
        int turns = ITEM_DROP_TURNS;
        try {
            if (rt.rotation != null) turns = (rt.rotation.yaw().ordinal() + ITEM_DROP_TURNS) & 3;
        } catch (RuntimeException ignored) {
            // unrotated
        }
        return FRYER_BASKET + "_R" + turns;
    }

    /** Moves the baskets toward where they should be (down while frying), by the real time since the last step. */
    private static boolean advanceBasket(Runtime rt, long now) {
        double dt = rt.lastBasket == 0 ? 0 : Math.min(0.5, (now - rt.lastBasket) / 1000.0);
        rt.lastBasket = now;
        double target = rt.frying ? 1 : 0;
        rt.basket = target > rt.basket ? Math.min(target, rt.basket + dt / BASKET_SECONDS)
                : Math.max(target, rt.basket - dt / BASKET_SECONDS);
        return rt.basket != target;
    }

    private final Map<String, AtomicBoolean> queuedFast = new ConcurrentHashMap<>();

    /**
     * Every 40 ms (BurgeriaPlugin): slides moving fryer baskets a little further, so they go down and up smoothly
     * instead of jumping every 200 ms station tick. Does nothing (queues nothing) while no basket moves.
     */
    public void scheduleFast() {
        for (Map.Entry<String, Map<Long, Runtime>> e : worlds.entrySet()) {
            boolean moving = false;
            for (Runtime rt : e.getValue().values()) {
                if ((rt.kind == Kind.FRYER && rt.basket != (rt.frying ? 1 : 0)) || rt.timerStage == 3 || animating(rt)) {
                    moving = true; // (stage 3 of the kitchen timer ticks faster than the 200 ms station tick)
                    break;
                }
            }
            for (BinSwing w : binSwings) moving |= w.world().equals(e.getKey());
            if (!moving) continue;
            World world = Universe.get().getWorld(e.getKey());
            if (world == null || !world.isAlive()) continue;
            AtomicBoolean flag = queuedFast.computeIfAbsent(e.getKey(), n -> new AtomicBoolean());
            if (!flag.compareAndSet(false, true)) continue;
            world.execute(() -> {
                try {
                    Store<EntityStore> store = world.getEntityStore().getStore();
                    long now = System.currentTimeMillis();
                    advanceBinSwings(world, now);
                    for (Runtime rt : e.getValue().values()) {
                        if (rt.timerStage == 3 && now >= rt.nextTimerTick) kitchenTimer(store, rt, now);
                        if (animating(rt)) {
                            if (rt.kind == Kind.MIXER) spinWhisk(world, rt, now);
                            if (rt.kind == Kind.BURNER) turnTrork(rt);
                            StationBlock mb = block(world, rt.x, rt.y, rt.z);
                            if (mb != null) rt.display.sync(store, placements(rt, mb, rt.kind));
                            continue;
                        }
                        if (rt.kind != Kind.FRYER || rt.basket == (rt.frying ? 1 : 0)) continue;
                        advanceBasket(rt, now);
                        StationBlock b = block(world, rt.x, rt.y, rt.z);
                        if (b != null) rt.display.sync(store, placements(rt, b, Kind.FRYER));
                    }
                } catch (RuntimeException ex) {
                    log.atWarning().withCause(ex).log("Burgeria fryer animation failed");
                } finally {
                    flag.set(false);
                }
            });
        }
    }

    /** Ease in and out, so the baskets start and stop gently. */
    private static double smooth(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }
    /** How wide food is drawn (blocks): on the board, in the pan, on a burger, in the pot. */
    /**
     * Item drops are drawn a bit smaller than their model data says, so a stack spaced by the full height shows thin
     * gaps. Every display item therefore sits SINK model units into what it lies on, and layers are spaced by
     * layerHeightScale (stations.json, default 1) plus LAYER_GAP: layers of the same width must not overlap, or their
     * side faces share a plane and flicker (z-fighting); the 0.1-unit gap is far too small to see.
     */
    static final double SINK = 0.6;
    /** Top of the prep station's burger board: it stands 0.4 above the marble worktop (make_food_models.PREP_BOARD_PROUD). */
    static final double PREP_BOARD_TOP = 32.4;
    /** The Pickup Counter's tray top (units). */
    static final double PICKUP_TOP = 33;
    public static final double LAYER_GAP = 0.1;

    static final double BOARD_W = 0.5, PAN_W = 0.6, BURGER_W = 0.55, POT_W = 0.22, FRYER_W = 0.3;

    private List<ItemDisplay.Placed> placements(Runtime rt, StationBlock b, Kind kind) {
        List<ItemDisplay.Placed> out = new ArrayList<>();
        BurgeriaData.Stations st = data.stations();
        switch (kind) {
            case CUTTING -> {
                // one item lies on the board, whatever the pile: more than one shows "x<amount>" above it
                if (!b.items.isEmpty()) {
                    String it = b.items.get(0);
                    int n = b.items.size();
                    ItemDisplay.Placed p = place(rt, it, -2, 32 - SINK + st.layerLift(it) * 32, 0, 1f);
                    out.add(n > 1 ? p.withLabel("x" + n) : p);
                }
            }
            case GRILL -> {
                // one item in the middle of the pan, whatever the batch: more than one shows "x<amount>" above it
                if (!b.items.isEmpty()) {
                    String it = b.items.get(0);
                    int n = b.items.size();
                    ItemDisplay.Placed p = place(rt, it, 0, 2 - SINK + st.layerLift(it) * 32, 0, 1f);
                    out.add(n > 1 ? p.withLabel("x" + n) : p);
                }
            }
            case KITCHEN_MIXER -> {
                // what is in the bowl (tools/make_food_models Burgeria_Kitchen_Mixer: bowl floor at y 9), side by side;
                // the finished batch shows once with its count
                Map<String, Integer> kinds = new java.util.LinkedHashMap<>();
                for (String it : b.items) kinds.merge(it, 1, Integer::sum);
                int i = 0;
                for (Map.Entry<String, Integer> k : kinds.entrySet()) {
                    double a = i++ * Math.PI * 2 / kinds.size(), r = kinds.size() == 1 ? 0 : 2.2;
                    ItemDisplay.Placed p = place(rt, k.getKey(), Math.cos(a) * r, MIXER_BOWL_Y - SINK + st.layerLift(k.getKey()) * 32,
                            Math.sin(a) * r + MIXER_BOWL_Z, (float) st.fit(k.getKey(), 0.22));
                    out.add(k.getValue() > 1 ? p.withLabel("x" + k.getValue()) : p);
                }
            }
            case POT -> {
                boolean done = !b.items.isEmpty() && st.potOutput(b.items.get(0));
                if (done || rt.cooking) {
                    // the soup fills the pot (surface at y 8.5 of 12.4, tools/glb_pot.py), in the colour of the soup
                    // being made; the wooden spoon stands in it
                    String soup = done ? b.items.get(0) : null;
                    if (soup == null) {
                        BurgeriaData.Pot r = st.potRecipe(b.items);
                        soup = r == null ? null : r.output();
                    }
                    out.add(place(rt, potSoupProp(soup), 0, 7.5, 0, 1f));
                    out.add(place(rt, POT_SPOON, -3, 5.5, -3, 1f));   // mirrored: leans to the right (18-12-2026)
                } else {
                    // raw ingredients lie on the pot's inner floor (y 4; walls -10..10)
                    // one prop per kind of ingredient ("x2" when it went in twice), side by side
                    Map<String, Integer> kinds = new java.util.LinkedHashMap<>();
                    for (String it : b.items) kinds.merge(it, 1, Integer::sum);
                    int i = 0;
                    for (Map.Entry<String, Integer> k : kinds.entrySet()) {
                        String it = k.getKey();
                        double a = i++ * Math.PI * 2 / kinds.size();
                        double r = kinds.size() == 1 ? 0 : 1.5;
                        ItemDisplay.Placed p = place(rt, it, Math.cos(a) * r, 4 - SINK + st.layerLift(it) * 32, Math.sin(a) * r, 1f);
                        out.add(k.getValue() > 1 ? p.withLabel("x" + k.getValue()) : p);
                    }
                }
            }
            case FRYER -> {
                // two wire baskets over the oil (surface y 28); they hang at BASKET_UP and sink to BASKET_DOWN
                double by = BASKET_UP + (BASKET_DOWN - BASKET_UP) * smooth(rt.basket);
                // the right basket hangs 0.15 higher, so the two never share a plane even if drawn a bit larger
                String basket = basketFor(rt);
                out.add(place(rt, basket, -6.3, by, 0, 1f).unturned());
                out.add(place(rt, basket, 6.3, by + 0.15, 0, 1f).unturned());
                if (!b.items.isEmpty()) {
                    String it = b.items.get(0);
                    int n = b.items.size();
                    // food in the left basket, and in the right one too when there is more than one
                    float sc = st.fit(it, FRYER_W);
                    double fy = by + 1.2 - SINK + st.layerLift(it) * 32 * sc;
                    ItemDisplay.Placed p = place(rt, it, -6.3, fy, 0, sc);
                    out.add(n > 1 ? p.withLabel("x" + n) : p);
                    if (n > 1) out.add(place(rt, it, 6.3, fy + 0.15, 0, sc));
                }
            }
            case SIGN -> {
                // standing: panel in the frame on the post; hanging / wall: the frame hangs low in its block (y 7..20);
                // the wall sign's frame lies a quarter turned (across the beam) and 1 unit out from the wall (+Z)
                String id = rt.blockId == null ? "" : rt.blockId;
                boolean wall = id.endsWith("_Wall"), low = wall || id.endsWith("_Hanging");
                int turns = (rt.rotation == null ? 0 : rt.rotation.yaw().ordinal()) + (wall ? 1 : 0);
                String panel = (rt.signOpen ? SIGN_OPEN : SIGN_CLOSED) + "_R" + (turns & 1);
                out.add(place(rt, panel, 0, low ? 7 : 21, wall ? 1 : 0, 1f).unturned());
            }
            case ARM -> {
                // the Mechanical Arm: the boom stands on the turntable and turns (yaw) to the pickup chest, the
                // gripper drops and lifts the item, turns to the drop target, drops and lets go, turns back to rest
                long t = System.currentTimeMillis() - rt.armSwingStart;
                float rest = Float.isNaN(rt.armRest) ? 0f : rt.armRest;
                double f = rt.armSwingMs <= 0 ? 1 : (double) t / rt.armSwingMs;
                float yaw = rest;
                double dip = 0;
                boolean carry = false;
                if (f < 1) {
                    if (f < 0.3) yaw = lerpYaw(rest, rt.armFrom, ease(f / 0.3));
                    else if (f < 0.45) { yaw = rt.armFrom; dip = Math.sin(Math.PI * (f - 0.3) / 0.15); carry = f > 0.375; }
                    else if (f < 0.75) { yaw = lerpYaw(rt.armFrom, rt.armTo, ease((f - 0.45) / 0.3)); carry = true; }
                    else if (f < 0.9) { yaw = rt.armTo; dip = Math.sin(Math.PI * (f - 0.75) / 0.15); carry = f < 0.825; }
                    else yaw = lerpYaw(rt.armTo, rest, ease((f - 0.9) / 0.1));
                }
                double gx = armDirX(yaw) * ARM_REACH, gz = armDirZ(yaw) * ARM_REACH;
                double gy = ARM_GRIPPER_Y - ARM_DIP * dip;
                out.add(new ItemDisplay.Placed(ARM_BOOM, rt.x + 0.5, rt.y + ARM_HUB_Y / 32.0, rt.z + 0.5, yaw, 1f));
                out.add(new ItemDisplay.Placed(ARM_HEAD, rt.x + 0.5 + gx / 32.0, rt.y + gy / 32.0, rt.z + 0.5 + gz / 32.0, yaw, 1f));
                // the carried item: under the gripper while carried, else tucked inside the casing (always in the list,
                // so the boom and gripper keep sliding instead of being respawned when it shows or goes)
                if (rt.armCarry != null)
                    out.add(carry ? new ItemDisplay.Placed(rt.armCarry, rt.x + 0.5 + gx / 32.0, rt.y + (gy - 4) / 32.0,
                                    rt.z + 0.5 + gz / 32.0, yaw, st.fit(rt.armCarry, 0.3))
                            : new ItemDisplay.Placed(rt.armCarry, rt.x + 0.5, rt.y + 4 / 32.0, rt.z + 0.5, yaw, st.fit(rt.armCarry, 0.3)));
            }
            case WARMER -> {
                // a lid on every pan that holds a burger (the burger keeps warm under it)
                for (int i = 0; i < Math.min(b.items.size(), WARMER_PANS); i++)
                    out.add(place(rt, WARMER_LID, WARMER_PAN[i][0], WARMER_LID_Y, WARMER_PAN[i][1], 1f));
            }
            case PREP -> stackDisplay(out, rt, b, PREP_BOARD_TOP - SINK);
            case PICKUP -> stackDisplay(out, rt, b, PICKUP_TOP - SINK);
            // 0.8.4: the stall's door (open against the left wall, or shut while somebody sits) and the running tap.
            // Both props are modelled in the block's own coordinates, so they are drawn like the block (boardProp).
            case TOILET -> out.add(boardProp(rt, rt.sitter != null ? TOILET_DOOR_CLOSED : TOILET_DOOR_OPEN, 0, 0, 0, 1f));
            case SINK -> {
                if (System.currentTimeMillis() < rt.tapUntil) out.add(boardProp(rt, SINK_WATER, 0, 0, 0, 1f));
            }
            // 0.8.4 tray return: a stack of Burgeria trays on top of the bin
            case BIN -> {
                // returned trays dropped on the lid in a hurry: each one a bit skewed and off-centre
                for (double[] t : BIN_TRAYS) {
                    ItemDisplay.Placed p = place(rt, Carry.TRAY, t[0], t[1], t[2], 0.85f);
                    out.add(new ItemDisplay.Placed(p.item(), p.x(), p.y(), p.z(), p.yaw() + (float) t[3], p.scale()));
                }
            }
            case DEPOT -> {
                stackDisplay(out, rt, b, DEPOT_TOP);
                if (b.items.isEmpty()) depotSlotsDisplay(out, rt);
            }
            case BASIN -> basinDisplay(out, rt, b);
            case BURNER -> out.add(new ItemDisplay.Placed(b.progress(0) > 0 ? TRORK_HEAD_SUPER : TRORK_HEAD, rt.x + 0.5,
                    rt.y + TRORK_HEAD_Y / 32.0, rt.z + 0.5, Float.isNaN(rt.armRest) ? 0f : rt.armRest, 1f));
            case MIXER -> out.add(new ItemDisplay.Placed(WHISK, rt.x + 0.5, rt.y + WHISK_Y / 32.0, rt.z + 0.5, rt.spin, 1f));
            case TANK -> {
                if (tankCount(b) > 0)
                    out.add(place(rt, b.items.get(0), 0, 33, 0, 1f).withLabel(Names.plain(b.items.get(0)) + " " + tankCount(b) + "/" + TANK_MAX));
            }
            case SPOUT -> {
                long t = System.currentTimeMillis() - rt.armSwingStart;   // a blob of sauce falls from the nozzle
                if (rt.armCarry != null && t < SQUIRT_MS)
                    out.add(place(rt, rt.armCarry, 0, 1.5 + (rt.deployTo - 1.5) * t / SQUIRT_MS, 0, 1f));
            }
            case EJECTOR -> ejectorDisplay(out, rt, b);
            case BOARD -> boardDisplay(out, rt);
            case ATM -> atmDisplay(out, rt);
            case ORDER_NO -> {
                if (!rt.boardLines.isEmpty()) out.add(place(rt, TICKET, 0, 3.4, 3.6, 1f).withLabel(rt.boardLines.get(0)));
            }
            case DEPLOYER -> {
                // the piston and hand: inside the casing at rest, pushed down onto what is under it while it works;
                // the loaded ingredient in its fingers
                long t = System.currentTimeMillis() - rt.armSwingStart;
                double f = t < rt.armSwingMs ? Math.sin(Math.PI * t / rt.armSwingMs) : 0;
                double tips = DEPLOYER_REST + (rt.deployTo - DEPLOYER_REST) * f;
                out.add(place(rt, DEPLOYER_HEAD, 0, tips, 0, 1f));
                if (!b.items.isEmpty()) {
                    String ing = b.items.get(0);
                    out.add(place(rt, ing, 0, tips - 3, 0, st.fit(ing, 0.32)));
                }
            }
        }
        return out;
    }

    /** A burger stack (Prep Station, Depot): each layer lies flat on the one below, its model's bottom (origin minus
     *  lift) on the top of the stack so far; every layer is drawn burger-wide. */
    private void stackDisplay(List<ItemDisplay.Placed> out, Runtime rt, StationBlock b, double base) {
        BurgeriaData.Stations st = data.stations();
        double h = base;
        for (int i = 0; i < b.items.size(); i++) {
            String item = underLayer(b.items.get(i), i < b.items.size() - 1);
            float sc = st.fit(item, BURGER_W);
            out.add(place(rt, item, 0, h + st.layerLift(item) * 32 * sc, 0, sc));
            h += st.layerHeight(item) * 32 * st.layerHeightScale * sc + LAYER_GAP;
        }
    }

    /** The height of a burger stack drawn from base (model units). */
    private double stackTop(StationBlock b, double base) {
        BurgeriaData.Stations st = data.stations();
        double h = base;
        for (String item : b.items) h += st.layerHeight(item) * 32 * st.layerHeightScale * st.fit(item, BURGER_W) + LAYER_GAP;
        return h;
    }

    /**
     * Items drawn differently when another layer lies on top of them: the baked egg without its yolk (only the flat
     * white), so the yolk never pokes through the layer above. The top layer is always drawn whole.
     */
    private static final Map<String, String> FLAT_UNDER = Map.of(
            "Burgeria_Egg_Baked", "Burgeria_Egg_Baked_Flat",
            "Burgeria_Overcooked_Egg_Baked", "Burgeria_Overcooked_Egg_Baked_Flat");

    /** The item to draw for a burger layer: its flat version when something lies on top of it. */
    public static String underLayer(String item, boolean covered) {
        return covered ? FLAT_UNDER.getOrDefault(item, item) : item;
    }

    /** Like place() but the offset is in world directions (the arm swings toward a block, whatever way it faces). */
    private static ItemDisplay.Placed placeWorld(Runtime rt, String item, double wx, double ly, double wz, float scale) {
        return new ItemDisplay.Placed(item, rt.x + 0.5 + wx / 32.0, rt.y + ly / 32.0, rt.z + 0.5 + wz / 32.0, 0f, scale);
    }

    static final String TOILET_DOOR_OPEN = "Burgeria_Toilet_Door_Open", TOILET_DOOR_CLOSED = "Burgeria_Toilet_Door_Closed",
            SINK_WATER = "Burgeria_Sink_Water";

    /** Bin lid trays: x, y, z (model units) and extra yaw (radians). The lid top is at y 36.2. */
    private static final double[][] BIN_TRAYS = {{0.8, 36.2, -0.5, 0.10}, {-1.2, 37.8, 0.9, -0.24}, {1.4, 39.4, -0.8, 0.37}};

    private static ItemDisplay.Placed place(Runtime rt, String item, double lx, double ly, double lz, float scale) {
        Vector3d v = new Vector3d(lx / 32.0, 0, lz / 32.0);
        RotationTuple r = rt.rotation == null ? RotationTuple.NONE : rt.rotation;
        float yaw = 0f;
        try {
            v = r.rotatedVector(v);
            yaw = (float) r.yaw().getRadians();
        } catch (RuntimeException ignored) {
            // unrotated
        }
        return new ItemDisplay.Placed(item, rt.x + 0.5 + v.x, rt.y + ly / 32.0, rt.z + 0.5 + v.z, yaw, scale);
    }

    /**
     * A flat sticker on the Order Board. Item-drop props are drawn a half turn round from a placed block's model
     * (their text read backwards), so the board's stickers get +180° to face out of the screen like the model.
     */
    private static ItemDisplay.Placed boardProp(Runtime rt, String item, double lx, double ly, double lz, float scale) {
        ItemDisplay.Placed p = place(rt, item, lx, ly, lz, scale);
        return new ItemDisplay.Placed(p.item(), p.x(), p.y(), p.z(), p.yaw() + (float) Math.PI, p.scale(), p.label());
    }

    // ---------------------------------------------------------------------------------
    // Mechanical Arm (Burgeria_Mechanical_Arm; was Burgeria_Magic_Arm until 19-12-2026): builds burgers on a prep station from a pickup chest, packs them into an output chest, while Orbitech rotation turns it
    // ---------------------------------------------------------------------------------

    /** The Mechanical Arm's props (tools/glb_arm.py): the gripper, and the boom standing on the turntable hub. */
    static final String ARM_HEAD = "Burgeria_Mechanical_Arm_Head", ARM_BOOM = "Burgeria_Mechanical_Arm_Boom";
    /** Model units: the hub top the boom stands on, how far out the wrist reaches, the gripper's bottom under the
     *  wrist at rest, and how far it drops to pick up / put down. */
    static final double ARM_HUB_Y = 24, ARM_REACH = 17, ARM_GRIPPER_Y = 20.5, ARM_DIP = 3.5;   // tools/glb_machines.py
    /** +1 or -1: which way a positive yaw turns a prop's +Z (found from the game's own block rotation). */
    private static final double YAW_SIGN = yawSign();

    /** +1 or -1: which way a positive prop yaw turns (see yawSign); for the Ponder dioramas. */
    public static double yawSignValue() { return YAW_SIGN; }

    private static double yawSign() {
        try {
            RotationTuple r = RotationTuple.of(com.hypixel.hytale.server.core.asset.type.blocktype.config.Rotation.Ninety,
                    com.hypixel.hytale.server.core.asset.type.blocktype.config.Rotation.None);
            double rad = r.yaw().getRadians();
            Vector3d v = r.rotatedVector(new Vector3d(0, 0, 1));
            double s = Math.sin(rad);
            if (Math.abs(s) > 0.5 && Math.abs(v.x) > 0.5) return Math.signum(v.x) * Math.signum(s);
        } catch (RuntimeException ignored) {
            // fall back
        }
        return 1;
    }

    static double armDirX(float yaw) { return YAW_SIGN * Math.sin(yaw); }

    static double armDirZ(float yaw) { return Math.cos(yaw); }

    /** The boom yaw that points it from the arm toward block t (null: keep 0). */
    static float armYawToward(Runtime rt, int[] t) {
        if (t == null) return 0f;
        double dx = t[0] - rt.x, dz = t[2] - rt.z;
        if (Math.abs(dx) < 1e-6 && Math.abs(dz) < 1e-6) return 0f;
        return (float) Math.atan2(YAW_SIGN * dx, dz);
    }

    /** From yaw a to b the short way round, t in 0..1. */
    static float lerpYaw(float a, float b, double t) {
        double d = Math.IEEEremainder(b - a, 2 * Math.PI);
        return (float) (a + d * t);
    }

    static double ease(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }
    static final int ARM_RANGE = 3;

    /**
     * Use (E): choose the pickup chest (each use picks the next container within 3 blocks). Sneak + Use: choose the
     * output chest (after the last one comes "none": the arm then leaves finished burgers on the prep station for you
     * to serve at the counter). Holding the Tongs: tell what it is linked to.
     */
    private String useArm(World world, int x, int y, int z, StationBlock b, String held, Ref<EntityStore> entity,
                          ComponentAccessor<EntityStore> accessor) {
        if (TONGS.equals(held)) return armStatus(world, x, y, z, b);
        boolean out = sneaking(entity, accessor);
        String role = out ? "out" : "in";
        List<int[]> boxes = containersNear(world, x, y, z);
        if (boxes.isEmpty()) return "No chest within " + ARM_RANGE + " blocks. Place a chest near the Mechanical Arm.";
        int[] cur = b.link(role);
        int i = -1;
        for (int k = 0; k < boxes.size(); k++) if (cur != null && java.util.Arrays.equals(boxes.get(k), cur)) i = k;
        int next = i + 1;
        int[] pick = next < boxes.size() ? boxes.get(next) : null;
        if (pick == null && !out) pick = boxes.get(0);
        b.setLink(role, pick);
        sound(Sounds.PLACE, 1.4f);
        String which = pick == null ? "none (finished burgers stay on the prep station)"
                : Names.plain(Blocks.idAt(world, pick[0], pick[1], pick[2])) + " at " + pick[0] + " " + pick[1] + " " + pick[2];
        return (out ? "Output chest: " : "Pickup chest: ") + which + (out ? "." : ". Sneak + Use to choose the output chest.");
    }

    private String armStatus(World world, int x, int y, int z, StationBlock b) {
        int[] in = b.link("in"), out = b.link("out"), prep = prepNear(world, x, y, z);
        return "Mechanical Arm - pickup: " + (in == null ? "none" : in[0] + " " + in[1] + " " + in[2])
                + ", output: " + (out == null ? "none" : out[0] + " " + out[1] + " " + out[2])
                + ", prep station: " + (prep == null ? "none within " + ARM_RANGE + " blocks" : "found")
                + ", shaft speed: " + speedText(Kinetic.speedAt(world, x, y, z));
    }

    /** Every block with an inventory (chests, crates, ...) within ARM_RANGE, nearest first. */
    private static List<int[]> containersNear(World world, int x, int y, int z) {
        List<int[]> out = new ArrayList<>();
        for (int dy = -1; dy <= 1; dy++)
            for (int dx = -ARM_RANGE; dx <= ARM_RANGE; dx++)
                for (int dz = -ARM_RANGE; dz <= ARM_RANGE; dz++)
                    if (container(world, x + dx, y + dy, z + dz) != null) out.add(new int[]{x + dx, y + dy, z + dz});
        out.sort(java.util.Comparator.comparingInt(p -> Math.abs(p[0] - x) + Math.abs(p[1] - y) + Math.abs(p[2] - z)));
        return out;
    }

    private static com.hypixel.hytale.server.core.inventory.container.ItemContainer container(World world, int x, int y, int z) {
        try {
            com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock c = BlockModule.getComponent(
                    com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock.getComponentType(), world, x, y, z);
            return c == null ? null : c.getItemContainer();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int[] prepNear(World world, int x, int y, int z) {
        int[] best = null;
        int bd = Integer.MAX_VALUE;
        for (int dy = -1; dy <= 1; dy++)
            for (int dx = -ARM_RANGE; dx <= ARM_RANGE; dx++)
                for (int dz = -ARM_RANGE; dz <= ARM_RANGE; dz++) {
                    int d = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                    if (d >= bd) continue;
                    String id = Blocks.idAt(world, x + dx, y + dy, z + dz);
                    if (id != null && id.contains("Prep_Station")) {
                        bd = d;
                        best = new int[]{x + dx, y + dy, z + dz};
                    }
                }
        return best;
    }

    private static String speedText(float speed) {
        return Math.abs(speed) < 0.5f ? "none - drive its cog with an Orbitech cog or shaft" : Math.round(Math.abs(speed)) + "";
    }

    /** One step: put the next burger layer from the pickup chest on the prep station, or pack a finished burger. */
    private void tickArm(World world, Store<EntityStore> store, Runtime rt, StationBlock arm, long now) {
        // runs on Orbitech rotation only: the faster its shaft turns, the faster it works
        long step = Kinetic.stepMs(Kinetic.speedAt(world, rt.x, rt.y, rt.z), 600);
        rt.nextArm = now + (step < 0 ? 500 : step);
        if (step < 0) return;
        rt.armSwingMs = Math.max(500, step - 100);
        int[] prep = prepNear(world, rt.x, rt.y, rt.z);
        if (prep == null) return;
        if (System.currentTimeMillis() - rt.armSwingStart >= rt.armSwingMs) rt.armRest = armYawToward(rt, prep);
        StationBlock p = block(world, prep[0], prep[1], prep[2]);
        if (p == null) return;
        BurgeriaData.Stations st = data.stations();
        List<String> recipe = st.assembly;
        if (recipe.isEmpty()) return;
        List<String> have = p.items;
        // only works on its own burger: an empty board, or the start of the assembly list
        if (have.size() > recipe.size() || !recipe.subList(0, have.size()).equals(have)) return;
        if (have.size() < recipe.size()) {
            String need = recipe.get(have.size());
            int[] i = arm.link("in");
            com.hypixel.hytale.server.core.inventory.container.ItemContainer in = i == null ? null : container(world, i[0], i[1], i[2]);
            if (in == null || !takeOne(in, need)) return;
            p.add(need);
            markDirty(world, prep[0], prep[1], prep[2]);
            swing(rt, now, need, i, prep);
            armSounds(store, rt);
            Sounds.at(store, Sounds.layerSound(need), prep[0] + 0.5, prep[1] + 1.1, prep[2] + 0.5, 1.2f);
            return;
        }
        int[] o = arm.link("out");
        com.hypixel.hytale.server.core.inventory.container.ItemContainer out = o == null ? null : container(world, o[0], o[1], o[2]);
        if (out == null) return; // no output chest: the finished burger waits on the prep station to be served
        ItemStack burger = new ItemStack(st.assemblyOutput, 1);
        if (!out.canAddItemStack(burger)) return;
        out.addItemStack(burger);
        p.clear();
        markDirty(world, prep[0], prep[1], prep[2]);
        swing(rt, now, st.assemblyOutput, prep, o);
        armSounds(store, rt);
        Sounds.at(store, Sounds.PLACE, o[0] + 0.5, o[1] + 0.5, o[2] + 0.5, 1.3f);
    }

    /** The arm turns (servo, a little faster when it works faster) and its claw grips. */
    private static void armSounds(Store<EntityStore> store, Runtime rt) {
        float speed = (float) Math.max(0.85, Math.min(1.25, 700.0 / Math.max(300, rt.armSwingMs)));
        Sounds.at(store, Sounds.MACHINE_SERVO, rt.x + 0.5, rt.y + 0.9, rt.z + 0.5, speed);
        Sounds.at(store, Sounds.MACHINE_GRIP, rt.x + 0.5, rt.y + 1.2, rt.z + 0.5, 0.95f + (float) Math.random() * 0.1f);
    }

    /** Starts a move: pick item up at block from, put it down at block to. */
    private static void swing(Runtime rt, long now, String item, int[] from, int[] to) {
        rt.armCarry = item;
        rt.armSwingStart = now;
        rt.armFrom = armYawToward(rt, from);
        rt.armTo = armYawToward(rt, to);
    }

    private static boolean takeOne(com.hypixel.hytale.server.core.inventory.container.ItemContainer c, String item) {
        for (short i = 0; i < c.getCapacity(); i++) {
            ItemStack s = c.getItemStack(i);
            if (s == null || s.isEmpty() || !item.equals(s.getItemId())) continue;
            c.removeItemStackFromSlot(i, 1);
            return true;
        }
        return false;
    }

    /** The Bin: Use (E) throws away the whole stack in your hand (burnt food, leftovers). Never takes tools. */
    private String useBin(World world, Runtime rt, String held, int heldCount, Ref<EntityStore> entity,
                          ComponentAccessor<EntityStore> accessor) {
        if (carrier != null && Carry.drop(carrier.getUuid()) != null) {
            sound(Sounds.BIN, 1f);
            swingBin(world, rt, frontSide(rt, entity, accessor));
            return tell(carrier, "Threw the order away.");
        }
        if (held == null) return "Use (E) with something in your hand to throw it away (burnt food, leftovers).";
        if (held.equals(dev.burgeria.counter.SpatulaInteraction.ITEM) || held.equals(TONGS) || held.equals("Burgeria_Knife") || held.contains("Licence_Book"))
            return "You don't want to throw away your " + Names.plain(held) + ".";
        int n = Stock.take(entity, accessor, held, Math.max(1, heldCount));
        if (n <= 0) return null;
        sound(Sounds.BIN, 1f);
        swingBin(world, rt, frontSide(rt, entity, accessor));
        return "Threw away " + n + "x " + Names.plain(held) + ".";
    }

    /** A Bin whose PUSH flap is moving: where, which flap (front or back), the next pose (1 = half way back, 2 = at
     *  rest), and when. */
    private record BinSwing(String world, int x, int y, int z, boolean front, int step, long at) {}
    private final List<BinSwing> binSwings = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final long BIN_POSE_MS = 160;

    /** Is the player on the Bin's front side (its own +Z, turned with the block), so the front flap is pushed? */
    private static boolean frontSide(Runtime rt, Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        try {
            TransformComponent tf = accessor.getComponent(entity, TransformComponent.getComponentType());
            if (tf == null) return true;
            Vector3d p = tf.getPosition();
            Vector3d f = new Vector3d(0, 0, 1);
            if (rt.rotation != null) f = rt.rotation.rotatedVector(f);
            return (p.x - (rt.x + 0.5)) * f.x + (p.z - (rt.z + 0.5)) * f.z >= 0;
        } catch (RuntimeException e) {
            return true;
        }
    }

    /**
     * Swings the Bin's PUSH flap on the side the rubbish comes from: the block shows still poses one after another
     * (PushF / PushB, the flap swung in, then PushF2 / PushB2, half way back, then its normal look), each its own
     * model. A model animation (CustomModelAnimation) made the bin come apart in game, so the swing is done with
     * poses. The Bin stores no data of its own.
     */
    private void swingBin(World world, Runtime rt, boolean front) {
        binSwings.removeIf(w -> w.world().equals(world.getName()) && w.x() == rt.x && w.y() == rt.y && w.z() == rt.z);
        if (setBinState(world, rt.x, rt.y, rt.z, front ? "PushF" : "PushB"))
            binSwings.add(new BinSwing(world.getName(), rt.x, rt.y, rt.z, front, 1, System.currentTimeMillis() + BIN_POSE_MS));
    }

    /** Fast tick, on the world's thread: moves every swinging Bin in that world on to its next pose when it is due. */
    private void advanceBinSwings(World world, long now) {
        for (BinSwing w : binSwings) {
            if (!w.world().equals(world.getName()) || now < w.at()) continue;
            binSwings.remove(w);
            if (w.step() == 1) {
                if (setBinState(world, w.x(), w.y(), w.z(), w.front() ? "PushF2" : "PushB2"))
                    binSwings.add(new BinSwing(w.world(), w.x(), w.y(), w.z(), w.front(), 2, now + BIN_POSE_MS));
            } else {
                setBinState(world, w.x(), w.y(), w.z(), null);
            }
        }
    }

    /**
     * The block a state version belongs to (the Bin for its PushF pose, the Magic Arm for its Burgeria logo): it owns
     * the list of states, so a state is looked up from it. For a state version getDefaultStateKey() is the parent's id.
     */
    private static BlockType baseType(BlockType t) {
        String parent = t.getDefaultStateKey();
        if (parent == null || parent.equals(t.getId())) return t;
        BlockType base = BlockType.getAssetMap().getAsset(parent);
        return base != null ? base : t;
    }

    /** Puts the Bin at x y z in a state (null = its normal look); false if it is not a Bin any more. */
    private boolean setBinState(World world, int x, int y, int z, String state) {
        return setBlockState(world, x, y, z, "Burgeria_Bin", state == null ? "Rest" : state);
    }

    /** Switches a Burgeria block (whose id contains idPart) to one of its states (generate_assets "states"). */
    private boolean setBlockState(World world, int x, int y, int z, String idPart, String state) {
        try {
            if (!String.valueOf(Blocks.idAt(world, x, y, z)).contains(idPart)) return false;
            ChunkStore cs = world.getChunkStore();
            Ref<ChunkStore> section = cs.getChunkSectionReferenceAtBlock(x, y, z);
            BlockType t = Blocks.typeAt(world, x, y, z);
            if (section == null || !section.isValid() || t == null) return false;
            // back to the normal look: the explicit "Rest" state (the same model as the placed Bin). Neither the
            // parent's id (getDefaultStateKey) nor the name "default" brought it back: the lid stayed tipped after a
            // throw (17-12-2026 screenshots, twice). A real state always exists, so the swing always ends at rest.
            if (state == null) state = "Rest";
            BlockOperations.setBlockInteractionState(cs, section, x, y, z, baseType(t), state, true);
            return true;
        } catch (RuntimeException e) {
            log.atWarning().log("Block state %s for %s failed: %s", state, idPart, e);
            return false;
        }
    }

    // ---- CounterManager.PlateSource: the burger on the prep station nearest a counter ----

    @Override
    public List<String> missingKitchen(World world, int x, int y, int z) {
        BurgeriaData.Stations st = data.stations();
        int r = (int) Math.ceil(st.kitchenRange);
        boolean prep = false, cutting = false, stove = false;
        // scan the blocks around the counter (only when the shop is opened, so the cost does not matter)
        for (int dy = -3; dy <= 3 && !(prep && cutting && stove); dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    String id = Blocks.idAt(world, x + dx, y + dy, z + dz);
                    if (id == null) continue;
                    if (id.contains("Prep_Station")) prep = true;
                    else if (id.contains("Cutting_Table")) cutting = true;
                    else if (id.contains("Burgeria_Stove") || id.contains("Burgeria_Fryer") || st.heatSources.contains(id)) stove = true;
                }
            }
        }
        List<String> missing = new ArrayList<>();
        if (!prep) missing.add("Burger Prep Station");
        if (!cutting) missing.add("Cutting Table");
        if (!stove) missing.add("Kitchen Stove");
        return missing;
    }

    // ---------------------------------------------------------------------------------
    // Food Warmer: four pans, each holding one finished burger (its layers, bottom first, joined by WARMER_SEP) or up to
    // a full stack of one prepared food (FOOD_MARK + item id + COUNT_MARK + count)
    // ---------------------------------------------------------------------------------
    static final int WARMER_PANS = 4;
    static final String WARMER_LID = "Burgeria_Warmer_Lid", WARMER_SEP = "|";
    /** Pan centres (model x, z; tools/glb_warmer.py), the lid's height (on the pan walls) and the steam's. */
    static final double[][] WARMER_PAN = {{-6.8, -6.8}, {6.8, -6.8}, {-6.8, 6.8}, {6.8, 6.8}};
    static final double WARMER_LID_Y = 32.45, WARMER_STEAM_Y = 35.5;   // the deck is at y 32 like every worktop
    static final String STEAM = "Burgeria_Steam_Puff";

    /**
     * A pan holding a ready food (not a burger built on the Prep Station) stores it as FOOD_MARK + item id + COUNT_MARK +
     * how many: a pan holds up to one full stack of one food (an old "@id" without a count is one).
     */
    static final String FOOD_MARK = "@", COUNT_MARK = "#";

    private static String foodPan(String item, int n) {
        return FOOD_MARK + item + COUNT_MARK + n;
    }

    private static String panFood(String pan) {
        String rest = pan.substring(FOOD_MARK.length());
        int i = rest.lastIndexOf(COUNT_MARK);
        return i < 0 ? rest : rest.substring(0, i);
    }

    private static int panCount(String pan) {
        int i = pan.lastIndexOf(COUNT_MARK);
        if (i < 0) return 1;
        try {
            return Math.max(1, Integer.parseInt(pan.substring(i + 1)));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    /** One full stack of the item (its own MaxStack), the most a warmer pan holds. */
    private static int fullStack(String item) {
        var it = com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset(item);
        return it == null ? 64 : Math.max(1, it.getMaxStack());
    }

    /**
     * Prepared foods a Food Warmer pan keeps hot: packed burgers, everything the Grill and the Deep Fryer cook, every
     * soup and every sauce (not burnt food).
     */
    private boolean warmable(String item) {
        if (item == null) return false;
        BurgeriaData.Stations st = data.stations();
        if (item.equals(st.burnt)) return false;
        if (BURGER.equals(item) || st.potOutput(item) || st.sauceOutput(item)) return true;
        for (BurgeriaData.Grill g : st.fryer.values()) if (g.output().equals(item)) return true;
        for (BurgeriaData.Grill g : st.grill.values()) if (g.output().equals(item)) return true;
        return false;
    }

    /**
     * Use (E) on the Food Warmer (18-12-2026: it said nothing, so with the Spatula or a packed burger in hand nothing
     * seemed to happen):
     * - empty hand or Spatula: the burger on the nearest Prep Station goes into a free pan (served from there later);
     * - a ready food in hand (packed burger, fries, onion rings, fried chicken, fish, a soup): one goes into a free pan;
     * - empty hand with nothing to move: the last pan is emptied (a burger back onto the empty Prep Station, a food
     *   into your hands).
     */
    private String useWarmer(World world, Runtime rt, StationBlock b, String held, int heldCount, Ref<EntityStore> entity,
                             ComponentAccessor<EntityStore> accessor) {
        boolean full = b.items.size() >= WARMER_PANS;
        if (BurgerBuild.ITEM.equals(held)) {   // a burger built on a Depot or a belt: kept as its layers, servable
            if (full) return "All four pans are full. Serve or take something out first.";
            ItemStack hs = heldStack(entity, accessor);
            List<String> layers = BurgerBuild.layers(hs);
            if (layers.size() < 2) return "That burger has no layers to keep warm.";
            if (!Stock.take(entity, accessor, held)) return null;
            b.items.add(String.join(WARMER_SEP, layers));
            sound(Sounds.layerSound("Burgeria_Bun_Top"), 0.9f);
            return "The burger goes into the warmer (" + b.items.size() + "/" + WARMER_PANS + " pans).";
        }
        if (warmable(held)) {
            // the whole held stack goes in: first topping up pans of the same food, then into a free pan (one stack each)
            int max = fullStack(held), want = Math.max(1, heldCount), put = 0;
            for (int i = 0; i < b.items.size() && put < want; i++) {
                String pan = b.items.get(i);
                if (!pan.startsWith(FOOD_MARK) || !panFood(pan).equals(held)) continue;
                int room = max - panCount(pan);
                if (room <= 0) continue;
                int k = Stock.take(entity, accessor, held, Math.min(room, want - put));
                b.items.set(i, foodPan(held, panCount(pan) + k));
                put += k;
            }
            while (put < want && b.items.size() < WARMER_PANS) {
                int k = Stock.take(entity, accessor, held, Math.min(max, want - put));
                if (k <= 0) break;
                b.items.add(foodPan(held, k));
                put += k;
            }
            if (put == 0) return full ? "All four pans are full. Serve or take something out first." : null;
            sound(Sounds.layerSound("Burgeria_Bun_Top"), 0.9f);
            return put + "x " + Names.plain(held) + " goes into the warmer (" + b.items.size() + "/" + WARMER_PANS + " pans"
                    + (put < want ? ", the rest doesn't fit" : "") + ").";
        }
        if (held != null && !SpatulaInteraction.ITEM.equals(held))
            return Names.plain(held) + " can't be kept warm. Prepared foods only: burgers, grilled and fried food, soups and sauces.";
        Runtime prep = nearestPrep(world, rt.x, rt.y, rt.z);
        StationBlock pb = prep == null ? null : block(world, prep.x, prep.y, prep.z);
        if (pb != null && pb.items.size() >= 2) {
            if (full) return "All four pans are full. Serve or take something out first.";
            b.items.add(String.join(WARMER_SEP, pb.items));
            pb.clear();
            markDirty(world, prep.x, prep.y, prep.z);
            sound(Sounds.layerSound("Burgeria_Bun_Top"), 0.9f);
            return "The burger goes into the warmer (" + b.items.size() + "/" + WARMER_PANS + " pans).";
        }
        if (held == null && !b.items.isEmpty()) {
            String last = b.items.get(b.items.size() - 1);
            if (last.startsWith(FOOD_MARK)) {   // the whole pan comes out at once
                b.items.remove(b.items.size() - 1);
                String item = panFood(last);
                int n = panCount(last);
                Player.giveItem(new ItemStack(item, n), entity, accessor);
                return "Took " + n + "x " + Names.plain(item) + " out of the warmer (" + b.items.size() + "/" + WARMER_PANS + " pans).";
            }
            if (pb != null && pb.items.isEmpty()) {
                b.items.remove(b.items.size() - 1);
                for (String layer : last.split(java.util.regex.Pattern.quote(WARMER_SEP))) pb.add(layer);
                markDirty(world, prep.x, prep.y, prep.z);
                return "Put a burger back on the Prep Station (" + b.items.size() + "/" + WARMER_PANS + " pans left).";
            }
            return "Clear the Prep Station to take the last burger back out.";
        }
        if (pb == null)
            return "Hold a prepared food (a whole stack fits in a pan) to put it in, or build a burger on a Prep Station within "
                    + (int) data.stations().serveRange + " blocks.";
        return pb.items.isEmpty() ? "Build a burger on the Prep Station first (at least 2 layers), or hold a ready food."
                : "Finish the burger on the Prep Station first (at least 2 layers).";
    }

    /** A puff of steam over every pan that holds a burger. */
    private static void warmerSteam(Store<EntityStore> store, Runtime rt, StationBlock b) {
        for (int i = 0; i < Math.min(b.items.size(), WARMER_PANS); i++) {
            ItemDisplay.Placed p = place(rt, STEAM, WARMER_PAN[i][0], WARMER_STEAM_Y, WARMER_PAN[i][1], 1f);
            try {
                com.hypixel.hytale.server.core.universe.world.ParticleUtil.spawnParticleEffect(STEAM,
                        new Vector3d(p.x(), p.y(), p.z()), store);
            } catch (RuntimeException ignored) {
                return;   // no particle system (assets missing): the lids still show which pans are full
            }
        }
    }

    /** Burgers in Food Warmers within serveRange of x y z, each as (warmer runtime, pan index, layers). */
    private List<Object[]> warmerBurgers(World world, int x, int y, int z) {
        List<Object[]> out = new ArrayList<>();
        Map<Long, Runtime> stations = worlds.get(world.getName());
        if (stations == null) return out;
        double r2 = data.stations().serveRange * data.stations().serveRange;
        for (Runtime rt : stations.values()) {
            if (kind(world, rt) != Kind.WARMER) continue;
            double dx = rt.x - x, dy = rt.y - y, dz = rt.z - z;
            if (dx * dx + dy * dy + dz * dz > r2) continue;
            StationBlock b = block(world, rt.x, rt.y, rt.z);
            if (b == null) continue;
            for (int i = 0; i < b.items.size(); i++)
                if (!b.items.get(i).startsWith(FOOD_MARK))   // ready foods are not served as an order's burger (yet)
                    out.add(new Object[]{rt, i, List.of(b.items.get(i).split(java.util.regex.Pattern.quote(WARMER_SEP)))});
        }
        return out;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<String> warmerBurger(World world, int x, int y, int z, List<String> order) {
        List<String> best = List.of();
        double bs = -1;
        for (Object[] w : warmerBurgers(world, x, y, z)) {
            List<String> burger = (List<String>) w[2];
            double score = order.isEmpty() ? 0 : dev.burgeria.game.OrderLogic.scoreBuilt(burger, order, data);
            if (score > bs) {
                bs = score;
                best = burger;
            }
        }
        return best;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void takeWarmerBurger(World world, int x, int y, int z, List<String> burger) {
        for (Object[] w : warmerBurgers(world, x, y, z)) {
            if (!((List<String>) w[2]).equals(burger)) continue;
            Runtime rt = (Runtime) w[0];
            StationBlock b = block(world, rt.x, rt.y, rt.z);
            if (b == null) continue;
            b.items.remove((int) (Integer) w[1]);
            markDirty(world, rt.x, rt.y, rt.z);
            return;
        }
    }

    // ---------------------------------------------------------------------------------
    // Depot and Deployer (0.5.1, Create-style, our own; Orbitech rotation through the cog drive)
    // ---------------------------------------------------------------------------------
    static final String DEPLOYER_HEAD = "Burgeria_Deployer_Head";
    /** Top of the Depot's plate; the Deployer hand's finger tips at rest (model units, tools/glb_machines.py). */
    static final double DEPOT_TOP = 16, DEPLOYER_REST = 1;   // half a block (19-12-2026, was 11)
    /** How many of its one ingredient a Deployer holds. */
    static final int DEPLOYER_MAX = 64;

    /** The player's first Burger in the Making, hotbar first: the one Stock.take removes (to read its layers). */
    private static ItemStack heldStack(Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        for (ComponentType<EntityStore, ? extends com.hypixel.hytale.server.core.inventory.InventoryComponent> type
                : com.hypixel.hytale.server.core.inventory.InventoryComponent.HOTBAR_FIRST) {
            com.hypixel.hytale.server.core.inventory.InventoryComponent inv = accessor.getComponent(entity, type);
            com.hypixel.hytale.server.core.inventory.container.ItemContainer c = inv == null ? null : inv.getInventory();
            if (c == null) continue;
            for (short slot = 0; slot < c.getCapacity(); slot++) {
                ItemStack st = c.getItemStack(slot);
                if (st != null && !st.isEmpty() && BurgerBuild.ITEM.equals(st.getItemId())) return st;
            }
        }
        return null;
    }

    /** Held Burger in the Making onto an empty Prep Station or Depot: the burger's layers go back on the board. */
    private String putBuild(World world, int x, int y, int z, StationBlock b, Ref<EntityStore> entity,
                            ComponentAccessor<EntityStore> accessor) {
        if (!b.items.isEmpty()) return "Clear this first: a burger is already on it.";
        List<String> layers = BurgerBuild.layers(heldStack(entity, accessor));
        if (layers.isEmpty()) return "That burger has no layers.";
        if (!Stock.take(entity, accessor, BurgerBuild.ITEM)) return null;
        for (String l : layers) b.add(l);
        markDirty(world, x, y, z);
        sound(Sounds.layerSound("Burgeria_Bun_Top"), 1.1f);
        return "Put the " + layers.size() + "-layer burger down.";
    }

    /**
     * Depot: a platform that holds one burger (or one ingredient) for a Deployer above it, a Mechanical Arm, or the
     * counter (it serves from a Depot like from a Prep Station). Use with a burger layer: stack it on; with a Burger
     * in the Making: put it down; empty hand: pick it up (2+ layers as a Burger in the Making).
     */
    private String useDepot(World world, int x, int y, int z, StationBlock b, String held, int heldCount, Ref<EntityStore> entity,
                            ComponentAccessor<EntityStore> accessor) {
        if (BurgerBuild.ITEM.equals(held)) return putBuild(world, x, y, z, b, entity, accessor);
        if (held != null && data.isLayer(held)) {
            if (BurgerBuild.finished(b.items)) return "This burger is finished (top bun on). Pick it up or serve it.";
            return prepAdd(world, x, y, z, held, entity, accessor);
        }
        if (held != null) return depotPut(world, x, y, z, held, heldCount, entity, accessor);
        if (b.items.isEmpty()) {
            String took = depotTake(world, x, y, z, entity, accessor);
            return took != null ? took
                    : "Put a bun on the Depot (Use with it), any other item to keep it there, or let a Deployer above it start the burger.";
        }
        ItemStack out = b.items.size() >= 2 ? BurgerBuild.stack(b.items) : new ItemStack(b.items.get(0), 1);
        int n = b.items.size();
        b.clear();
        markDirty(world, x, y, z);
        Player.giveItem(out, entity, accessor);
        return n >= 2 ? "Picked up the " + n + "-layer burger." : "Picked up " + Names.plain(out.getItemId()) + ".";
    }

    // ---- Depot storage for loose items: a Hytale item container (its "slots"), so Orbitech's Magic Funnels can push
    // items onto the Depot and pull them off; an Orbitech Mechanical Press right above a Depot presses them ----
    static final String PRESS = "Orbitech_Bench_Mechanical_Press";

    private static com.hypixel.hytale.server.core.inventory.container.SimpleItemContainer depotSlots(World world, int x, int y, int z) {
        try {
            var c = BlockModule.getComponent(com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock.getComponentType(),
                    world, x, y, z);
            return c == null ? null : c.getItemContainer();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Any item that is not a burger layer: the whole held stack goes into the Depot's slots. */
    private String depotPut(World world, int x, int y, int z, String held, int heldCount, Ref<EntityStore> entity,
                            ComponentAccessor<EntityStore> accessor) {
        var slots = depotSlots(world, x, y, z);
        if (slots == null) return Names.plain(held) + " doesn't go here. Burger layers only (an old Depot: break and place it again).";
        int n = Math.max(1, heldCount);
        while (n > 0 && !slots.canAddItemStack(new ItemStack(held, n))) n--;
        if (n <= 0) return "The Depot is full. Take its items off first (empty hand).";
        int got = Stock.take(entity, accessor, held, n);
        if (got <= 0) return null;
        slots.addItemStack(new ItemStack(held, got));
        markDirty(world, x, y, z);
        sound(Sounds.PLACE, 1.2f);
        return "Put " + got + "x " + Names.plain(held) + " on the Depot.";
    }

    /** Empty hand on a Depot without a burger: everything in its slots into your hands; null when they are empty. */
    private String depotTake(World world, int x, int y, int z, Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        var slots = depotSlots(world, x, y, z);
        if (slots == null || slots.isEmpty()) return null;
        StringBuilder took = new StringBuilder();
        for (short i = 0; i < slots.getCapacity(); i++) {
            ItemStack st = slots.getItemStack(i);
            if (st == null || st.isEmpty()) continue;
            Player.giveItem(new ItemStack(st.getItemId(), st.getQuantity()), entity, accessor);
            if (took.length() > 0) took.append(", ");
            took.append(st.getQuantity()).append("x ").append(Names.plain(st.getItemId()));
            slots.removeItemStackFromSlot(i, st.getQuantity());
        }
        markDirty(world, x, y, z);
        return "Took " + took + " off the Depot.";
    }

    /** The Depot's stacks (two at most drawn), lying on its plate with their counts. */
    private void depotSlotsDisplay(List<ItemDisplay.Placed> out, Runtime rt) {
        int shown = 0;
        for (ItemStack st : rt.slotView) {
            if (shown >= 2) break;
            String item = st.getItemId();
            float sc = data.stations().fit(item, BURGER_W);
            ItemDisplay.Placed p = place(rt, item, shown == 0 ? 0 : 5, DEPOT_TOP, shown == 0 ? 0 : 5, sc);
            out.add(st.getQuantity() > 1 ? p.withLabel("x" + st.getQuantity()) : p);
            shown++;
        }
    }

    /** Copies what lies in the Depot's slots into rt.slotView (for the display). */
    private static void readSlots(Runtime rt, com.hypixel.hytale.server.core.inventory.container.SimpleItemContainer slots) {
        List<ItemStack> view = new ArrayList<>();
        if (slots != null)
            for (short i = 0; i < slots.getCapacity(); i++) {
                ItemStack st = slots.getItemStack(i);
                if (st != null && !st.isEmpty()) view.add(new ItemStack(st.getItemId(), st.getQuantity()));
            }
        boolean same = view.size() == rt.slotView.size();
        for (int i = 0; same && i < view.size(); i++)
            same = view.get(i).getItemId().equals(rt.slotView.get(i).getItemId())
                    && view.get(i).getQuantity() == rt.slotView.get(i).getQuantity();
        if (!same) rt.slotView = view;
    }

    private static final Map<String, com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe> PRESS_RECIPES =
            new ConcurrentHashMap<>();
    private static volatile boolean pressRecipesRead;

    /** Orbitech's Press recipe (bench "Press") that takes this one item, or null. */
    private static com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe pressRecipe(String item) {
        if (!pressRecipesRead) {
            for (var r : com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe.getAssetMap().getAssetMap().values()) {
                var benches = r.getBenchRequirement();
                var in = r.getInput();
                if (benches == null || in == null || in.length != 1 || in[0].getItemId() == null) continue;
                for (var bench : benches) {
                    if (bench != null && "Press".equals(bench.id)) {
                        PRESS_RECIPES.putIfAbsent(in[0].getItemId(), r);
                        break;
                    }
                }
            }
            pressRecipesRead = true;
        }
        return item == null ? null : PRESS_RECIPES.get(item);
    }

    /**
     * A Depot under a turning Orbitech Mechanical Press: the first stack with a Press recipe is pressed whole (raw
     * beef into raw patties...), like Create's press on a depot; the press plays its own down / up animation.
     */
    private void tickDepotPress(World world, Store<EntityStore> store, Runtime rt, long now) {
        var all = depotSlots(world, rt.x, rt.y, rt.z);
        readSlots(rt, all);   // funnels change the slots without telling us: keep the display up to date
        String above = Blocks.idAt(world, rt.x, rt.y + 1, rt.z);
        var slots = above != null && above.contains(PRESS) ? all : null;
        if (slots == null || Kinetic.speedAt(world, rt.x, rt.y + 1, rt.z) == 0f) {
            rt.pressAt = 0;
            return;
        }
        short slot = -1;
        com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe recipe = null;
        for (short i = 0; i < slots.getCapacity(); i++) {
            ItemStack st = slots.getItemStack(i);
            if (st == null || st.isEmpty()) continue;
            recipe = pressRecipe(st.getItemId());
            if (recipe != null) {
                slot = i;
                break;
            }
        }
        if (recipe == null) {
            rt.pressAt = 0;
            return;
        }
        ItemStack st = slots.getItemStack(slot);
        if (rt.pressAt == 0 || !st.getItemId().equals(rt.pressItem)) {   // the stamp starts to come down
            rt.pressItem = st.getItemId();
            rt.pressAt = now + (long) (Math.max(0.6f, Math.min(5f, recipe.getTimeSeconds())) * 1000);
            setBlockState(world, rt.x, rt.y + 1, rt.z, PRESS, "Processing");
            return;
        }
        if (now < rt.pressAt) return;
        rt.pressAt = 0;
        int need = Math.max(1, recipe.getInput()[0].getQuantity());
        int crafts = st.getQuantity() / need;
        if (crafts <= 0) return;
        var outs = recipe.getOutputs() != null && recipe.getOutputs().length > 0 ? recipe.getOutputs()
                : new com.hypixel.hytale.server.core.inventory.MaterialQuantity[]{recipe.getPrimaryOutput()};
        // press as many as the slots can take the results of (the whole stack when there is room)
        String input = st.getItemId();
        boolean done = false;
        for (int c = crafts; c > 0 && !done; c--) {
            slots.removeItemStackFromSlot(slot, c * need);
            boolean fits = true;
            for (var o : outs)
                if (o != null && o.getItemId() != null
                        && !slots.canAddItemStack(new ItemStack(o.getItemId(), Math.max(1, o.getQuantity()) * c))) fits = false;
            if (fits) {
                for (var o : outs)
                    if (o != null && o.getItemId() != null)
                        slots.addItemStack(new ItemStack(o.getItemId(), Math.max(1, o.getQuantity()) * c));
                done = true;
            } else {
                slots.addItemStack(new ItemStack(input, c * need));   // put them back, try fewer
            }
        }
        if (!done) return;   // no room for the results: wait until a funnel or a player takes some off
        readSlots(rt, slots);
        markDirty(world, rt.x, rt.y, rt.z);
        setBlockState(world, rt.x, rt.y + 1, rt.z, PRESS, "ProcessingCompleted");
        Sounds.at(store, Sounds.MACHINE_PRESS, rt.x + 0.5, rt.y + 1, rt.z + 0.5, 0.95f + (float) Math.random() * 0.1f);
    }

    /**
     * Deployer: load it with one burger layer (Use with a stack of it); while its cog turns it pushes its hand down
     * and adds that layer to what is under it: a Depot or Prep Station, or a bun / burger riding an Orbitech belt.
     * One layer per burger: it never puts its layer twice in a row, and nothing goes on after a top bun.
     * Empty hand: take the ingredient out. Tongs: its state.
     */
    private String useDeployer(World world, int x, int y, int z, StationBlock b, String held, int heldCount,
                               Ref<EntityStore> entity, ComponentAccessor<EntityStore> accessor) {
        if (TONGS.equals(held)) {
            float sp = Kinetic.speedAt(world, x, y, z);
            String under = Belts.isBelt(world, x, y - 1, z) ? "a belt" : depotBelow(world, x, y, z) != null ? "a Depot / Prep Station" : "nothing it can work on";
            return "Deployer - holds " + (b.items.isEmpty() ? "nothing" : b.items.size() + "x " + Names.plain(b.items.get(0)))
                    + ", under it: " + under + ", speed: " + speedText(sp);
        }
        if (held == null) {
            if (b.items.isEmpty()) return "Use (E) with a burger layer (a stack of one kind) to load the Deployer.";
            String ing = b.items.get(0);
            int n = b.items.size();
            b.clear();
            Player.giveItem(new ItemStack(ing, n), entity, accessor);
            return "Took " + n + "x " + Names.plain(ing) + " out of the Deployer.";
        }
        if (!data.isLayer(held)) return Names.plain(held) + " isn't a burger layer.";
        if (!b.items.isEmpty() && !b.items.get(0).equals(held))
            return "The Deployer holds " + Names.plain(b.items.get(0)) + ". Take it out with an empty hand first.";
        int room = DEPLOYER_MAX - b.items.size();
        if (room <= 0) return "The Deployer is full.";
        int got = Stock.take(entity, accessor, held, Math.max(1, Math.min(room, heldCount)));
        if (got <= 0) return null;
        for (int i = 0; i < got; i++) b.items.add(held);
        sound(Sounds.PLACE, 1.3f);
        return "Deployer loaded: " + b.items.size() + "x " + Names.plain(held) + ". Turn its cog to make it work.";
    }

    /** The Depot or Prep Station right under a Deployer, or null. */
    private Runtime depotBelow(World world, int x, int y, int z) {
        Map<Long, Runtime> stations = worlds.get(world.getName());
        if (stations == null) return null;
        Runtime r = stations.get(key(x, y - 1, z));
        if (r == null) return null;
        Kind k = kind(world, r);
        return k == Kind.DEPOT || k == Kind.PREP || k == Kind.EJECTOR ? r : null;
    }

    /** May layer ing go on this burger (by a Deployer)? */
    private boolean deployable(List<String> layers, String ing) {
        if (layers.size() >= data.stations().prepMaxLayers || BurgerBuild.finished(layers)) return false;
        return layers.isEmpty() || !layers.get(layers.size() - 1).equals(ing);
    }

    private void tickDeployer(World world, Store<EntityStore> store, Runtime rt, StationBlock b, long now) {
        long step = Kinetic.stepMs(Kinetic.speedAt(world, rt.x, rt.y, rt.z), 500);
        rt.nextArm = now + (step < 0 ? 500 : step);
        if (step < 0 || b.items.isEmpty()) return;
        String ing = b.items.get(0);
        boolean done = false;
        Runtime under = depotBelow(world, rt.x, rt.y, rt.z);
        if (under != null) {
            StationBlock d = block(world, under.x, under.y, under.z);
            if (d != null && deployable(d.items, ing)) {
                d.add(ing);
                markDirty(world, under.x, under.y, under.z);
                rt.deployTo = stackTop(d, stackBase(kind(world, under))) - 32;
                done = true;
            }
        } else if (Belts.isBelt(world, rt.x, rt.y - 1, rt.z)) {
            done = Belts.changeItemUnder(world, store, rt.x, rt.y - 1, rt.z, rt.x + 0.5, rt.z + 0.5, 0.3, s -> {
                if (s == null || s.isEmpty() || s.getQuantity() != 1) return null;
                List<String> layers = BurgerBuild.ITEM.equals(s.getItemId()) ? BurgerBuild.layers(s)
                        : data.isLayer(s.getItemId()) ? new ArrayList<>(List.of(s.getItemId())) : null;
                if (layers == null || layers.isEmpty() || !deployable(layers, ing)) return null;
                layers.add(ing);
                return BurgerBuild.stack(layers);
            });
            rt.deployTo = -24;   // the belt surface, about 8 units up in the block below
        }
        if (!done) return;
        b.items.remove(b.items.size() - 1);
        markDirty(world, rt.x, rt.y, rt.z);
        rt.armSwingStart = now;
        rt.armSwingMs = Math.max(400, Math.min(900, step - 50));
        Sounds.at(store, Sounds.MACHINE_PISTON, rt.x + 0.5, rt.y + 0.3, rt.z + 0.5, 0.95f + (float) Math.random() * 0.1f);
        Sounds.at(store, Sounds.layerSound(ing), rt.x + 0.5, rt.y - 0.3, rt.z + 0.5, 1.1f);
    }

    private Runtime nearestPrep(World world, int x, int y, int z) {
        Map<Long, Runtime> stations = worlds.get(world.getName());
        if (stations == null) return null;
        double range = data.stations().serveRange;
        Runtime best = null;
        double bd = range * range;
        for (Runtime rt : stations.values()) {
            Kind k = kind(world, rt);
            if (k != Kind.PREP && k != Kind.DEPOT) continue;   // a Depot holds a burger like a Prep Station
            double dx = rt.x - x, dy = rt.y - y, dz = rt.z - z;
            double d = dx * dx + dy * dy + dz * dz;
            if (d <= bd) {
                StationBlock b = block(world, rt.x, rt.y, rt.z);
                if (b == null) continue;
                // prefer a station that has a burger on it
                if (best != null && b.items.isEmpty()) continue;
                bd = d;
                best = rt;
            }
        }
        return best;
    }

    /** How far from a prep station / counter a Pickup Counter counts (blocks). */
    public static final double PICKUP_RANGE = 16;

    @Override
    public List<int[]> pickupsNear(World world, int x, int y, int z, double range) {
        Map<Long, Runtime> stations = worlds.get(world.getName());
        if (stations == null) return List.of();
        List<int[]> out = new ArrayList<>();
        for (Runtime rt : stations.values()) {
            if (kind(world, rt) != Kind.PICKUP) continue;
            double dx = rt.x - x, dy = rt.y - y, dz = rt.z - z;
            if (dx * dx + dy * dy + dz * dz <= range * range) out.add(new int[]{rt.x, rt.y, rt.z});
        }
        return out;
    }

    @Override
    public List<String> pickupItems(World world, int x, int y, int z) {
        StationBlock b = block(world, x, y, z);
        return b == null ? List.of() : List.copyOf(b.items);
    }

    @Override
    public boolean fillPickup(World world, int x, int y, int z, List<String> items) {
        StationBlock b = block(world, x, y, z);
        if (b == null || !b.items.isEmpty() || kind(world, runtime(world, x, y, z)) != Kind.PICKUP) return false;
        for (String it : items) b.add(it);
        markDirty(world, x, y, z);
        return true;
    }

    @Override
    public void clearPickup(World world, int x, int y, int z) {
        StationBlock b = block(world, x, y, z);
        if (b == null) return;
        b.clear();
        markDirty(world, x, y, z);
    }

    @Override
    public List<String> plateNear(World world, int x, int y, int z) {
        Runtime rt = nearestPrep(world, x, y, z);
        StationBlock b = rt == null ? null : block(world, rt.x, rt.y, rt.z);
        return b == null ? List.of() : List.copyOf(b.items);
    }

    @Override
    public void clearPlateNear(World world, int x, int y, int z) {
        Runtime rt = nearestPrep(world, x, y, z);
        StationBlock b = rt == null ? null : block(world, rt.x, rt.y, rt.z);
        if (b == null) return;
        b.clear();
        markDirty(world, rt.x, rt.y, rt.z);
    }

    /** Remove every display entity (plugin shutdown). */
    // ---------------------------------------------------------------------------------
    // Kitchen machines (0.5.2, ideas from Create, all our own): Conveyor Grill, sauces (Sauce Basin + Sauce Mixer +
    // Trork Burner, Sauce Tank + Sauce Spout), Burger Ejector, Order Board, Order Number, Desk Bell
    // ---------------------------------------------------------------------------------
    static final String WHISK = "Burgeria_Mixer_Whisk", EJECTOR_PLATE = "Burgeria_Ejector_Plate", TICKET = "Burgeria_Order_Ticket";
    /** The whisk hangs from the mixer into the basin below: its tip (the model's bottom) this far under the mixer. */
    static final double WHISK_Y = -27;
    static final int BASIN_MAX = 4, TANK_MAX = 256;
    /** Model units: the basin's floor, the Ejector's deck (its plate lies on it) and the plate's top (the burger). */
    static final double BASIN_FLOOR = 4, EJECTOR_DECK = 22, EJECTOR_PLATE_TOP = 23.8;
    /** How far (blocks) the Ejector throws: to a Food Warmer with a free pan first, else an empty Depot / Prep Station. */
    static final double EJECT_RANGE = 6;
    static final long EJECT_MS = 800, SQUIRT_MS = 450;

    private Runtime stationAt(World world, int x, int y, int z, Kind want) {
        Map<Long, Runtime> stations = worlds.get(world.getName());
        Runtime r = stations == null ? null : stations.get(key(x, y, z));
        return r != null && kind(world, r) == want ? r : null;
    }

    private static boolean isBlock(World world, int x, int y, int z, String id) {
        String at = Blocks.idAt(world, x, y, z);
        return at != null && at.contains(id);
    }

    /** Where a burger stack starts on a station that holds one (model units). */
    private static double stackBase(Kind k) {
        return k == Kind.DEPOT ? DEPOT_TOP : k == Kind.EJECTOR ? EJECTOR_PLATE_TOP - SINK : PREP_BOARD_TOP - SINK;
    }

    /** Props moving smoothly (the 40 ms fast tick): a turning whisk, a flying burger, a falling blob of sauce. */
    private static boolean animating(Runtime rt) {
        return (rt.kind == Kind.MIXER && rt.spinning) || rt.ejectLayers != null
                || (rt.kind == Kind.BURNER && !Float.isNaN(rt.armRest) && Math.abs(Math.IEEEremainder(rt.armTo - rt.armRest, 2 * Math.PI)) > 0.01)
                || (rt.kind == Kind.SPOUT && rt.armCarry != null && System.currentTimeMillis() - rt.armSwingStart < SQUIRT_MS);
    }

    /** The cooked version of a raw food (grill first, then fryer), or null. */
    private String cookedVersion(String item) {
        BurgeriaData.Grill g = data.stations().grill.get(item);
        if (g == null) g = data.stations().fryer.get(item);
        return g == null ? null : g.output();
    }

    private String underText(World world, int x, int y, int z) {
        return Belts.isBelt(world, x, y - 1, z) ? "a belt" : depotBelow(world, x, y, z) != null ? "a Depot / Prep Station / Ejector" : "nothing it can work on";
    }

    // ---- Conveyor Grill ---------------------------------------------------------------

    private String useGrillHood(World world, int x, int y, int z) {
        return "Conveyor Grill - under it: " + underText(world, x, y, z) + ", speed: " + speedText(Kinetic.speedAt(world, x, y, z))
                + ". While its cog turns it grills (and fries) the raw food passing under it, one at a time.";
    }

    /** One blast of hot air: the first raw food under the hood (an item on the belt, or a layer of a burger) is cooked. */
    private void tickGrillHood(World world, Store<EntityStore> store, Runtime rt, long now) {
        long step = Kinetic.stepMs(Kinetic.speedAt(world, rt.x, rt.y, rt.z), 400);
        rt.nextArm = now + (step < 0 ? 500 : step);
        if (step < 0) return;
        boolean done = false;
        Runtime under = depotBelow(world, rt.x, rt.y, rt.z);
        if (under != null) {
            StationBlock d = block(world, under.x, under.y, under.z);
            for (int i = 0; d != null && i < d.items.size(); i++) {
                String c = cookedVersion(d.items.get(i));
                if (c == null) continue;
                d.items.set(i, c);
                markDirty(world, under.x, under.y, under.z);
                done = true;
                break;
            }
        } else if (Belts.isBelt(world, rt.x, rt.y - 1, rt.z)) {
            done = Belts.changeItemUnder(world, store, rt.x, rt.y - 1, rt.z, rt.x + 0.5, rt.z + 0.5, 0.45, s -> {
                if (s == null || s.isEmpty()) return null;
                if (BurgerBuild.ITEM.equals(s.getItemId())) {
                    List<String> layers = new ArrayList<>(BurgerBuild.layers(s));
                    for (int i = 0; i < layers.size(); i++) {
                        String c = cookedVersion(layers.get(i));
                        if (c == null) continue;
                        layers.set(i, c);
                        return BurgerBuild.stack(layers);
                    }
                    return null;
                }
                String c = cookedVersion(s.getItemId());
                return c == null ? null : new ItemStack(c, s.getQuantity());
            });
        }
        if (done) Sounds.at(store, Sounds.SIZZLE, rt.x + 0.5, rt.y - 0.3, rt.z + 0.5, 1f + (float) Math.random() * 0.2f);
    }

    // ---- Sauce Basin, Sauce Mixer, Trork Burner ----------------------------------------

    private boolean basinDone(StationBlock b) {
        return b != null && !b.items.isEmpty() && data.stations().sauceOutput(b.items.get(0));
    }

    private String sauceList() {
        List<String> names = new ArrayList<>();
        for (BurgeriaData.Sauce r : data.stations().sauces) names.add(Names.plain(r.output()));
        return String.join(", ", names);
    }

    /**
     * Sauce Basin: holds up to 4 ingredients. A Sauce Mixer above it that turns stirs them into a sauce (the cooked
     * sauces also need a Trork Burner under it, BBQ Sauce a superheated one). The sauce runs into a Sauce Tank next to the basin, or you take it out.
     */
    private String useBasin(World world, Runtime rt, StationBlock b, String held, Ref<EntityStore> entity,
                            ComponentAccessor<EntityStore> accessor) {
        BurgeriaData.Stations st = data.stations();
        if (TONGS.equals(held)) return basinStatus(world, rt, b);
        if (held == null) {
            if (b.items.isEmpty()) return "Put sauce ingredients in (Use with them). Sauces: " + sauceList() + ". Tongs: what it makes.";
            String first = b.items.get(0);
            int n = b.items.size();
            boolean done = basinDone(b);
            if (done) Player.giveItem(new ItemStack(first, n), entity, accessor);
            else for (String it : b.items) Player.giveItem(new ItemStack(it, 1), entity, accessor);
            b.clear();
            markDirty(world, rt.x, rt.y, rt.z);
            return done ? "Took " + n + "x " + Names.plain(first) + " out of the basin." : "Took the " + n + " ingredient(s) back out.";
        }
        if (!st.sauceIngredient(held)) return Names.plain(held) + " isn't a sauce ingredient. Sauces: " + sauceList() + ".";
        if (basinDone(b)) return "Take the " + Names.plain(b.items.get(0)) + " out first (empty hand), or put a Sauce Tank next to the basin.";
        if (b.items.size() >= BASIN_MAX) return "The basin is full (" + BASIN_MAX + " ingredients).";
        if (!Stock.take(entity, accessor, held)) return null;
        b.add(held);
        b.setProgress(0, 0);
        markDirty(world, rt.x, rt.y, rt.z);
        sound(Sounds.ADD_FOOD, 1f);
        BurgeriaData.Sauce r = st.sauceRecipe(b.items);
        return "In the basin: " + b.items.size() + " ingredient(s)" + (r == null ? "." : ": makes " + r.qty() + "x " + Names.plain(r.output())
                + " once a Sauce Mixer above it turns" + (r.heat() > 0 ? " (and a Kitchen Stove or a fire heats it from below)." : "."));
    }

    private String basinStatus(World world, Runtime rt, StationBlock b) {
        BurgeriaData.Sauce r = data.stations().sauceRecipe(b.items);
        boolean mixer = isBlock(world, rt.x, rt.y + 1, rt.z, "Burgeria_Sauce_Mixer");
        int heat = burnerHeat(world, rt.x, rt.y - 1, rt.z);
        String what = b.items.isEmpty() ? "empty" : basinDone(b) ? b.items.size() + "x " + Names.plain(b.items.get(0)) + " ready"
                : r == null ? "these ingredients make no sauce" : "makes " + Names.plain(r.output()) + " (" + (int) (100 * b.progress(0) / r.seconds()) + "%)"
                + (r.heat() > heat ? ", needs a Kitchen Stove or a fire under it" : "");
        return "Sauce Basin - " + what + "; mixer: " + (mixer ? speedText(Kinetic.speedAt(world, rt.x, rt.y + 1, rt.z)) : "none above it")
                + "; burner: " + (heat == 2 ? "superheated" : heat == 1 ? "lit" : "none") + ".";
    }

    private void tickBasin(World world, Store<EntityStore> store, Runtime rt, StationBlock b, double dt, long now) {
        if (b == null || b.items.isEmpty()) return;
        if (basinDone(b)) {
            drainBasin(world, rt, b);
            return;
        }
        BurgeriaData.Sauce r = data.stations().sauceRecipe(b.items);
        if (r == null || !isBlock(world, rt.x, rt.y + 1, rt.z, "Burgeria_Sauce_Mixer")) return;
        float sp = Math.abs(Kinetic.speedAt(world, rt.x, rt.y + 1, rt.z));
        int heat = burnerHeat(world, rt.x, rt.y - 1, rt.z);
        if (sp < 0.5f || r.heat() > heat) return;
        double t = b.progress(0) + dt * Math.max(0.5, Math.min(4, sp / 32.0)) * (heat == 2 ? 1.5 : 1);
        if (t >= r.seconds()) {
            b.clear();
            for (int i = 0; i < r.qty(); i++) b.add(r.output());
            markDirty(world, rt.x, rt.y, rt.z);
            Sounds.at(store, Sounds.TIMER_DONE, rt.x + 0.5, rt.y + 1, rt.z + 0.5, 1.2f);
            return;
        }
        b.setProgress(0, t);
        if (now >= rt.nextSound) {
            Sounds.at(store, r.heat() > 0 ? Sounds.BOIL : Sounds.BOIL_SOUP, rt.x + 0.5, rt.y + 0.5, rt.z + 0.5, 1.3f);
            rt.nextSound = now + 1800 + (long) (Math.random() * 1500);
        }
    }

    /** A finished sauce runs into a Sauce Tank beside the basin (holding nothing or the same sauce). */
    private void drainBasin(World world, Runtime rt, StationBlock b) {
        String sauce = b.items.get(0);
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            Runtime t = stationAt(world, rt.x + d[0], rt.y, rt.z + d[1], Kind.TANK);
            StationBlock tb = t == null ? null : block(world, t.x, t.y, t.z);
            if (tb == null) continue;
            int have = tankCount(tb);
            if (have > 0 && !tb.items.get(0).equals(sauce)) continue;
            int n = Math.min(b.items.size(), TANK_MAX - have);
            if (n <= 0) continue;
            setTank(tb, sauce, have + n);
            for (int i = 0; i < n; i++) b.remove(b.items.size() - 1);
            markDirty(world, t.x, t.y, t.z);
            markDirty(world, rt.x, rt.y, rt.z);
            return;
        }
    }

    private void basinDisplay(List<ItemDisplay.Placed> out, Runtime rt, StationBlock b) {
        if (b.items.isEmpty()) return;
        BurgeriaData.Stations st = data.stations();
        if (basinDone(b)) {   // the sauce lies in the basin
            ItemDisplay.Placed p = place(rt, b.items.get(0), 0, BASIN_FLOOR + 1 - SINK, 0, 1f);
            out.add(b.items.size() > 1 ? p.withLabel("x" + b.items.size()) : p);
            return;
        }
        Map<String, Integer> kinds = new java.util.LinkedHashMap<>();
        for (String it : b.items) kinds.merge(it, 1, Integer::sum);
        int i = 0;
        for (Map.Entry<String, Integer> k : kinds.entrySet()) {
            double a = i++ * Math.PI * 2 / kinds.size();
            double r = kinds.size() == 1 ? 0 : 4;
            ItemDisplay.Placed p = place(rt, k.getKey(), Math.cos(a) * r, BASIN_FLOOR - SINK + st.layerLift(k.getKey()) * 32, Math.sin(a) * r, 1f);
            out.add(k.getValue() > 1 ? p.withLabel("x" + k.getValue()) : p);
        }
    }

    private String useMixer(World world, int x, int y, int z) {
        boolean basin = isBlock(world, x, y - 1, z, "Burgeria_Sauce_Basin");
        return "Sauce Mixer - speed: " + speedText(Kinetic.speedAt(world, x, y, z)) + (basin ? ", stirs the Sauce Basin under it."
                : ". Put a Sauce Basin right under it.");
    }

    /** Turns the whisk with the mixer's speed (and its direction). */
    private void spinWhisk(World world, Runtime rt, long now) {
        float sp = Kinetic.speedAt(world, rt.x, rt.y, rt.z);
        rt.spinning = Math.abs(sp) >= 0.5f;
        double dt = rt.lastSpin == 0 ? 0 : Math.min(0.25, (now - rt.lastSpin) / 1000.0);
        rt.lastSpin = now;
        if (rt.spinning) rt.spin = (float) ((rt.spin + Math.signum(sp) * dt * Math.min(14, Math.abs(sp) / 6.0)) % (Math.PI * 2));
    }

    static final String TRORK_HEAD = "Burgeria_Trork_Head", TRORK_HEAD_SUPER = "Burgeria_Trork_Head_Super", SPICES = "Ingredient_Spices";
    /** Seconds of superheat one Spices gives a Trork Burner, and the most it keeps. */
    static final double SUPERHEAT_PER_SPICE = 60, SUPERHEAT_MAX = 300;
    /** Where the Trork's head sits: on the embers in the bowl (model units, tools/glb_kitchen_tech.py). */
    static final double TRORK_HEAD_Y = 11.2;

    /** The heat of the block at x y z under a Sauce Basin: 2 for anything hot (a Kitchen Stove, a campfire, a furnace,
     *  Orbitech's Fire Mixer), else 0. The Trork Burner that heated it before was removed (19-12-2026). */
    private int burnerHeat(World world, int x, int y, int z) {
        String id = Blocks.idAt(world, x, y, z);
        if (id == null) return 0;
        return data.stations().heatSources.contains(id) || id.contains("Stove") || id.contains("Campfire") || id.contains("Furnace") || id.contains("Fire_Mixer") ? 2 : 0;
    }

    private String useBurner(World world, Runtime rt, StationBlock b, String held, int heldCount, Ref<EntityStore> entity,
                             ComponentAccessor<EntityStore> accessor) {
        if (SPICES.equals(held)) {
            int room = (int) Math.ceil((SUPERHEAT_MAX - b.progress(0)) / SUPERHEAT_PER_SPICE);
            if (room <= 0) return "The Trork is as hot as it gets.";
            int got = Stock.take(entity, accessor, held, Math.max(1, Math.min(room, Math.min(heldCount, 1))));
            if (got <= 0) return null;
            b.setProgress(0, Math.min(SUPERHEAT_MAX, b.progress(0) + got * SUPERHEAT_PER_SPICE));
            markDirty(world, rt.x, rt.y, rt.z);
            setBurnerState(world, rt, true);
            sound(Sounds.SIZZLE, 0.7f);
            return "The Trork eats the spices and burns blue: superheated for " + (int) b.progress(0) + " seconds.";
        }
        boolean basin = isBlock(world, rt.x, rt.y + 1, rt.z, "Burgeria_Sauce_Basin");
        String heat = b.progress(0) > 0 ? "superheated (" + (int) b.progress(0) + " s left)" : "lit";
        return "Trork Burner - " + heat + (basin ? ", heats the Sauce Basin above it." : ". Put a Sauce Basin on top of it.")
                + " Feed it Spices to superheat it (for BBQ Sauce).";
    }

    /** How far (blocks) the Trork watches players, and how much of the way it turns each 40 ms. */
    static final double TRORK_LOOK_RANGE = 10, TRORK_TURN = 0.18;

    /** The yaw that turns the Trork's face (+Z) toward the nearest player in range; its current aim when nobody is. */
    private float trorkLook(World world, Store<EntityStore> store, Runtime rt) {
        if (Float.isNaN(rt.armRest)) rt.armRest = rt.armTo = 0f;
        double cx = rt.x + 0.5, cz = rt.z + 0.5, best = TRORK_LOOK_RANGE * TRORK_LOOK_RANGE;
        Double dx = null, dz = null;
        for (PlayerRef p : world.getPlayerRefs()) {
            Ref<EntityStore> r = p.getReference();
            if (r == null || !r.isValid()) continue;
            TransformComponent tf = store.getComponent(r, TransformComponent.getComponentType());
            if (tf == null) continue;
            Vector3d pos = tf.getPosition();
            double ex = pos.x - cx, ez = pos.z - cz, d = ex * ex + (pos.y - rt.y) * (pos.y - rt.y) + ez * ez;
            if (d < best && ex * ex + ez * ez > 0.01) {
                best = d;
                dx = ex;
                dz = ez;
            }
        }
        return dx == null ? rt.armTo : (float) Math.atan2(YAW_SIGN * dx, dz);
    }

    /** Turns the Trork's head a step toward where it looks (smooth, the short way round). */
    private static void turnTrork(Runtime rt) {
        if (Float.isNaN(rt.armRest)) return;
        float d = (float) Math.IEEEremainder(rt.armTo - rt.armRest, 2 * Math.PI);
        rt.armRest = Math.abs(d) < 0.01 ? rt.armTo : lerpYaw(rt.armRest, rt.armTo, TRORK_TURN);
    }

    /** Counts the superheat down; back to the normal (green, campfire) look when it runs out. */
    private void tickBurner(World world, Runtime rt, StationBlock b, double dt) {
        if (b == null) return;
        double left = b.progress(0);
        boolean hot = left > 0;
        if (hot) {
            left = Math.max(0, left - dt);
            b.setProgress(0, left);
            if (left == 0) markDirty(world, rt.x, rt.y, rt.z);
        }
        if (rt.lit != (left > 0)) setBurnerState(world, rt, left > 0);
    }

    /** The block's look: state "Super" (Hytale's blue fire) or "Lit" (a small campfire). */
    private void setBurnerState(World world, Runtime rt, boolean superheated) {
        rt.lit = superheated;
        setBlockState(world, rt.x, rt.y, rt.z, "Burgeria_Trork_Burner", superheated ? "Super" : "Lit");
    }

    // ---- Sauce Tank and Sauce Spout --------------------------------------------------

    /** A tank keeps its sauce as items[0] and how many as progress(0). */
    private static int tankCount(StationBlock b) {
        return b == null || b.items.isEmpty() ? 0 : (int) Math.round(b.progress(0));
    }

    private static void setTank(StationBlock b, String sauce, int n) {
        b.clear();
        if (n <= 0) return;
        b.add(sauce);
        b.setProgress(0, n);
    }

    private String useTank(World world, int x, int y, int z, StationBlock b, String held, int heldCount, Ref<EntityStore> entity,
                           ComponentAccessor<EntityStore> accessor) {
        int have = tankCount(b);
        String sauce = have > 0 ? b.items.get(0) : null;
        if (TONGS.equals(held))
            return "Sauce Tank - " + (have == 0 ? "empty" : have + "x " + Names.plain(sauce)) + " (" + TANK_MAX + " max). A Sauce Spout under it puts it on burgers.";
        if (held == null) {
            if (have == 0) return "The tank is empty. Use with a sauce to fill it, or put it next to a Sauce Basin.";
            int n = Math.min(25, have);
            setTank(b, sauce, have - n);
            markDirty(world, x, y, z);
            Player.giveItem(new ItemStack(sauce, n), entity, accessor);
            return "Took " + n + "x " + Names.plain(sauce) + " (" + (have - n) + " left).";
        }
        if (!data.stations().sauceOutput(held)) return Names.plain(held) + " doesn't go in a Sauce Tank. Sauces from the Sauce Basin only.";
        if (sauce != null && !sauce.equals(held)) return "The tank holds " + Names.plain(sauce) + ". Empty it first.";
        int room = TANK_MAX - have;
        if (room <= 0) return "The tank is full.";
        int got = Stock.take(entity, accessor, held, Math.max(1, Math.min(room, heldCount)));
        if (got <= 0) return null;
        setTank(b, held, have + got);
        markDirty(world, x, y, z);
        sound(Sounds.BOIL_SOUP, 1.5f);
        return "Sauce Tank: " + (have + got) + "x " + Names.plain(held) + ".";
    }

    private String useSpout(World world, int x, int y, int z) {
        Runtime t = stationAt(world, x, y + 1, z, Kind.TANK);
        StationBlock tb = t == null ? null : block(world, t.x, t.y, t.z);
        return "Sauce Spout - tank above: " + (tb == null ? "none" : tankCount(tb) == 0 ? "empty" : tankCount(tb) + "x " + Names.plain(tb.items.get(0)))
                + ", under it: " + underText(world, x, y, z) + ". It puts one sauce layer on every burger under it.";
    }

    private void tickSpout(World world, Store<EntityStore> store, Runtime rt, long now) {
        rt.nextArm = now + 900;
        Runtime t = stationAt(world, rt.x, rt.y + 1, rt.z, Kind.TANK);
        StationBlock tb = t == null ? null : block(world, t.x, t.y, t.z);
        if (tankCount(tb) <= 0) return;
        String sauce = tb.items.get(0);
        boolean done = false;
        Runtime under = depotBelow(world, rt.x, rt.y, rt.z);
        if (under != null) {
            StationBlock d = block(world, under.x, under.y, under.z);
            if (d != null && !d.items.isEmpty() && deployable(d.items, sauce)) {   // sauce goes on a bun, never first
                d.add(sauce);
                markDirty(world, under.x, under.y, under.z);
                rt.deployTo = stackTop(d, stackBase(kind(world, under))) - 32;
                done = true;
            }
        } else if (Belts.isBelt(world, rt.x, rt.y - 1, rt.z)) {
            done = Belts.changeItemUnder(world, store, rt.x, rt.y - 1, rt.z, rt.x + 0.5, rt.z + 0.5, 0.3, s -> {
                if (s == null || s.isEmpty() || s.getQuantity() != 1) return null;
                List<String> layers = BurgerBuild.ITEM.equals(s.getItemId()) ? new ArrayList<>(BurgerBuild.layers(s))
                        : data.isLayer(s.getItemId()) ? new ArrayList<>(List.of(s.getItemId())) : null;
                if (layers == null || layers.isEmpty() || !deployable(layers, sauce)) return null;
                layers.add(sauce);
                return BurgerBuild.stack(layers);
            });
            rt.deployTo = -24;
        }
        if (!done) return;
        setTank(tb, sauce, tankCount(tb) - 1);
        markDirty(world, t.x, t.y, t.z);
        rt.armCarry = sauce;
        rt.armSwingStart = now;
        Sounds.at(store, Sounds.MACHINE_GRIP, rt.x + 0.5, rt.y + 0.3, rt.z + 0.5, 0.75f);
        Sounds.at(store, Sounds.layerSound(sauce), rt.x + 0.5, rt.y - 0.3, rt.z + 0.5, 1.3f);
    }

    // ---- Burger Ejector ----------------------------------------------------------------

    private String useEjector(World world, int x, int y, int z, StationBlock b, String held, int heldCount, Ref<EntityStore> entity,
                              ComponentAccessor<EntityStore> accessor) {
        Runtime rt = runtime(world, x, y, z);
        if (TONGS.equals(held)) {
            Runtime t = ejectTarget(world, rt);
            return "Burger Ejector - holds " + (b.items.isEmpty() ? "nothing" : b.items.size() + " layers") + ", speed: "
                    + speedText(Kinetic.speedAt(world, x, y, z)) + ", throws to: " + (t == null ? "nothing (no Food Warmer with a free pan or empty Depot / Prep Station within "
                    + (int) EJECT_RANGE + " blocks)" : Names.plain(String.valueOf(t.blockId)) + " at " + t.x + " " + t.y + " " + t.z) + ".";
        }
        if (rt.ejectLayers != null) return "Wait: a burger is flying.";
        return useDepot(world, x, y, z, b, held, heldCount, entity, accessor);
    }

    /** Where the Ejector throws: the nearest Food Warmer with a free pan, else the nearest empty Depot / Prep Station. */
    private Runtime ejectTarget(World world, Runtime from) {
        Map<Long, Runtime> stations = worlds.get(world.getName());
        if (stations == null) return null;
        Runtime best = null;
        double bd = Double.MAX_VALUE;
        boolean bestWarmer = false;
        for (Runtime r : stations.values()) {
            if (r == from) continue;
            Kind k = kind(world, r);
            boolean warmer = k == Kind.WARMER;
            if (!warmer && k != Kind.PREP && k != Kind.DEPOT) continue;
            double dx = r.x - from.x, dy = r.y - from.y, dz = r.z - from.z, d = dx * dx + dy * dy + dz * dz;
            if (d > EJECT_RANGE * EJECT_RANGE || (bestWarmer && !warmer)) continue;
            if (!(warmer && !bestWarmer) && d >= bd) continue;
            StationBlock b = block(world, r.x, r.y, r.z);
            if (b == null || (warmer ? b.items.size() >= WARMER_PANS : !b.items.isEmpty())) continue;
            best = r;
            bd = d;
            bestWarmer = warmer;
        }
        return best;
    }

    /** While its cog turns, a finished burger (top bun on) on the plate is thrown to a warmer or a free station. */
    private void tickEjector(World world, Store<EntityStore> store, Runtime rt, StationBlock b, long now) {
        if (rt.ejectLayers != null) {
            if (now - rt.ejectStart >= EJECT_MS) landBurger(world, store, rt, b);
            return;
        }
        if (b == null || now < rt.nextArm) return;
        long step = Kinetic.stepMs(Kinetic.speedAt(world, rt.x, rt.y, rt.z), 600);
        rt.nextArm = now + (step < 0 ? 500 : step);
        if (step < 0 || b.items.size() < 2 || !BurgerBuild.finished(b.items)) return;
        Runtime t = ejectTarget(world, rt);
        if (t == null) return;
        rt.ejectLayers = new ArrayList<>(b.items);
        rt.ejectTarget = new int[]{t.x, t.y, t.z};
        rt.ejectStart = now;
        b.clear();
        markDirty(world, rt.x, rt.y, rt.z);
        Sounds.at(store, Sounds.MACHINE_EJECT, rt.x + 0.5, rt.y + 0.6, rt.z + 0.5, 0.95f + (float) Math.random() * 0.1f);
    }

    private void landBurger(World world, Store<EntityStore> store, Runtime rt, StationBlock b) {
        List<String> layers = rt.ejectLayers;
        int[] p = rt.ejectTarget;
        rt.ejectLayers = null;
        rt.ejectTarget = null;
        Map<Long, Runtime> stations = worlds.get(world.getName());
        Runtime t = stations == null || p == null ? null : stations.get(key(p[0], p[1], p[2]));
        StationBlock tb = t == null ? null : block(world, t.x, t.y, t.z);
        Kind k = t == null ? null : kind(world, t);
        boolean ok = false;
        if (tb != null && k == Kind.WARMER && tb.items.size() < WARMER_PANS) {
            tb.items.add(String.join(WARMER_SEP, layers));
            ok = true;
        } else if (tb != null && (k == Kind.PREP || k == Kind.DEPOT) && tb.items.isEmpty()) {
            for (String l : layers) tb.add(l);
            ok = true;
        }
        if (ok) {
            markDirty(world, t.x, t.y, t.z);
            Sounds.at(store, Sounds.layerSound("Burgeria_Bun_Top"), t.x + 0.5, t.y + 1, t.z + 0.5, 0.9f);
        } else if (b != null) {   // the target filled up meanwhile: the burger lands back on the plate
            for (String l : layers) b.add(l);
            markDirty(world, rt.x, rt.y, rt.z);
        }
    }

    private void ejectorDisplay(List<ItemDisplay.Placed> out, Runtime rt, StationBlock b) {
        long t = System.currentTimeMillis() - rt.ejectStart;
        boolean flying = rt.ejectLayers != null && rt.ejectTarget != null;
        double kick = flying && t < 250 ? Math.sin(Math.PI * t / 250.0) * 6 : 0;   // the plate kicks up
        out.add(place(rt, EJECTOR_PLATE, 0, EJECTOR_DECK + kick, 0, 1f));
        if (!flying) {
            stackDisplay(out, rt, b, EJECTOR_PLATE_TOP - SINK);
            return;
        }
        // the packed burger flies in an arc to its target, turning once
        double f = Math.min(1, (double) t / EJECT_MS);
        double sx = rt.x + 0.5, sy = rt.y + EJECTOR_PLATE_TOP / 32.0, sz = rt.z + 0.5;
        double ex = rt.ejectTarget[0] + 0.5, ey = rt.ejectTarget[1] + 1.05, ez = rt.ejectTarget[2] + 0.5;
        double arc = 1.2 + 0.15 * Math.hypot(ex - sx, ez - sz);
        out.add(new ItemDisplay.Placed(BURGER, sx + (ex - sx) * f, sy + (ey - sy) * f + 4 * arc * f * (1 - f), sz + (ez - sz) * f,
                (float) (f * Math.PI * 2), 1f));
    }

    // ---- Order Board, Order Number, Desk Bell ------------------------------------------

    private List<CounterManager.OpenOrder> ordersNear(World world, int x, int y, int z) {
        return counters == null ? null : counters.ordersNear(world, x + 0.5, y + 0.5, z + 0.5, data.stations().kitchenRange);
    }

    private static String orderText(CounterManager.OpenOrder o) {
        if (!o.taken()) return String.format("#%05d", o.number()) + " " + o.customer() + ": ordering...";
        List<String> names = new ArrayList<>();
        for (String i : o.order()) names.add(Names.plain(i));
        String s = String.format("#%05d", o.number()) + " " + o.customer() + ": " + String.join(", ", names);
        return s.length() > 70 ? s.substring(0, 67) + "..." : s;
    }

    /** Order Board: every order of the nearest counter (it shows them one by one); Order Number: the order being made. */
    private List<String> boardLines(World world, Runtime rt, Kind kind) {
        List<CounterManager.OpenOrder> orders = ordersNear(world, rt.x, rt.y, rt.z);
        if (kind == Kind.ORDER_NO) {
            if (orders != null) for (CounterManager.OpenOrder o : orders) if (o.taken()) return List.of("Now serving " + String.format("#%05d", o.number()));
            return List.of();
        }
        if (orders == null) return List.of("No counter near");
        if (orders.isEmpty()) return List.of("No orders");
        List<String> out = new ArrayList<>();
        for (CounterManager.OpenOrder o : orders) out.add(orderText(o));
        return out;
    }

    /** Screen of an Order Board (32 units a block): x -14..14, y 6..23, its front at z -14. */
    static final double[] BOARD_COLS = {-9.5, -3.2, 3.2, 9.5}, BOARD_ROWS = {18.5, 11};

    /** Order Board stickers (tools/make_board_sprites.py): food icon size, letter cell, and the screen's front. */
    static final double BOARD_ICON = 4.2, BOARD_GLYPH_W = 2.1, BOARD_GLYPH_H = 2.8, BOARD_FRONT = -13.85;
    static final String SPRITE = "Burgeria_Sprite_", GLYPH = "Burgeria_Glyph_";

    /**
     * Order Board: each board of a joined row shows one order (the leftmost the first) as flat 2D stickers on its
     * screen (19-12-2026, the user: small sprites, text and number, not 3D food): the order number (#00012), the
     * customer's name, and the order's food icons, bottom layer first, 6 to a row (up to 12). An order still being
     * taken shows only the number and name. Using the board tells the full orders.
     */
    private void boardDisplay(List<ItemDisplay.Placed> out, Runtime rt) {
        if (rt.boardIndex >= rt.boardOrders.size()) return;
        CounterManager.OpenOrder o = rt.boardOrders.get(rt.boardIndex);
        boardText(out, rt, String.format("#%05d", o.number()), 19.6);
        boardText(out, rt, o.customer() == null ? "" : o.customer(), 16.2);
        if (!o.taken()) return;
        int n = Math.min(12, o.order().size());
        for (int i = 0; i < n; i++) {
            String item = o.order().get(i);
            double x = -11.5 + (i % 6) * 4.6, y = i < 6 ? 11.0 : 6.4;
            String sprite = SPRITE + item;
            if (com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset(sprite) != null)
                out.add(boardProp(rt, sprite, x, y, BOARD_FRONT, 1f));
            else   // no sticker for it (an ingredient added later): the food itself
                out.add(boardProp(rt, item, x, y + 1.0, BOARD_FRONT + 0.6, data.stations().fit(item, 0.13)));
        }
    }

    /** The ATM's back sticker (tools/glb_atm.py "Label", model -Z): z of its face, and the digit size. */
    static final double ATM_LABEL_Z = -14.45;
    static final float ATM_DIGIT = 0.7f;

    /** Every ATM's own serial number (from where it stands, so the same ATM always shows the same number). */
    public static int atmSerial(int x, int y, int z) {
        return 10000 + Math.floorMod((x * 73856093) ^ (y * 19349663) ^ (z * 83492791), 90000);
    }

    /** BunBank ATM: its serial number in chalk digits on the sticker at the back. */
    private void atmDisplay(List<ItemDisplay.Placed> out, Runtime rt) {
        String s = "#" + atmSerial(rt.x, rt.y, rt.z);
        double gw = BOARD_GLYPH_W * ATM_DIGIT, x = -7.5 - (s.length() - 1) * gw / 2;
        for (int i = 0; i < s.length(); i++, x += gw) {
            char c = s.charAt(i);
            out.add(boardProp(rt, GLYPH + (c == '#' ? "Hash" : String.valueOf(c)), x, 14.0, ATM_LABEL_Z, ATM_DIGIT));
        }
    }

    /** One line of chalk letters, left-aligned on the screen, bottom at y (model units). */
    private void boardText(List<ItemDisplay.Placed> out, Runtime rt, String text, double y) {
        String plain = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toUpperCase();
        double x = -13.0 + BOARD_GLYPH_W / 2;
        int max = (int) (26.5 / BOARD_GLYPH_W);
        for (int i = 0, shown = 0; i < plain.length() && shown < max; i++, shown++) {
            char c = plain.charAt(i);
            String g = c == '#' ? "Hash" : (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ? String.valueOf(c) : null;
            if (g != null) out.add(boardProp(rt, GLYPH + g, x, y, BOARD_FRONT, 1f));
            x += BOARD_GLYPH_W;
        }
    }

    /**
     * Order Boards next to each other (side by side and on top of each other, facing the same way) join into one big
     * board: each picks its piece P<left><right><up><down> (1 = a board on that side; the viewer's left is the model's
     * -x) and its order: left to right, top row first.
     */
    private void joinBoard(World world, Runtime rt) {
        int dx = 1, dz = 0;
        try {
            RotationTuple r = rt.rotation == null ? RotationTuple.NONE : rt.rotation;
            Vector3d v = r.rotatedVector(new Vector3d(1, 0, 0));
            dx = (int) Math.round(v.x);
            dz = (int) Math.round(v.z);
        } catch (RuntimeException ignored) {
            // unrotated
        }
        boolean l = sameBoard(world, rt, rt.x - dx, rt.y, rt.z - dz), r = sameBoard(world, rt, rt.x + dx, rt.y, rt.z + dz);
        boolean u = sameBoard(world, rt, rt.x, rt.y + 1, rt.z), d = sameBoard(world, rt, rt.x, rt.y - 1, rt.z);
        int left = 0, right = 0, up = 0;
        while (left < 32 && sameBoard(world, rt, rt.x - dx * (left + 1), rt.y, rt.z - dz * (left + 1))) left++;
        while (right < 32 && sameBoard(world, rt, rt.x + dx * (right + 1), rt.y, rt.z + dz * (right + 1))) right++;
        while (up < 32 && sameBoard(world, rt, rt.x, rt.y + up + 1, rt.z)) up++;
        rt.boardIndex = up * (left + 1 + right) + left;
        String state = "P" + (l ? 1 : 0) + (r ? 1 : 0) + (u ? 1 : 0) + (d ? 1 : 0);
        if (!state.equals(rt.boardState) && setBlockState(world, rt.x, rt.y, rt.z, "Burgeria_Order_Board", state))
            rt.boardState = state;
    }

    private boolean sameBoard(World world, Runtime rt, int x, int y, int z) {
        Runtime o = stationAt(world, x, y, z, Kind.BOARD);
        if (o == null) return false;
        RotationTuple a = o.rotation == null ? RotationTuple.NONE : o.rotation, b = rt.rotation == null ? RotationTuple.NONE : rt.rotation;
        return a.equals(b) || a.yaw() == b.yaw();
    }

    /** The board's line to show now: each order for 3 seconds in turn. */
    private static String boardLine(Runtime rt) {
        List<String> lines = rt.boardLines;
        if (lines.isEmpty()) return null;
        int i = (int) ((System.currentTimeMillis() / 3000) % lines.size());
        return lines.get(i) + (lines.size() > 1 ? "  (" + (i + 1) + "/" + lines.size() + ")" : "");
    }

    private String useBoard(World world, int x, int y, int z) {
        List<CounterManager.OpenOrder> orders = ordersNear(world, x, y, z);
        if (orders == null) return "No counter within " + (int) data.stations().kitchenRange + " blocks.";
        if (orders.isEmpty()) return "No orders right now.";
        List<String> lines = new ArrayList<>();
        for (CounterManager.OpenOrder o : orders) lines.add(orderText(o));
        return String.join("  |  ", lines);
    }

    private String ringBell(World world, int x, int y, int z) {
        sound(Sounds.DING, 1.6f);
        List<CounterManager.OpenOrder> orders = ordersNear(world, x, y, z);
        if (orders != null) for (CounterManager.OpenOrder o : orders) if (o.taken()) return "Ding! Order " + String.format("#%05d", o.number()) + " is ready.";
        return "Ding!";
    }

    public void shutdown() {
        for (Map.Entry<String, Map<Long, Runtime>> e : worlds.entrySet()) {
            World world = Universe.get().getWorld(e.getKey());
            if (world == null) continue;
            List<ItemDisplay> displays = new ArrayList<>();
            for (Runtime rt : e.getValue().values()) displays.add(rt.display);
            world.execute(() -> {
                Store<EntityStore> store = world.getEntityStore().getStore();
                for (ItemDisplay d : displays) d.clear(store);
            });
        }
        worlds.clear();
    }
}
