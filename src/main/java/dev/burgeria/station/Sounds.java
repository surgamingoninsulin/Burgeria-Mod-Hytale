package dev.burgeria.station;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * Station sounds, like the Minecraft pack: Farmer's Delight's own knife, sizzle, add-food and boiling sounds
 * (Burgeria_SFX_*, converted from the mod) and Some Assembly Required's sandwich sounds (cloth / leaves, higher pitch).
 */
public final class Sounds {
    public static final String KNIFE = "Burgeria_SFX_Knife";
    public static final String SIZZLE = "Burgeria_SFX_Sizzle";
    public static final String ADD_FOOD = "Burgeria_SFX_Add_Food";
    public static final String BOIL = "Burgeria_SFX_Boil";
    public static final String BOIL_SOUP = "Burgeria_SFX_Boil_Soup";
    public static final String PLACE = "SFX_Wood_Build";
    public static final String LAYER = "SFX_Cloth_Build";
    public static final String LAYER_LEAFY = "SFX_Leaves_Break";
    /** Food is done (the furnace bench's "processing complete" chime). */
    public static final String DING = "SFX_Furnace_Bench_Processing_Complete";
    /** The kitchen timer of the Grill Pan, Cooking Pot and Deep Fryer (tools/make_cook_sounds.py): a tick every second
     *  while it cooks, one long beep when it is done (then OVERCOOKED = beep-beep, BURNT = the fail tune). */
    public static final String TIMER_TICK = "Burgeria_SFX_Timer_Tick";
    public static final String TIMER_DONE = "Burgeria_SFX_Timer_Done";
    /** The tick after the food is done, once it is overcooked: sharper, with a tiny alarm ting. */
    public static final String TIMER_TICK_URGENT = "Burgeria_SFX_Timer_Tick_Urgent";
    /** Food left on the heat turned Overcooked: a falling two-note timer chime (tools/make_cook_sounds.py). */
    public static final String OVERCOOKED = "Burgeria_SFX_Overcooked";
    /** Food burnt: a crackle and a low buzzer. */
    public static final String BURNT = "Burgeria_SFX_Burnt";
    /** Something thrown in the Bin. */
    public static final String BIN = "Burgeria_SFX_Bin";
    /** 0.8.4 drinks: quiet on purpose (the dispenser borrowed the door squeak and was far too loud). */
    public static final String CUP_DROP = "Burgeria_SFX_Cup_Drop", SODA_POUR = "Burgeria_SFX_Soda_Pour",
            SHAKE_MIX = "Burgeria_SFX_Shake_Mix", FLAVOUR_CLICK = "Burgeria_SFX_Flavour_Click";  // our plastic swing-lid bin (tools/make_bin_sound.py)
    /** 24-12-2026: the Manager PC turning on (Use) and off (Shut Down) (tools/make_pc_sounds.py). */
    public static final String PC_STARTUP = "Burgeria_SFX_Pc_Startup", PC_SHUTDOWN = "Burgeria_SFX_Pc_Shutdown";
    /** The Toilet Stall: sitting down, and the flush when you get up (tools/make_toilet_sounds.py). */
    public static final String TOILET_FART = "Burgeria_SFX_Toilet_Fart", TOILET_FLUSH = "Burgeria_SFX_Toilet_Flush";
    /** 0.8.4: the stall door's hinges, the plop, and the sink tap (tools/make_toilet_sounds.py). */
    public static final String DOOR_CLOSE = "Burgeria_SFX_Door_Squeak_Close", DOOR_OPEN = "Burgeria_SFX_Door_Squeak_Open",
            TOILET_PLOP = "Burgeria_SFX_Toilet_Plop", SINK_TAP = "Burgeria_SFX_Sink_Tap";
    /** The Orbitech add-on machines (tools/make_machine_sounds.py): arm servo and claw, Deployer piston, Ejector,
     *  Sauce Mixer motor, Depot press. */
    public static final String MACHINE_SERVO = "Burgeria_SFX_Machine_Servo", MACHINE_GRIP = "Burgeria_SFX_Machine_Grip",
            MACHINE_PISTON = "Burgeria_SFX_Machine_Piston", MACHINE_EJECT = "Burgeria_SFX_Machine_Eject",
            MACHINE_WHIR = "Burgeria_SFX_Machine_Whir", MACHINE_PRESS = "Burgeria_SFX_Machine_Press";

