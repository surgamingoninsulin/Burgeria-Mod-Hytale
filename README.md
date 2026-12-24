# Burgeria for Hytale

A port of the Skyblock Burgeria modpack to Hytale. It is built against release 0.8.2 and targets 0.8.x.

The mod ships as a single jar, `burgeria-<mod version>-<game version>.jar` (for example `burgeria-0.5.0-0.8.0.jar`). That one jar holds three things:
- The Java plugin.
- The asset pack: items, the counter block, customer NPCs and names.
- The custom UI screens.

Players never type commands. The whole shop runs through right-clicks and UI screens.

## Build and install

```powershell
.\build.ps1            # -> build\libs\burgeria-<version>-<gameVersion>.jar
.\build.ps1 -Install   # also copies it into the Mods folder (and removes older Burgeria jars)
```

The build needs JDK 25+ and Python 3 with Pillow (`pip install pillow`).

`build.properties` holds three settings:
- The path to `HytaleServer.jar`, which the build compiles against.
- The Mods folder used by `-Install`.
- `gameVersion`, which goes into the jar name.

## Playing

1. **Craft the tools** at a Workbench:
   - Burger Counter: 4 wood trunks + 1 iron bar.
   - Burgeria Spatula: 1 stick + 1 iron bar.
   - Kitchen Knife: 1 stick + 1 iron bar.
   - Cutting Table: 3 wood trunks + 2 sticks.
   - Kitchen Campfire: 6 rubble + 4 sticks.
   - Grill Pan: 3 iron bars + 1 stick.
   - Cooking Pot: 4 iron bars + 1 copper bar.
   - Wooden Bowl: 1 wood trunk (makes 4).
   - Burger Prep Station: 4 wood trunks + 1 iron bar.
   - Burgeria Licence Book: 1 light leather + 2 fibre.
2. **Place the counter** while facing it from where you want to stand. Customers use a lane on the far side: they come in from your left, queue up facing the counter, order right in front of it, and leave to your right.
3. **Set up your kitchen** near the counter, within 8 blocks: a Cutting Table, a Kitchen Campfire with a Grill Pan (and a second one with a Cooking Pot) on top, and a Burger Prep Station. Every station works with **Use (E)** and whatever you hold. Right-clicking would eat the food in your hand.
4. **Hold the Licence Book and Use (E) or right-click the counter** to open the counter screen (nothing else opens it). **Edit menu** (shop closed only) opens the menu window: select an ingredient, then press **Add >** or **< Remove**. A menu needs a top and bottom bun plus at least 3 fillings that aren't sauces. Then press **Open shop**.
5. **Run the shop.** While the shop is open, a receipt sits in the top-left corner whenever you're near the counter.
   - A customer arrives: hold the spatula and **Use (E) the prep station** (or press **Take order** on the counter) to take the order.
   - The receipt shows the order like the burger itself, top bun first. Each layer says **OK**, **RAW** (counts half), **WRONG** or **NEXT**.
   - Build it on the prep station, bottom bun first. **Use (E) with an empty hand** takes the top layer back.
   - Hold the spatula and **Use (E) the prep station** to serve. A closer match earns more coins and reputation.

### Making the ingredients

| Station | How | Makes |
|---|---|---|
| Cutting Table | Use (E) with bread, meat, a vegetable, cheese or fruit to put it on the board, then Use (E) with the Kitchen Knife 3 times | Bread gives a bottom and a top bun. Beef gives patties, chicken and fish give fillets, and the rest give leaves, slices, rings, florets or wedges. They go to your inventory. Empty hand: take the item back. |
| Grill Pan | Place it on a Kitchen Campfire. The campfire always burns, gives light and never spreads fire; a burning vanilla Campfire also works. Use (E) with raw patties, fillets, eggs, onion rings, aubergine slices or raw wild meat. Up to 4 at once. | Cooked patties and fillets, fried eggs, grilled onions and grilled aubergine (fries, fried onion rings and fried chicken only come from the Deep Fryer). Empty hand: take food off; cooked food comes off first. |
| Cooking Pot | Place it on a Kitchen Campfire. Use (E) with the soup's ingredients in any order; whole or cut both work. Empty hand: take the last one back. | 2 bowls of Tomato Soup (2 tomatoes + onion), Vegetable Soup (carrot + potato + onion), Beef Stew (raw beef/pork/wild meat + potato + carrot), Chicken Soup (chicken + carrot + onion), Fish Stew (fish + tomato + onion) or Pumpkin Soup (pumpkin + onion). Use (E) with a Wooden Bowl to fill one. |
| Prep Station | Use (E) with buns and toppings, stacked flat; only the spatula picks the burger up (it serves it); sneak + empty hand takes the top layer off | The burger |

