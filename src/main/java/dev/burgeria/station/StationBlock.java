package dev.burgeria.station;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Data stored on a Cutting Table, Campfire Grill or Burger Prep Station block (saved with the chunk).
 * Which station it is comes from the block itself. Declared in content/items.json: "component": "Burgeria_Station".
 *  - cutting table: items = the one thing on the board, progress = chops so far
 *  - grill:         items = what lies on the grill (one per slot), progress = seconds each has cooked
 *  - prep station:  items = the burger being built, bottom layer first
 */
public class StationBlock implements Component<ChunkStore> {

    public static final String ID = "Burgeria_Station";

    public static final BuilderCodec<StationBlock> CODEC = BuilderCodec.builder(StationBlock.class, StationBlock::new)
            .append(new KeyedCodec<>("Items", Codec.STRING_ARRAY), (c, v) -> c.items = list(v), c -> c.items.toArray(new String[0])).add()
            .append(new KeyedCodec<>("Progress", Codec.STRING_ARRAY), (c, v) -> c.progress = list(v), c -> c.progress.toArray(new String[0])).add()
            .append(new KeyedCodec<>("Links", Codec.STRING_ARRAY), (c, v) -> c.links = list(v), c -> c.links.toArray(new String[0])).add()
            .append(new KeyedCodec<>("Version", Codec.INTEGER), (c, v) -> c.version = v == null ? 0 : v, c -> StationBlock.VERSION).add()
            .build();

    /**
     * Layout version written with every station. Blocks saved before 0.5.0 load as 0; a later update that changes
     * what Items / Progress mean can convert by this number instead of breaking old kitchens.
     */
    public static final int VERSION = 1;
    /** The version this block was saved with (0 = before 0.5.0). */
    public int version;
    /**
     * Linked blocks, as "role:x,y,z" (the Magic Arm's "in" pickup container and "out" output container; later:
     * machines, tables). Kept generic so new kinds of links need no new save field.
     */
    public List<String> links = new ArrayList<>();

    public List<String> items = new ArrayList<>();
    /** Numbers kept as text, one per item (chops or seconds). */
    public List<String> progress = new ArrayList<>();

    public StationBlock() {}

    private static List<String> list(String[] v) {
        return v == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(v));
    }

    public double progress(int i) {
        if (i < 0 || i >= progress.size()) return 0;
        try {
            return Double.parseDouble(progress.get(i));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public void setProgress(int i, double v) {
        while (progress.size() <= i) progress.add("0");
        progress.set(i, String.valueOf(Math.round(v * 100) / 100.0));
    }

    public void add(String item) {
        items.add(item);
        while (progress.size() < items.size() - 1) progress.add("0");
        if (progress.size() >= items.size()) progress.set(items.size() - 1, "0");
        else progress.add("0");
    }

    /** The block linked under this role ("in", "out", ...), as {x, y, z}, or null. */
    public int[] link(String role) {
        for (String l : links) {
            if (!l.startsWith(role + ":")) continue;
            String[] p = l.substring(role.length() + 1).split(",");
            try {
                return new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])};
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    /** Links (or, with null, unlinks) a block under this role. */
    public void setLink(String role, int[] pos) {
        links.removeIf(l -> l.startsWith(role + ":"));
        if (pos != null) links.add(role + ":" + pos[0] + "," + pos[1] + "," + pos[2]);
    }

    public String remove(int i) {
        if (i < progress.size()) progress.remove(i);
        return items.remove(i);
    }

    public void clear() {
        items.clear();
        progress.clear();
    }

    @Override
    public StationBlock clone() {
        StationBlock c = new StationBlock();
        c.items = new ArrayList<>(items);
        c.progress = new ArrayList<>(progress);
        c.links = new ArrayList<>(links);
        c.version = version;
        return c;
    }
}
