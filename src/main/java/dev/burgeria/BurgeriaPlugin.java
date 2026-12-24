package dev.burgeria;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import dev.burgeria.command.BurgeriaAdminCommand;
import dev.burgeria.counter.CounterBlock;
import dev.burgeria.counter.CounterManager;
import dev.burgeria.counter.CounterTrackerSystem;
import dev.burgeria.counter.CounterUseInteraction;
import dev.burgeria.counter.SpatulaInteraction;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.game.Burgerias;
import dev.burgeria.game.Licenses;
import dev.burgeria.ui.Book;
import dev.burgeria.licence.LicenceBookInteraction;
import dev.burgeria.station.StationBlock;
import dev.burgeria.station.StationManager;
import dev.burgeria.station.StationTrackerSystem;
import dev.burgeria.station.StationUseInteraction;

import java.util.concurrent.TimeUnit;

/**
 * Burgeria - the Skyblock Burgeria burger shop, ported from KubeJS to a Hytale server plugin.
 *
 * Content is data driven:
 *  - items / blocks / customer NPC roles: content/*.json  -> tools/generate_assets.py -> asset pack in the jar
 *  - menu ingredients, prices, customers, tuning: the plugin data folder (ingredients.json, customers.json,
 *    settings.json). Settings are edited in-game with /burgeriaadmin; it also reloads the other files.
 *
 * Players never type commands: they right-click a Burger Counter with the Burgeria Spatula and use its UI,
 * and right-click the Licence Book to buy the product licences they need to sell ingredients.
 */
public class BurgeriaPlugin extends JavaPlugin {

    private BurgeriaData data;
    private CounterManager counters;
    private StationManager stations;

    public BurgeriaPlugin(JavaPluginInit init) {
        super(init);
    }

    public BurgeriaData data() { return data; }
    public CounterManager counters() { return counters; }

