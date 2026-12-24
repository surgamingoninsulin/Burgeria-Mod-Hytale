package dev.burgeria.ponder;

import java.util.LinkedHashMap;
import java.util.Map;

/** The Ponder scenes (scripts in PonderScenes), by id; and which scene a pondered block opens. */
public final class Ponder {
    private Ponder() {}

    private static final Map<String, PonderScene> SCENES = new LinkedHashMap<>();

    /** Starts a new scene: give it the blocks it is for (forBlocks) and its script. */
    public static PonderScene scene(String id, String title) {
        PonderScene s = new PonderScene(id, title);
        SCENES.put(id, s);
        return s;
    }

    /** The scene for a block id: an exact match first, else the first whose forBlocks id is part of it. */
    public static PonderScene forBlock(String blockId) {
        if (blockId == null) return null;
        for (PonderScene s : SCENES.values()) if (s.blocks.contains(blockId)) return s;
        for (PonderScene s : SCENES.values()) for (String b : s.blocks) if (blockId.contains(b)) return s;
        return null;
    }

    public static int count() { return SCENES.size(); }
}
