package dev.burgeria.game;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.UUID;

/**
 * BunBank (0.8.0): each player's bank card balance, kept in bank.properties in the Burgeria data folder. Players move
 * coins on and off it at a BunBank ATM; customers who used an ATM pay their burger by card, straight onto it.
 */
public final class Bank {
    public static final String CARD = "Burgeria_Bank_Card";
    public static final String ATM = "Burgeria_ATM";
    public static final String SFX_BEEP = "Burgeria_SFX_ATM_Beep", SFX_CARD = "Burgeria_SFX_ATM_Card",
            SFX_CASH = "Burgeria_SFX_ATM_Cash";

    private static volatile Bank instance;

    private final Path file;
    private final Properties balances = new Properties();

    public Bank(Path dir) {
        this.file = dir.resolve("bank.properties");
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                balances.load(r);
            } catch (IOException ignored) {
                // a broken file starts everyone at 0
            }
        }
        instance = this;
    }

    /** The bank, or null before the plugin set it up. */
    public static Bank get() { return instance; }

    public synchronized long balance(UUID player) {
        try {
            return Long.parseLong(balances.getProperty(player.toString(), "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Adds (or with a negative amount takes) money; false when that would go below zero. */
    public synchronized boolean add(UUID player, long amount) {
        long b = balance(player) + amount;
        if (b < 0) return false;
        balances.setProperty(player.toString(), Long.toString(b));
        try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            balances.store(w, "BunBank card balances (player UUID = coins)");
        } catch (IOException ignored) {
            // kept in memory; written next time
        }
        return true;
    }

    /** Whether the player carries a BunBank card (hotbar, backpack, utility). */
    public static boolean hasCard(Ref<EntityStore> player, ComponentAccessor<EntityStore> accessor) {
        return Coins.countItem(CARD, player, accessor) > 0;
    }

    public static void giveCard(Ref<EntityStore> player, ComponentAccessor<EntityStore> accessor) {
        Player.giveItem(new ItemStack(CARD, 1), player, accessor);
    }
}