    @Override
    protected void setup() {
        data = new BurgeriaData(getDataDirectory());
        try {
            getLogger().atInfo().log("Burgeria data (%s): %s", getDataDirectory().toAbsolutePath(), data.load());
        } catch (Exception e) {
            getLogger().atSevere().withCause(e).log("Burgeria could not load its data files - fix them and press Reload in /burgeriaadmin");
        }
        counters = new CounterManager(data, getLogger());
        counters.loadKnown(); // counters placed before the last restart keep getting customers
        Licenses licenses = new Licenses(data, getLogger());
        licenses.load();
        counters.setLicenses(licenses);
        // Burgerias: shop teams (run a Burgeria together), earnings, customer reviews, the server ranking
        Burgerias burgerias = new Burgerias(data, getLogger());
        burgerias.load();
        counters.setBurgerias(burgerias);
        licenses.setTeammates(burgerias::teammates); // licences are shared inside a team
        licenses.setOnPaid((id, price) -> counters.paid(burgerias.teamOf(id, null).id(), price)); // day ticket: Paid
        Book.bind(licenses, burgerias, data);
        // every Burgeria sound plays at each player's own volume (counter > Settings tab)
        dev.burgeria.station.Sounds.bindVolumes(burgerias::volume);
        dev.burgeria.ui.SettingsPage.bind(burgerias);

        // Counter block component (declared on the block as "BlockEntity": {"Components": {"Burgeria_Counter": {}}})
        ComponentType<ChunkStore, CounterBlock> counterType =
                getChunkStoreRegistry().registerComponent(CounterBlock.class, CounterBlock.ID, CounterBlock.CODEC);
        counters.setCounterType(counterType);
        getChunkStoreRegistry().registerSystem(new CounterTrackerSystem(counterType, counters));

        // Spatula right-click (opens the counter UI) and the counter block's "Use" (F)
        SpatulaInteraction.bind(counters, data);
        getCodecRegistry(Interaction.CODEC).register(SpatulaInteraction.ID, SpatulaInteraction.class, SpatulaInteraction.CODEC);
        getCodecRegistry(Interaction.CODEC).register(dev.burgeria.station.TrorkCaptureInteraction.ID,
                dev.burgeria.station.TrorkCaptureInteraction.class, dev.burgeria.station.TrorkCaptureInteraction.CODEC);
        getCodecRegistry(Interaction.CODEC).register(dev.burgeria.ponder.PonderLensInteraction.ID,
                dev.burgeria.ponder.PonderLensInteraction.class, dev.burgeria.ponder.PonderLensInteraction.CODEC);
        dev.burgeria.ponder.PonderScenes.register();
        getCodecRegistry(Interaction.CODEC).register(dev.burgeria.counter.SpatulaShooInteraction.ID,
                dev.burgeria.counter.SpatulaShooInteraction.class, dev.burgeria.counter.SpatulaShooInteraction.CODEC);
        // hitting a customer with anything while the Spatula is in the utility slot shoos them (no damage)
        getEntityStoreRegistry().registerSystem(new dev.burgeria.counter.SpatulaDamageSystem());
        getCodecRegistry(Interaction.CODEC).register(CounterUseInteraction.ID, CounterUseInteraction.class, CounterUseInteraction.CODEC);
        getCodecRegistry(Interaction.CODEC).register(dev.burgeria.counter.RegisterUseInteraction.ID,
                dev.burgeria.counter.RegisterUseInteraction.class, dev.burgeria.counter.RegisterUseInteraction.CODEC);   // 0.8.5
        // BunBank (0.8.0): card balances and the ATM's banking screen
        new dev.burgeria.game.Bank(data.dir());
        new dev.burgeria.game.Ads(data.dir());   // 0.8.3 advertising (BunBank Online)
        new dev.burgeria.game.Staff(data.dir(), data);   // 0.8.5 Hire Staff (Manager PC)
        dev.burgeria.game.AtmUseInteraction.data = data;
        getCodecRegistry(Interaction.CODEC).register(dev.burgeria.game.AtmUseInteraction.ID,
                dev.burgeria.game.AtmUseInteraction.class, dev.burgeria.game.AtmUseInteraction.CODEC);
        // Manager PC (0.8.1): the blocky desktop that runs the whole shop (licences, recipes, menu, settings, bank...)
        dev.burgeria.game.ManagerPcUseInteraction.data = data;
        dev.burgeria.ui.ManagerPcPage.bind(counters);
        getCodecRegistry(Interaction.CODEC).register(dev.burgeria.game.ManagerPcUseInteraction.ID,
                dev.burgeria.game.ManagerPcUseInteraction.class, dev.burgeria.game.ManagerPcUseInteraction.CODEC);

        // Licence Book right-click: buy product licences (needed to sell an ingredient)
        LicenceBookInteraction.bind(licenses, data);
        getCodecRegistry(Interaction.CODEC).register(LicenceBookInteraction.ID, LicenceBookInteraction.class, LicenceBookInteraction.CODEC);
        // Soup Recipes book right-click: the soup recipe page
        getCodecRegistry(Interaction.CODEC).register(dev.burgeria.licence.SoupBookInteraction.ID,
                dev.burgeria.licence.SoupBookInteraction.class, dev.burgeria.licence.SoupBookInteraction.CODEC);

        // Work stations: cutting table, campfire grill, burger prep station ("component": "Burgeria_Station")
        stations = new StationManager(data, getLogger());
        stations.setCounters(counters);
        counters.setPlateSource(stations);
        ComponentType<ChunkStore, StationBlock> stationType =
                getChunkStoreRegistry().registerComponent(StationBlock.class, StationBlock.ID, StationBlock.CODEC);
        stations.setType(stationType);
        getChunkStoreRegistry().registerSystem(new StationTrackerSystem(stationType, stations));
        StationUseInteraction.bind(stations);
        getCodecRegistry(Interaction.CODEC).register(StationUseInteraction.ID, StationUseInteraction.class, StationUseInteraction.CODEC);

        // the only command: server owners and players they grant burgeria.admin
        getCommandRegistry().registerCommand(new BurgeriaAdminCommand(data));
        getCommandRegistry().registerCommand(new dev.burgeria.command.BurgeriaCommand()); // /burgeria debug <plant>
    }

    @Override
    protected void start() {
        long period = data.settings().tickMillis;
        getTaskRegistry().scheduleAtFixedRate(counters::scheduleTicks, period, period, TimeUnit.MILLISECONDS);
        getTaskRegistry().scheduleAtFixedRate(stations::scheduleTicks, 200, 200, TimeUnit.MILLISECONDS);
        // smooth fryer baskets: only does work while a basket is moving
        getTaskRegistry().scheduleAtFixedRate(stations::scheduleFast, 40, 40, TimeUnit.MILLISECONDS);
        getTaskRegistry().scheduleAtFixedRate(dev.burgeria.ponder.PonderManager::tick, 50, 50, TimeUnit.MILLISECONDS);
    }

    @Override
    protected void shutdown() {
        if (counters != null) counters.shutdown();
        if (stations != null) stations.shutdown();
    }
}
