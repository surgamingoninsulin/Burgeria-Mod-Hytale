package dev.burgeria.ui;

import com.hypixel.hytale.server.core.entity.entities.player.hud.CustomUIHud;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;

/** 0.8.5: the name of the Soda Machine tap the player looks at, bottom right (Burgeria/DrinkHud.ui). */
public class DrinkHud extends CustomUIHud {

    public static final String KEY = "burgeria_drink";

    private String name;

    public DrinkHud(PlayerRef player, String name) {
        super(player, KEY);
        this.name = name;
    }

    public void show(String name) {
        this.name = name;
        UICommandBuilder cmd = new UICommandBuilder();
        build(cmd);
        update(true, cmd);
    }

    @Override
    protected void build(UICommandBuilder cmd) {
        cmd.append("Burgeria/DrinkHud.ui");
        cmd.set("#Name.Text", name);
        cmd.set("#Hint.Text", "Use (E) with an empty Burgeria Cup");
    }
}