    private Sounds() {}

    // ---- per-player volume (the counter's Settings tab) --------------------------------------

    /** Volume channels, each a slider in the Settings tab; MASTER scales the other three. */
    public static final String MASTER = "master", TIMER = "timer", COOKING = "cooking", OTHER = "other";
    public static final java.util.List<String> CHANNELS = java.util.List.of(MASTER, TIMER, COOKING, OTHER);

    /** Gives a player's volume (percent) for a channel; set by BurgeriaPlugin. Null = everyone at 100 %. */
    private static volatile java.util.function.BiFunction<java.util.UUID, String, Integer> volumes;

    public static void bindVolumes(java.util.function.BiFunction<java.util.UUID, String, Integer> v) { volumes = v; }

    /** Which slider a sound listens to. */
    public static String channel(String id) {
        return switch (id) {
            case TIMER_TICK, TIMER_DONE, TIMER_TICK_URGENT, OVERCOOKED, BURNT, DING -> TIMER;
            case SIZZLE, BOIL, BOIL_SOUP, KNIFE, ADD_FOOD -> COOKING;
            default -> OTHER;
        };
    }

    /** A player's volume for this sound, 0..1 (master x channel). */
    public static float volumeFor(java.util.UUID player, String id) {
        var v = volumes;
        if (v == null) return 1f;
        return v.apply(player, MASTER) / 100f * (v.apply(player, channel(id)) / 100f);
    }

    /** Plays a sound event at a block's centre for everyone near it, each at their own volume. Unknown ids are ignored. */
    public static void at(ComponentAccessor<EntityStore> accessor, String id, double x, double y, double z, float pitch) {
        try {
            int index = SoundEvent.getAssetMap().getIndex(id);
            if (index <= 0) return;
            if (volumes == null) {
                SoundUtil.playSoundEvent3d(index, SoundCategory.SFX, x, y, z, 1f, pitch, accessor);
                return;
            }
            // one call per volume level, each heard only by the players with that volume
            java.util.Map<Float, java.util.Set<Ref<EntityStore>>> groups = new java.util.HashMap<>();
            for (PlayerRef p : Universe.get().getPlayers()) {
                Ref<EntityStore> ref = p.getReference();
                if (ref == null || !ref.isValid()) continue;
                float vol = volumeFor(p.getUuid(), id);
                if (vol <= 0f) continue;
                groups.computeIfAbsent(vol, k -> new java.util.HashSet<>()).add(ref);
            }
            for (var g : groups.entrySet()) {
                java.util.Set<Ref<EntityStore>> who = g.getValue();
                SoundUtil.playSoundEvent3d(index, SoundCategory.SFX, x, y, z, g.getKey(), pitch, who::contains, accessor);
            }
        } catch (RuntimeException ignored) {
            // no sound
        }
    }

    /** Plays a sound to one player only, at their own volume (the Settings tab's preview). */
    public static void preview(PlayerRef player, ComponentAccessor<EntityStore> accessor, String id) {
        try {
            int index = SoundEvent.getAssetMap().getIndex(id);
            Ref<EntityStore> ref = player.getReference();
            if (index <= 0 || ref == null || !ref.isValid()) return;
            float vol = volumeFor(player.getUuid(), id);
            if (vol <= 0f) return;
            SoundUtil.playSoundEvent2d(ref, index, SoundCategory.SFX, vol, 1f, accessor);
        } catch (RuntimeException ignored) {
            // no sound
        }
    }

    /** The sound of putting this item on a burger (leafy things rustle, the rest is a soft cloth "plop"). */
    public static String layerSound(String item) {
        String i = item.toLowerCase();
        return i.contains("lettuce") || i.contains("cabbage") || i.contains("leaf") || i.contains("herb") ? LAYER_LEAFY : LAYER;
    }
}
