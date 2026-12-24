package dev.burgeria.command;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.teleport.Teleport;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.joml.Vector3d;

import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * /burgeria: admin tools for testing (needs burgeria.admin, like /burgeriaadmin).
 *   /burgeria debug <plant>   teleports you to the nearest Burgeria crop of that kind (beetroot, cabbage) in the
 *                             loaded land around you, to check wild spawning and the crop models.
 */
public class BurgeriaCommand extends AbstractCommandCollection {

    public BurgeriaCommand() {
        super("burgeria", "Burgeria admin tools for testing");
        requirePermission(BurgeriaData.PERM_ADMIN);
        addSubCommand(new Debug());
    }

    /** /burgeria debug <plant> */
    static final class Debug extends AbstractPlayerCommand {
        /** How far to look, in chunks (32 blocks) each way: only chunks the server has loaded are searched. */
        private static final int RADIUS_CHUNKS = 12;
        private static final int WORLD_HEIGHT = 320;

        private final RequiredArg<String> plant;

        Debug() {
            super("debug", "Teleport to the nearest Burgeria crop: /burgeria debug beetroot");
            requirePermission(BurgeriaData.PERM_ADMIN);
            plant = withRequiredArg("plant", "beetroot or cabbage", ArgTypes.STRING);
        }

        @Override
        protected void execute(CommandContext ctx, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world) {
            String name = plant.get(ctx).trim().toLowerCase(Locale.ROOT);
            if (name.isEmpty()) return;
            String base = "Burgeria_Crop_" + Character.toUpperCase(name.charAt(0)) + name.substring(1);
            // the crop block and every growth stage (a state block each)
            IntArrayList ids = new IntArrayList();
            for (String key : new String[]{base, "*" + base + "_State_Definitions_Stage1",
                    "*" + base + "_State_Definitions_Stage2", "*" + base + "_State_Definitions_StageFinal"}) {
                int i = BlockType.getAssetMap().getIndex(key);
                if (i > 0) ids.add(i);
            }
            if (ids.isEmpty()) {
                ctx.sendMessage(Message.raw("No Burgeria crop called '" + name + "'. Try: beetroot, cabbage."));
                return;
            }
            TransformComponent tf = store.getComponent(ref, TransformComponent.getComponentType());
            if (tf == null) return;
            Vector3d me = tf.getPosition();
            int pcx = ChunkUtil.chunkCoordinate(me.x), pcz = ChunkUtil.chunkCoordinate(me.z);

            ChunkStore cs = world.getChunkStore();
            double[] best = {Double.MAX_VALUE, 0, 0, 0};
            int[] found = {0};
            for (int cx = pcx - RADIUS_CHUNKS; cx <= pcx + RADIUS_CHUNKS; cx++) {
                for (int cz = pcz - RADIUS_CHUNKS; cz <= pcz + RADIUS_CHUNKS; cz++) {
                    for (int sy = 0; sy < WORLD_HEIGHT; sy += ChunkUtil.SIZE) {
                        int bx = cx * ChunkUtil.SIZE, by = sy, bz = cz * ChunkUtil.SIZE;
                        Ref<ChunkStore> sec = cs.getChunkSectionReferenceAtBlock(bx, by, bz);
                        if (sec == null || !sec.isValid()) continue; // not loaded
                        BlockSection s = cs.getStore().getComponent(sec, BlockSection.getComponentType());
                        if (s == null || !s.containsAny(ids)) continue;
                        s.find(ids, (IntConsumer) idx -> {
                            int x = bx + ChunkUtil.xFromIndex(idx), y = by + ChunkUtil.yFromIndex(idx), z = bz + ChunkUtil.zFromIndex(idx);
                            double dx = x + 0.5 - me.x, dy = y - me.y, dz = z + 0.5 - me.z;
                            double d = dx * dx + dy * dy + dz * dz;
                            found[0]++;
                            if (d < best[0]) {
                                best[0] = d;
                                best[1] = x;
                                best[2] = y;
                                best[3] = z;
                            }
                        });
                    }
                }
            }
            if (found[0] == 0) {
                ctx.sendMessage(Message.raw("No " + name + " in the loaded land around you (" + RADIUS_CHUNKS * ChunkUtil.SIZE
                        + " blocks). Wild crops only grow in land made after the update: walk somewhere new and try again."));
                return;
            }
            Vector3d to = new Vector3d(best[1] + 0.5, best[2], best[3] + 0.5);
            store.addComponent(ref, Teleport.getComponentType(), Teleport.createForPlayer(world, to, tf.getRotation()));
            ctx.sendMessage(Message.raw(String.format(Locale.ROOT, "Teleported to the nearest %s at %d %d %d (%.0f blocks away; %d found nearby).",
                    name, (int) best[1], (int) best[2], (int) best[3], Math.sqrt(best[0]), found[0])));
        }
    }
}