**Raw food counts half.** A raw item still counts for its layer: a whole tomato for a tomato slice, a raw patty for a cooked one, plain bread for a bun. But it earns only half the points and half the price. Cut and grill everything for full pay. Recipes and timings are in `stations.json`.

### Licences

You can grow, harvest and eat everything normally, but you can only **sell** an ingredient once you own its product licence. Right-click the **Licence Book** to open its skill tree. Click a licence to see what it covers and its price, and press **Unlock** to buy it with coins from your inventory (change is paid back). A licence can only be unlocked once the licences above it are owned. Every player starts with the free **Burger Stand Licence**: buns, lettuce and tomato. The next step is the Butcher (patties), Salad or Dairy licence. The tree's layout is `row`/`col`/`requires` in `licenses.json`; the page itself is made by `python tools/make_licence_tree_ui.py`. Licences belong to the player, and are saved in the data folder's `licenses-owned.json`.

### Money

Burgeria coins are made of Hytale's ores. Customers pay in the fewest coins:

| Coin | Value |
|---|---|
| Copper | 1 |
| Iron | 5 |
| Silver | 10 |
| Gold | 50 |
| Thorium | 100 |
| Cobalt | 500 |
| Adamantite | 1 000 |
| Mithril | 5 000 |
| Prisma | 10 000 |

### Farming

Every crop Burgeria uses grows in Hytale. To keep a farm going, a **Farming Bench** (Seeds tab) turns 1 harvested crop into 2 seeds (tomato, lettuce, onion, carrot, potato, wheat, rice, corn, pumpkin, turnip, cauliflower, aubergine, chilli), 4 red berries into a berry bush and 2 apples into apple seeds. Hytale has no source for mango or coconut, so they're no longer on the menu. Recipes: `content/farming.json`.

## Server owners: `/burgeriaadmin`

This is the only command (short form `/bga`). It opens the admin screen:
- **Shop settings:**
  - Opening hours.
  - Time between customers and line length.
  - Walking speed and distances.
  - Menu rules.
  - Reputation tuning.

  Press **Save settings** to apply them to every counter. They're written to `settings.json`.
- **Reload data files:** re-reads `ingredients.json`, `licenses.json`, `customers.json` and `settings.json` from the server's Burgeria data folder.
- **Burgeria admins:** click an online player to give or take the admin command.

Permissions:

