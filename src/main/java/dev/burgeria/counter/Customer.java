package dev.burgeria.counter;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.List;

/**
 * A customer NPC walking to / waiting at / leaving a counter. Runtime only (the NPC is NonSerialized).
 * The plugin only decides WHERE a customer should stand; the NPC's own AI (role Burgeria_Customer_*, a Seek
 * toward its leash point with the pathfinder) does the walking, animation and terrain.
 */
final class Customer {
    enum Phase { ARRIVING, WAITING_ORDER, WAITING_FOOD, LEAVING }

    final Ref<EntityStore> ref;
    final String name;
    final List<String> order;
    Phase phase = Phase.ARRIVING;
    /** The order's number at its counter (00001..99999, back to 1 every day), for the Order Board and Order Number. */
    int number;
    /** Got their burger (a customer who leaves without one is a missed order on the day ticket). */
    boolean served;
    String shownNameplate = "";
    /** Where the NPC's AI is told to walk (its leash point); NaN = not set yet. */
    double targetX = Double.NaN, targetY, targetZ;
    /** Seconds spent walking toward the current target (a stuck NPC is helped along). */
    double walkTime;
    /** Whether the NPC stands on its target. */
    boolean arrived;
    /** Close enough that the AI has stopped walking: only then is it turned to face the counter. */
    boolean settled;
    /** Likes food well done: overcooked layers don't bother this customer. */
    boolean wellDone;
    /** Place in the queue (0 = at the counter). */
    int slot;
    /** Where this customer waits for their burger after ordering (a Waiting Area Floor tile or a Waiting Bench
     *  seat), or null: then they wait at the counter. */
    WaitingArea.Spot spot;
    /** Sitting on the bench seat of their spot. */
    boolean seated;
    /** 0.8.5: ordered and paid at a staffed cash register (the serve pays nothing more). */
    boolean prepaid;
    /** 0.8.5: the Cash Register (index in the counter's Runtime.registers) whose line this customer is in; -1: the counter. */
    int reg = -1;
    /** 0.8.5: an employee is working on this customer (taking the order / making it), and the order an employee made. */
    boolean staffClaimed, staffMade;
    /** 0.8.5 sides: Burgeria_Fries / Burgeria_Nuggets or null, and the dip that comes with it (a sauce item) or null. */
    String side, dip;
    /** How often the AI pulled this customer off their seat; after 3 they wait standing. */
    int seatLost;
    /** 0.8.3: the Pickup Counter (x, y, z) holding this customer's order, or null; where they stand to take it;
     *  and the player who put it there (they get paid). */
    int[] pickup;
    double[] pickupStand;
    java.util.UUID pickupBy;
    /** 0.8.4: how far above the base prices this customer still pays (1.4 = 140%); over it they walk out. */
    double priceLimit = 1.15 + java.util.concurrent.ThreadLocalRandom.current().nextDouble() * 0.6;
    /** 0.8.4 eat-in: after collecting their tray some customers sit in a booth / on a diner chair and eat first. */
    boolean eatIn;
    double eatTime = -1;
    final dev.burgeria.station.ItemDisplay meal = new dev.burgeria.station.ItemDisplay();
    /** 0.8.3 patience, 1 (just came in) .. 0 (walks out angry); and whether they did. */
    double patience = 1;
    boolean angry;
    /** The thought bubble over their head (mood + the food they think of), and the clock that flips the food. */
    final dev.burgeria.station.ItemDisplay thought = new dev.burgeria.station.ItemDisplay();
    double thoughtClock;
    /** Seconds until the next look for a free waiting spot. */
    double spotRetry;
    /** BunBank (0.8.0): where this customer stands to use an ATM before queueing, or null. */
    double[] atm;
    /** Seconds spent at the ATM. */
    double atmTime = -1;
    /** Used an ATM: pays by bank card (onto the server's BunBank balance) instead of with coins. */
    boolean card;

    Customer(Ref<EntityStore> ref, String name, List<String> order) {
        this.ref = ref;
        this.name = name;
        this.order = order;
    }

    boolean atCounter() {
        return phase == Phase.WAITING_ORDER || phase == Phase.WAITING_FOOD;
    }
}
