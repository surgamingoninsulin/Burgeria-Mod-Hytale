![Burgeria](images/header.png)

# Burgeria

Burgeria is a Hytale mod where you build and run your own burger restaurant. You build the place, set up the kitchen, cook the food and serve the customers who walk in. Once it gets busy you can hire staff to help you out.

Everything works through blocks, items and screens in the game. There are no player commands.

> Burgeria is still in development. Things break, things change, and some of the newer features haven't been fully tested in game yet.

## What's in it

**The restaurant**
- Open and close your shop from the PC. Customers only come in while it's open.
- Cash registers, each with its own queue. Customers line up, order, pay and wait for their food.
- A pickup counter where finished orders go.
- Booths, benches, tables, restrooms and a waiting area. Customers actually use them.
- Floors, walls, roofs and stairs to build the place the way you want it.

**The kitchen**
- Grill pan, stove, deep fryer, cutting table, prep station, food warmer and soda taps.
- Food gets cooked for real: raw, done or burnt if you leave it too long.
- Build burgers layer by layer on the prep station, then serve them on a tray.
- Nuggets, fries, soups and drinks next to the burgers.

**Staff**
- Hire employees from the PC.
- Cooks walk between the stations, work on each order and bring it to the pickup counter on a tray.
- Watch out for the inspector.

**Progress and money**
- Licences that unlock new ingredients as your restaurant grows.
- A recipe book that shows what you can make and what's still locked.
- A supplier for raw ingredients.
- Burgeria coins, a bank, an ATM and bank cards. Customers can pay by card too.
- Reviews and a ranking of the best Burgerias on the server.

**Crafting**
- Everything is made at the Burgeria Workbench. It has tabs for Kitchen, Shop & Storage, Floors, Walls & Roofs, Automation and Tools.

## Requirements

- Hytale 0.8.x
- Orbitech (required, for the automation blocks)
- AWI Industrial is optional

## Installing

Grab the latest `burgeria-<version>-<game version>.jar` and drop it in your Hytale Mods folder:

```
Hytale Data/UserData/Mods
```

Orbitech goes in the same folder. Start the game and Burgeria loads with your world.

## Building it yourself

The mod is built with a PowerShell script, not Gradle. You need JDK 25 or newer.

1. Open `build.properties` and set the paths to your own `HytaleServer.jar`, Mods folder and Orbitech jar.
2. Run:

```powershell
.\build.ps1            # builds build\libs\burgeria-<version>-<game version>.jar
.\build.ps1 -Install   # builds it and copies it into your Mods folder
```

Don't install while a world is open. Close it first, then rejoin after the build.

What's where:

```
src/main/java/dev/burgeria/   the plugin code
  counter/                    customers, registers, queues, staff
  station/                    kitchen stations, cooking, carrying
  game/                       coins, bank, licences, PC, ATM
  ui/                         all the screens
src/main/resources/           everything the game loads: items, blocks, models,
                              textures, icons, sounds, NPCs and the .ui screens
```

## Server owners

There's one command, for admins only: `/burgeriaadmin` (or `/bga`). It opens a settings screen for things like opening hours, how often customers show up, queue length and reputation. Operators have it by default and can give it to other players from that screen.

## What's next

Plans for upcoming updates are in [`planned updates/pending`](planned%20updates/pending). Bigger ones on the list:
- More automation with Orbitech
- Full menus and self-order kiosks
- Burgeria's own machines, so Orbitech isn't needed anymore

## Credits

Some kitchen models, foods and sounds are based on Minecraft mods: Farmer's Delight, Vintage Delight, Youkai's Homecoming, Crabber's Delight, PizzaCraft and Some Assembly Required. Credit goes to their authors.

## License

See [LICENSE](LICENSE).