| Permission | Who has it | What it allows |
|---|---|---|
| `burgeria.admin` | Operators, plus anyone an operator grants it to (on the admin screen, or with Hytale's `/perm`) | Use `/burgeriaadmin` |
| `burgeria.admin.manage` | Operators only, by default | Give or take `burgeria.admin` |

## Adding content

All content is data. Adding an item doesn't need Java.

| You want to… | Edit | Then |
|---|---|---|
| Change which foods are ingredients, their prices or chapters | `content/ingredients.json` | Rebuild, or edit the server's copy and press **Reload** |
| Change cutting or grilling recipes, chops, grill slots, serve range | `content/stations.json` | Same as ingredients |
| Change or add a food piece / station model | `tools/make_food_models.py` (boxes + colours, painted by `tools/blocky.py`) | Run it, check `build/model_sheet.png`, rebuild |
| Add or change a licence, its price or icon | `content/licenses.json`, plus `"license"` on the ingredients it covers | Same as ingredients |
| Change the coins | `content/settings.json` `coins`, `content/items.json`, `tools/make_coins.py` (paints the textures) | Run `python tools/make_coins.py`, rebuild |
| Add a customer type or names | `content/customers.json` | Rebuild |
| More or different human customers | `python tools/make_humans.py <count>` (outfits from the game's character creator), then add `Burgeria_Human_NN` entries to `customers.json` | Rebuild |
| Change default settings | `content/settings.json` | Rebuild (or just use `/burgeriaadmin`) |
| Add a Burgeria item or block | `content/items.json` (+ a PNG in `content/textures/`) | Rebuild |
| Add a setting to the admin screen | the `FIELDS` list in `src/main/java/dev/burgeria/ui/AdminPage.java` | Rebuild |
| Change a screen's layout | `src/main/resources/Common/UI/Custom/Burgeria/*.ui` | Rebuild |

**Ingredient entry** (any Hytale item id works):

```json
{ "item": "Burgeria_Tomato_Slice", "type": "veggie", "price": 2, "extraPrice": 1, "favor": 0.9, "chapter": 1, "license": "starter",
  "raw": ["Plant_Crop_Tomato_Item"] }
```

- `item`: what customers order, usually the prepared piece.
- `raw`: items that also count for this layer, for half the points and price.
- `type`: `bun`, `main`, `veggie`, `sauce` or `extra`.
- `bottom`: on a top bun, the item id of its bottom bun.
- `chapter`: the ingredient unlocks at reputation chapter N.
- `license`: the `licenses.json` id a player must own to sell it. Leave it out to make it always sellable.

**Items.**
- Each entry in `content/items.json` becomes an item JSON, an icon, a name and a model.
- `"food": {"hunger": 4}` makes an item edible.
- `"interactions": {"Secondary": "<type>"}` hooks right-click to a Java interaction.
- A `recipe` block sets where the item is crafted: `bench`, `category`, `time`, `input` and `count`.
- `"model"` gives an item a real 3D model instead of a flat sprite (see the top of `tools/generate_assets.py`).

**3D models.** The spatula was modelled in the Simple GLB Editor (`I:/Projects/tools/simple_glb_editor_app`). It's built from cubes along +X, handle at −X, and saved as `content/models/burgeria_spatula.bbmodel`. Convert it with:

```
python tools/bbmodel_to_blockymodel.py content/models/burgeria_spatula.bbmodel content/models burgeria_spatula
```

That writes the `.blockymodel`, its texture and an `_icon.png`. The result is held like Hytale's shovel.

The food pieces, the knife and the three stations are made in code by `python tools/make_food_models.py`, using `tools/blocky.py`. Each model is a list of boxes with a colour and optional painted marks (seeds, sesame, grill stripes, veins, planks…). The script writes the models to `content/models/` and a preview of all of them to `build/model_sheet.png`. In `items.json`, a block with `"model": "models/<name>"` becomes a 3D furniture-style block that turns to face you when placed. The Licence Book uses the game's own book model with our texture, painted by `tools/make_book.py`.

## Foods and blocks from the modpack's mods

Three scripts read the Minecraft pack's mods (`../mods`) and convert what Hytale doesn't already have. Re-run them after changing the pack, then rebuild:

| Script | What it makes |
|---|---|
| `python tools/import_fd_models.py` | Kitchen Stove, Grill Pan and Cooking Pot, from Farmer's Delight's own 3D models and textures |
| `python tools/import_mod_foods.py` | 50 foods from Farmer's Delight, Vintage Delight, Youkai's Homecoming, Crabber's Delight, PizzaCraft and others. Their flat 16×16 sprites are extruded into 3D models. Also brings their Cutting Table, Grill Pan, Cooking Pot and Cooking Bench recipes. Writes `content/imported/items.json`, `stations.json` and `report.txt` |
| `python tools/import_fd_blocks.py` | 6 produce crates, the rice bag and rice bale, 10 wooden cabinets (18-slot storage), and 6 feasts (Roast Chicken, Honey Glazed Ham, Shepherd's Pie, Rice Roll Medley, Stuffed Pumpkin, Sweet Berry Cheesecake) with their real 3D models. Writes `content/imported/blocks.json` |

Items Hytale or Burgeria already has (tomatoes, onions, rice, cheese, apple and pumpkin pies, hay, the straw basket…) are mapped to the Hytale item instead of being imported: see `MAP` in `tools/import_mod_foods.py`. A recipe is kept only when all its ingredients exist. `generate_assets.py` adds everything in `content/imported/` to the build.

Sounds work like the Minecraft pack: Farmer's Delight's own knife, sizzle, add-food and boiling sounds (copied to `content/sounds/` by `import_fd_blocks.py`), the Kitchen Stove crackles like a campfire, and burger layers make Some Assembly Required's soft "plop" (lettuce rustles). Food on a station lies still and flat where it belongs: on the board, on the pan's floor, in the pot, and stacked layer on layer on the Prep Station and the counter. The stove is always hot: standing on it burns (`stoveDamage` in `stations.json`, per second; 0 turns it off) unless you sneak.

The textures, models and sounds come from those mods. Check each mod's licence before you publish the Hytale mod.

## Custom Burgeria foods (later)

The Minecraft pack's own foods are already converted. They're waiting in `content/later/`:
- `custom_items.json`: 117 items with textures and recipes.
- `ingredients_custom.json`: their ingredient entries.

To bring one in, move its entry into `content/items.json` and add an ingredient entry for it.

## Plans and bugs

- `planned updates/pending/<version>-<name>.md`: one file per update that is still being built or only planned,
  with its features as a checklist. The version comes first, so the files sort in update order.
- `planned updates/done/`: updates whose every item is implemented and checked in game (0.1.0 so far).
- `bugfixing/bugfixing.md`: only bugs (things that are broken or look wrong), Open and Fixed.
- `bugfixing/bug_images/`: screenshots of the open bugs, linked from bugfixing.md. Delete them once a fix is confirmed.

Current plans: 0.5.0 Kitchen and automation (built, being tested in game), 0.6.0 Dining room, reviews, packaging,
nuggets and wraps, 0.7.0 Housing and employees, 0.8.0 Banking, 0.9.0 Full automation with Orbitech 0.7.1, and 1.0.0
Burgeria Machines (Burgeria's own power system, Orbitech no longer needed).

## Layout

```
planned updates/         update plans: pending/ and done/ (see "Plans and bugs")
bugfixing/               bugfixing.md and bug_images/
content/                 your data (edit this); content/later/ = custom foods for later; content/imported/ = generated from the mods
tools/                   content -> Hytale assets generator, model makers (blocky.py, make_food_models.py), KubeJS importer, modpack importers (import_*.py)
src/main/java/dev/burgeria/
  data/                  JSON loading and saving (BurgeriaData, Json)
  game/                  order rules ported from the pack (OrderLogic, trends, coins)
  counter/               counter block, customer queue, spatula and counter interactions
  station/               cutting table, campfire grill, prep station (StationManager, StationBlock, Use interaction)
  licence/               Licence Book interaction
  ui/                    counter, menu, licence book and admin screens
  command/               /burgeriaadmin
src/main/resources/
  manifest.json          plugin manifest
  Common/UI/Custom/Burgeria/   .ui layouts for the screens
```

## Not ported yet

- Custom Burgeria foods (see above).
- Pizza, snacks and special customers.
- Employees and burgerbots: planned for 0.7.0.
- The bank and mini banker: planned for 0.8.0.
- Certificates and the crowbar.

`.gitignore` leaves out everything that is not part of the project: build output (`build/`, jars), Python caches,
assistant session files, editor and OS files, and logs. Plans and bugfixing/ are kept.
