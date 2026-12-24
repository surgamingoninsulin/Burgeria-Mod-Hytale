package dev.burgeria.counter;

import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.station.ItemDisplay;
import dev.burgeria.station.StationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * The burger being built, shown on top of the counter: each layer lies flat on the one below (bottom layer first),
 * like the original pack's Some Assembly Required sandwich. Still props, rebuilt whenever the plate changes.
 */
final class PlateDisplay {

    private final ItemDisplay display = new ItemDisplay();

    /** Makes the world show this plate on the counter at x,y,z (call every tick; cheap when nothing changed). */
    void sync(Store<EntityStore> store, int x, int y, int z, float yaw, List<String> plate,
              dev.burgeria.data.BurgeriaData.Stations st) {
        List<ItemDisplay.Placed> want = new ArrayList<>();
        double h = y + 1.0 - 0.6 / 32;
        for (int i = 0; i < plate.size(); i++) {
            String item = StationManager.underLayer(plate.get(i), i < plate.size() - 1);
            float sc = st.fit(item, 0.55); // burger-wide, like on the prep station
            want.add(new ItemDisplay.Placed(item, x + 0.5, h + st.layerLift(item) * sc, z + 0.5, yaw, sc));
            h += st.layerHeight(item) * st.layerHeightScale * sc + StationManager.LAYER_GAP / 32;
        }
        display.sync(store, want);
    }

    void clear(Store<EntityStore> store) {
        display.clear(store);
    }
}
