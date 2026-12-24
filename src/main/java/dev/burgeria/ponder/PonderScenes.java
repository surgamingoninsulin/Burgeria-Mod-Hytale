package dev.burgeria.ponder;

/**
 * The Ponder scenes. Add a scene here: Ponder.scene(id, title).forBlocks(block ids).script(s -> ...); see PonderScene
 * for the commands. Positions are diorama blocks on the 3 x 3 floor (x, z 0..2; y 0 = standing on the floor).
 * Props of ours (Trork heads, the whisk) use their half-size Burgeria_Mini_ copies, like the half-size blocks.
 */
public final class PonderScenes {
    private PonderScenes() {}

    static final String PRESS = "Orbitech_Bench_Mechanical_Press", ORB_MIXER = "Orbitech_Bench_Mixer",
            MOTOR = "Orbitech_Magic_Motor", COG = "Orbitech_Wooden_Cogwheel_Small", CAGE = "Orbitech_Adamantite_Cage",
            DEPOT = "Burgeria_Depot", BASIN = "Burgeria_Sauce_Basin", MIXER = "Burgeria_Sauce_Mixer",
            BURNER = "Burgeria_Stove", TANK = "Burgeria_Sauce_Tank",
            HEAD = "Burgeria_Mini_Trork_Head", HEAD_SUPER = "Burgeria_Mini_Trork_Head_Super",
            WHISK = "Burgeria_Mini_Mixer_Whisk", CLICK = "SFX_Wood_Build", DING = "SFX_Furnace_Bench_Processing_Complete";

    public static void register() {
        press();
        sauces();
        orbitechMixer();
    }

    /** Orbitech's Mechanical Press over a Depot: it needs rotation and presses what lies under it. */
    static void press() {
        Ponder.scene("burgeria:mechanical_press", "Mechanical Press").forBlocks(PRESS).script(s -> {
            s.floor();
            s.idle(10);
            s.show(1, 0, 1, DEPOT);
            s.sound(CLICK, 1f);
            s.text(1, 1.2, 1, "A Depot holds one stack of items", 50);
            s.idle(55);
            int press = s.show(1, 1, 1, PRESS);
            s.sound(CLICK, 1f);
            s.text(1, 2.4, 1, "The Mechanical Press works on what lies under it", 60);
            s.idle(65);
            s.show(0, 1, 1, MOTOR);
            int cog = s.show(0, 2, 1, COG);
            s.sound(CLICK, 1f);
            s.spin(cog, 0.5);
            s.text(0, 3, 1, "It needs rotation: a motor or a cog next to it", 60);
            s.idle(65);
            int item = s.show(1, 0.55, 1, "Orbitech_Plant_Seeds_Flax_Blue");
            s.text(1, 2.4, 1, "Put Flax Seeds on the Depot...", 40);
            s.idle(45);
            for (int i = 0; i < 3; i++) {
                s.bob(press, -0.35, 10);
                s.idle(5);
                s.sound(CLICK, 0.7f);
                s.idle(15);
            }
            s.swap(item, "Orbitech_Linseed_Oil");
            s.sound(DING, 1.2f);
            s.text(1, 2.4, 1, "...and the press turns them into Linseed Oil", 60);
            s.idle(70);
        });
    }

    /** Burgeria's sauce line: Kitchen Stove, Sauce Basin, Sauce Mixer and a Sauce Tank. */
    static void sauces() {
        Ponder.scene("burgeria:sauces", "Making sauces").forBlocks(BASIN, MIXER, BURNER, TANK).script(s -> {
            s.floor();
            s.idle(10);
            s.show(1, 0, 1, BURNER);
            s.sound(CLICK, 1f);
            s.text(1, 1.1, 1, "A Kitchen Stove (or any fire) heats what stands on it", 50);
            s.idle(55);
            s.show(1, 1, 1, BASIN);
            s.sound(CLICK, 1f);
            s.text(1, 2.1, 1, "Put the ingredients in a Sauce Basin", 50);
            s.idle(20);
            int tomato = s.show(0.85, 1.35, 0.9, "Plant_Crop_Tomato_Item");
            s.sound("Burgeria_SFX_Add_Food", 1f);
            s.idle(12);
            int salt = s.show(1.15, 1.35, 1.1, "Ingredient_Salt");
            s.sound("Burgeria_SFX_Add_Food", 1f);
            s.idle(30);
            s.show(1, 2, 1, MIXER);
            int whisk = s.show(1, 2 - 27 / 32.0, 1, WHISK);
            s.sound(CLICK, 1f);
            s.show(0, 2, 1, MOTOR);
            int cog = s.show(0, 3, 1, COG);
            s.text(1, 3.2, 1, "A Sauce Mixer on top needs rotation", 60);
            s.idle(30);
            s.spin(cog, 0.5);
            s.spin(whisk, 1.5);
            s.idle(40);
            s.text(1, 3.2, 1, "Tomatoes + Salt, heated: Ketchup", 60);
            s.idle(30);
            s.hide(tomato);
            s.hide(salt);
            int sauce = s.show(1, 1.35, 1, "Burgeria_Ketchup");
            s.sound(DING, 1.2f);
            s.idle(40);
            s.show(2, 1, 1, TANK);
            s.sound(CLICK, 1f);
            s.hide(sauce);
            s.text(2, 2.1, 1, "A Sauce Tank next to the basin stores the sauce", 60);
            s.idle(70);
        });
    }

    /** Orbitech's Mixer: rotation drives it, and an Adamantite Cage under it changes what it makes. */
    static void orbitechMixer() {
        Ponder.scene("burgeria:orbitech_mixer", "Mixer").forBlocks(ORB_MIXER).script(s -> {
            s.floor();
            s.idle(10);
            int mixer = s.show(1, 0, 1, ORB_MIXER);
            s.sound(CLICK, 1f);
            s.text(1, 1.4, 1, "The Mixer mixes items into new ones", 55);
            s.idle(60);
            s.show(0, 0, 1, MOTOR);
            int cog = s.show(0, 1, 1, COG);
            s.sound(CLICK, 1f);
            s.spin(cog, 0.5);
            s.text(0, 2, 1, "It needs rotation to work", 50);
            s.idle(60);
            s.move(mixer, 0, 1, 0, 15);
            s.idle(15);
            s.show(1, 0, 1, CAGE);
            s.sound(CLICK, 1f);
            s.text(1, 2.4, 1, "An Adamantite Cage under it changes its recipes", 70);
            s.idle(80);
        });
    }
}
