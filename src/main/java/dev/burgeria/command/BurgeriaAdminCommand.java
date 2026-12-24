package dev.burgeria.command;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.burgeria.data.BurgeriaData;
import dev.burgeria.ui.AdminPage;

/**
 * /burgeriaadmin (alias /bga): opens the admin page. (/burgeria debug is the other, admin-only test command.)
 * Needs burgeria.admin: server operators have it, and they can hand it to others from the page.
 */
public class BurgeriaAdminCommand extends AbstractPlayerCommand {

    private final BurgeriaData data;

    public BurgeriaAdminCommand(BurgeriaData data) {
        super("burgeriaadmin", "Burgeria settings, opening hours and admins");
        addAliases("bga");
        requirePermission(BurgeriaData.PERM_ADMIN);
        this.data = data;
    }

    @Override
    protected void execute(CommandContext ctx, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world) {
        AdminPage.open(data, playerRef, ref, store);
    }
}
