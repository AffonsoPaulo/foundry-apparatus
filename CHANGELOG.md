# Changelog

Every notable change to Foundry Apparatus, newest first. Versions follow [Semantic Versioning](https://semver.org/);
before 1.0.0, any release may change the pack format without a migration.

## [Unreleased]

### Added
- Gauges draw what they hold: a fluid's texture and colour, a Mekanism chemical's own icon and tint, Ars Nouveau Source's texture; animated textures stay animated. A gauge's style chooses another look for the whole storage (`fill_texture`, `fill_sprite`, `fill_color`) or per substance (`substance_fills`). Addons give their types a look through `ResourcePresentationAdapter`'s new `texture`, plus `fillSprite` and `tint`, which gauges now read.
- With Mekanism installed, chemicals in machine recipes are ingredient slots in JEI and EMI (hover and click for recipes and uses) instead of text lines.
- The multiblock preview in JEI and EMI is interactive: drag to turn and tilt, zoom with the wheel or + / −, pause or resume, step through layers, right-click to reset. Hovering a block outlines it and names it with its tag and properties; clicking it opens its recipes. The view is kept while the viewer is open. A multiblock's new `preview` (`yaw`, `pitch`, `spin_speed`, `paused`) sets how it starts.
- The recipe viewer categories and the preview buttons use the mod's own icons instead of vanilla items; a block with no item shows an empty slot instead of a barrier.
- The World Interactions page in JEI and EMI shows what the player sees instead of the rule's steps: what to do (item and machine as slots), the conditions visible in the world, and the results with real items (a changed block as from → to, dropped items, spawned creatures), with chance and delay. Variables, events, particles and sounds are hidden, and a rule that only changes a variable is not listed. A rule's (or trigger node's) new `viewer` block sets a title, lines of its own, steps to show anyway, highlighted items, or hides the rule.
- Item machines take a `toggle`: using the item (sneak + use by default, or use) flips one of its boolean variables, saved in the item, with an optional glint while on and an action-bar message. Storages take `active_while`: automatic eject and pull (and an item machine's charging) run only while that boolean variable is true. The example Portable Charger now switches its charging on and off with sneak + use.
- An item machine whose energy storage has `auto_eject` is a portable charger: it charges the holder's other items (hands, armour, inventory), at most `max_output_per_tick` per tick, and spends nothing with nothing to charge. The example Portable Charger now does this (its demo recipe that only burned energy is gone).
- `recipe_import` brings a source recipe's extra and chance outputs along (Create milling, Immersive Engineering crusher byproducts); `"secondary_outputs": "drop"` keeps only the main result, and a recipe with more different outputs than the machines' output slots is left out with the reason.
- `source.radius` on an Ars Source storage sets how far that machine looks for jars and relays (0: only touching ones), capped by the server's radius.
- `controller_io` on a controller multiblock chooses whether pipes reach the controller itself; by default they do only when the pattern has no hatch.
- `/foundry hand` and `/foundry fluid` show copy buttons: the id, the JSON entry, the JSON entry for one, and the KubeJS and CraftTweaker forms.
- Clicking a machine's progress arrow opens its recipes in JEI or EMI; `"show_recipes": false` in the arrow's `params` turns it off.
- While a multiblock is formed, its blocks stop answering clicks of their own (no lodestone compass, no lever, no axe stripping); `"block_interaction": "kept"` on a pattern symbol keeps a block working as usual.
- A GeckoLib machine without its own `shape` takes its hitbox from the model's cubes.
- `overlay` on a multiblock pattern symbol draws a texture or model over its blocks while the structure is formed, even over vanilla blocks, on clients only.
- `recipe_import` reads Create's processing recipes (crushing, milling, pressing, cutting, washing, haunting, polishing, compacting, mixing) when their result is certain, and Immersive Engineering's crusher when it has no secondary outputs.
- JEI and EMI show every multiblock's structure (layers, blocks needed, assembly tool) and the world interactions of machine logic.
- Tested with FTB Chunks: a machine whose owner isn't in a claim's team can't change blocks there, and its explosions spare the claim.
- Chargers and fluid-filling machines from other mods can charge and fill item machines (their exposed energy and fluid storages).
- JEI and EMI draw a grid recipe's grid, and the "+" button checks that you carry its items.
- The recipe viewers' "+" button now fills grid recipes (one item per pattern cell) and item machines.
- A problem in a typed KubeJS machine recipe is reported at the script line that made it.
- Hatches can move resource types that integrations add, such as Mekanism chemicals, with the same `direction` and `max_transfer_per_tick` rules.
- Foundry declares its optional integrations (Mekanism, Ars Nouveau, JEI, EMI, Jade, KubeJS, CraftTweaker) in its mod metadata.
- `recipe_import` reads Mekanism's crushing, enriching and smelting recipes (the input's item or tag and amount, the result's count), through an adapter active only with Mekanism installed.
- Item machines can have moving parts (`animated_parts` with `state` drives), drawn on the item in the inventory, the hand and on the ground; state-change bursts (`transitions`) take coloured dust too. The example pack shows them: the Pocket Furnace lights up while it smelts, the Hand Grinder spins a wheel, and the Fluid Mixer gives off blue dust.
- State particles can be coloured dust: an emitter with `"particle": "minecraft:dust"` takes a `color` (`#RRGGBB`) and a `scale`. `color`/`scale` on another particle, and `states.idle` or `light_level` on an item machine, are refused because they would do nothing.
- Item machines change their look with their state: `visual.states` (`running`, `paused`, `errored`) picks another texture or model for the item while it works, through the `foundry_apparatus:status` item property.
- **KubeJS typed machine recipes.** `event.recipes.foundry_apparatus.machine_recipe(machines, outputs, inputs?, duration?)`
  (also as `event.recipes.foundry_apparatus.machine(...)`) with item strings (`'2x minecraft:coal'`, `'#c:ores/iron'`),
  stacks, fluids or recipe-file objects, plus `.input()`, `.output()`, `.machine()`, `.condition()`, `.priority()`,
  `.duration()` and the other fields as methods. The one-object form keeps working.
- **KubeJS filters find machine recipes.** `output` and `input` filters, `replaceInput`/`replaceOutput`, and a new
  `machine` filter key work on machine recipes. A removal or replacement with `machine` that matches nothing warns
  (`FA-COMPAT-013`); `findRecipes`/`countRecipes` never do.
- **KubeJS hooks.** Startup scripts declare logic conditions and actions in `FoundryApparatusEvents.registerHooks`; they
  become `foundry_apparatus:kubejs/<name>` logic words. Server scripts give them behaviours in
  `FoundryApparatusEvents.bindHooks`, bound again on every `/reload`. Each call is one logic step under the logic limits;
  an unbound hook (`FA-COMPAT-014`) reads as unknown and a throwing one is switched off until `/reload`
  (`FA-COMPAT-015`). Without KubeJS a hook step is disabled with `FA-COMPAT-001`.
- **CraftTweaker typed machine recipes.** `<recipetype:foundry_apparatus:machine_recipe>.addRecipe(...)` and
  `.builder(name)` (fluids, energy, chances, conditions, priority), plus `removeByMachine`, `removeByOutput` and
  `removeByInput`, which warn (`FA-COMPAT-013`) when they match nothing.
- The validator warns (`FA-PF-019`) when a logic step uses `"anchor": "target"` under a trigger that never points at a block, so the step would be skipped every time.
- Recipe viewer layout per machine (`recipe_viewer`): input and output columns, a vertical flow, the arrow (hidden, another sprite, its size), a background texture, exact spots for each part, resources shown as text, and the minimum width. JEI and EMI both follow it; without it, recipes look as before. Text lines now name items, fluids and addon types (through a presentation binding) instead of printing their ids.

- **Jade on every block of a multiblock.** Casings, hatches and every other block of a formed multiblock now show
  their machine in Jade, and a block that several wall-sharing multiblocks own lists them (`Shared by: ...`, up to 4;
  `inspection.shared_walls` turns it off). Jade only gets a machine's details for a block the player can see.
- **Choose what Jade shows per machine.** A machine's `inspection` takes a ready profile (`full`, the default,
  `compact`, `minimal`, `hidden`) or an object that turns the state, reason and progress lines on or off, picks the
  storages and variables to list (in place of Jade's own item, fluid and energy lines) and adds up to 4 lines of your
  own, filled with variable values. Unknown storages or variables are reported (`FA-SCH-004`).
- **Ready-made machine effects, effects while formed, and effects on state changes.** `visual.effect_presets` names
  ready-made particles and loops (`furnace`, `smoke`, `steam`, `sparks`, `bubbles`, `magic`, `hum`, `error_smoke`).
  On a multiblock controller, particle and loop `states` can name `formed` and `unformed`. `visual.transitions` sends
  a one-shot sound and/or particle burst when the machine enters a state, or when its structure forms or comes apart.
- **Server settings for machine effects.** `effects.one_shot_cooldown_ticks` (default `4`) spaces one machine's repeated
  event sounds and state-change effects, and `effects.max_per_machine_per_tick` (default `64`) caps the effects one
  machine sends per tick.
- **Machine effects in one message to the players who can see them.** Logic's `spawn_particles` and `play_sound` and
  the machines' event sounds now travel as one `apparatus_effect` message per machine per tick, sent only to players
  whose game has the machine's chunk; a repeat in the tick is sent once and a machine sends at most 64 effects a tick.
  Particles follow each player's particle density setting, and `play_sound` accepts sounds a resource pack declares.
- **Foundry Apparatus as the creator mod of pack items.** Pack blocks, items and item machines report
  `foundry_apparatus` as their creator mod, so JEI shows **Foundry Apparatus** as their mod instead of the pack's
  namespace (unless the pack is named with attribution turned off). EMI has no such hook and still shows the namespace.
- **API jars for addon developers.** The public API v1 ships as `foundry-apparatus-api-v1` (declarative, no Minecraft
  classes) and `foundry-apparatus-api-v1-mc` (one per Minecraft version), each with sources and Javadoc, versioned with
  the mod and attached to each release. The repository to publish them to is a property (`foundry.api.repoUrl`).
  Every pull request compares both jars with the latest release's (report-only before 1.0.0) and compiles the test addon
  against them alone.
- **Portal cookbook and gaps.** New Cookbook section: add, replace and remove a machine recipe, a recipe with a Mekanism
  chemical, one with Ars Nouveau Source (each in JSON, KubeJS and CraftTweaker), crafting recipes for machines, and a
  tour of the official example pack. The machines page now gives the overclock formula with a worked example, and the
  installation page says plainly that shader packs have not been tested yet.
- **Load findings in the report.** A machine whose saved state had storages kept aside (`FA-RT-003`), contents over a
  smaller capacity (`FA-RT-004`), a newer or unreadable save (`FA-RT-002`, `FA-RT-014`) now writes the code to the server
  log and to `/foundry report`, at the machine's file. Redstone storages and entries on item machines are reported at
  startup (`FA-RT-009`).
- **Clearer diagnostics.** `FA-RT-054` names a refused offset as written (`[0,12,0]`); the suggestions of `FA-EDIT-002`,
  `FA-TOOL-010`, `FA-RT-058`, `FA-SEC-002` and `FA-PF-015` now match what the mod checks.
- **`/foundry integrations`.** Lists every optional integration (active with its version, not installed, or failed with
  its reason) and every third-party extension with the API version it needs and its accepted and refused registrations.
- **CraftTweaker machine recipes.** Scripts add machine recipes with
  `<recipetype:foundry_apparatus:machine_recipe>.addJsonRecipe(name, {...})` and remove any machine recipe with
  `removeByName`, the pack folder's included. Script recipes are checked like recipe files and attributed to CraftTweaker.
- **KubeJS machine recipes.** Scripts add machine recipes with `event.recipes.foundry_apparatus.machine_recipe({...})`
  or `event.custom({...})`, and remove any machine recipe by id, the pack folder's included. Script recipes are checked
  like recipe files; their problems show in `/foundry report` and `/foundry recipes` attributes them to KubeJS.
- **Jade machine info.** Looking at a machine shows its state and progress, why it stopped, its experience and
  addon storages, and the variables marked `hud_visible`. Any block of a multiblock without a controller answers for
  its machine. Answers
  are cached per block (`integrations.jade.cache_ticks`) and capped per player
  (`integrations.jade.max_requests_per_second_per_player`), and only blocks of a machine are ever asked about.
- **EMI.** The same machine categories in EMI, with the machine's item as workstation, a filling arrow over the
  recipe's duration, and the same "+" button and rules as JEI. EMI skips JEI's copies of these categories.
- **JEI.** Every machine gets a recipe category in Just Enough Items, with its item as catalyst, items and fluids as
  ingredients, other resources as text, and tooltips for chances, per-tick rates and kept inputs. The "+" button moves
  a recipe's items from the player's inventory into the open machine; the server checks the move with the same rules
  as a manual click, each craft is all-or-nothing, and Shift moves up to 64 crafts. Grid recipes and item machines
  don't offer it yet.
- **Ars Nouveau Source.** With Ars Nouveau installed, machines can hold `foundry_apparatus:source` storages. Nearby
  Source jars feed them every `integrations.ars_nouveau.source_transfer_interval_ticks` within
  `integrations.ars_nouveau.source_provider_radius` (within the storage's direction, exposure and per-tick input limit);
  Ars Source relays move Source in and out, and recipes can consume Source. GameTests run in a third profile
  (`-Pfoundry.gametest.mods=ars_nouveau`).
- **Addon discovery.** Foundry now finds addons on its own: a mod lists its `FoundryExtension` (and, for how its types look and connect, `FoundryMcExtension`) in a `META-INF/services` file, and Foundry runs it once while the game starts, before any block is registered. Each extension belongs to the mod in the jar that holds it (a jar with no mod or several mods is refused, `FA-API-005`); Foundry's own extension runs first, then addons in a fixed order, so client and server always agree. A broken service entry or a constructor that throws is reported and never hides the other addons. Foundry's optional integration modules run inside the same window, each on its own: a module whose target mod is missing is skipped (`FA-COMPAT-010`), one that fails is switched off alone and leaves nothing behind (`FA-COMPAT-011`), and a target version outside the tested range warns (`FA-COMPAT-012`). New portal page "Extending Foundry".
- **Mekanism chemicals.** With Mekanism installed, machines can have `foundry_apparatus:chemical` storages (one chemical at a time, `long` millibuckets) that Mekanism tubes, tanks and machines fill and drain through Mekanism's chemical handler, following sides, direction, `automation.exposed` and per-tick limits. Recipes can use chemicals as inputs. The official example pack gains `example:chemical_infuser` (loaded only with Mekanism), and `infused_obsidian` now runs on it. Machine faces now offer addon resource types to their bound connectors, and addon storages accept an `automation` block (per-tick limits, default sides) like fluids do; `auto_eject`/`auto_pull` on them is reported as having no effect.
- **GameTest profiles use separate game directories** (`run/gametest/` and `run/gametest-<mods>/`), so a world saved with an optional mod's content never reaches another profile.
- **Chemicals are `foundry_apparatus:chemical`.** Foundry's optional native types (`foundry_apparatus:chemical` for Mekanism, `foundry_apparatus:source` for Ars Nouveau) now report `FA-COMPAT-001` naming the mod they need when it is missing, instead of an unknown type. The official example recipe `infused_obsidian` uses `foundry_apparatus:chemical` (it used `mekanism:chemical`). The type itself arrives with the Mekanism integration.
- **GameTests run in two profiles.** CI runs the GameTest server a second time with Mekanism loaded (`-Pfoundry.gametest.mods=mekanism`), running only the optional integrations' tests; the default run has no optional mod and checks that.
- **Kept contents have a size budget.** Contents a machine keeps aside for storages it no longer has (removed from its file, or of a missing mod's type) now stay within `item_state.max_bytes`: over it, the largest give up their items, which drop next to the machine the first time it runs, with `FA-RT-005` in the server log. Fluids, energy and addon contents always stay kept. Before, this budget was documented but not applied.
- **Offline validation knows addon content.** The catalog exported with `/foundry export` already listed the resource types, conditions, triggers, actions and widgets the game's extensions registered; offline validation (`validatePack --catalog`) now reads them, so a pack using an addon's types no longer fails with `FA-REF-001` outside the game. An addon entry marked `active: false` is treated as unavailable (`FA-COMPAT-001`); a failed extension's content never reaches the catalog, so offline it reads as unknown. Offline, an addon action is checked by id and parameters only.
- **Integration settings.** Five new server settings (Ars Nouveau Source transfer cadence and radius, recipe-viewer transfer rate limit, Jade info cache and request cap) and one client setting (how many 3D multiblock previews the recipe viewer keeps). They are read by the integrations, which arrive later.
- **Minecraft-facing extension API (groundwork).** `dev.affonso.foundryapparatus.api.v1.mc` adds `FoundryMcExtension`, `McExtensionRegistrar` (bind how an addon type looks and how it connects to other mods, plus client-only setup), `ResourcePresentationAdapter` and `ExternalConnectorBridge`, with `NeoForgeConnectorBindings` to tie a bridge to a NeoForge capability. A mod may bind only types it registered, once each (`FA-API-010`, `FA-API-003`), and an extension that throws keeps none of its bindings (`FA-API-006`). The `FA-API` error pages now say these errors come from an addon's code. Nothing uses the bindings yet; the connector shape may still change before 1.0.
- **Addon storages.** Machines can declare storages of resource types registered by addons. The addon creates the storage and saves its contents through its own codec; recipes consume and produce them, and the comparator, the screen gauges, breaking and `/foundry` handle them. If the addon is removed or its codec can't read old contents, the contents are kept untouched (`FA-RT-003`) and come back when they can be read again.
- **Addon conditions and actions run.** Conditions and actions registered by an addon now run in machine logic, under the same limits and trace as built-in ones, and addon conditions also gate recipes; a machine held back by an addon condition checks again every second while it sleeps. A failure inside addon code is `FA-API-009`: only that step is skipped (a condition reads as unknown, an action as not applied). Types of an installed mod whose extension failed to register are disabled with `FA-COMPAT-001`, like those of a missing mod, instead of being reported as unknown.
- **Public extension API v1 (groundwork).** The declarative part of the addon API now exists in `dev.affonso.foundryapparatus.api.v1`: `FoundryExtension`, `ExtensionRegistrar`, `RegistrationResult`, `ApiVersion`, resource type definitions with an `ExtensionStorage` interface, storage factory and codec, and custom condition, trigger, action and GUI widget factories. Foundry's own resource types and vocabulary now register through the same registrar and rules. Every refused registration is an `FA-API-001`–`007` error in the startup report (wrong API version, id outside the owner's namespace, duplicate, too late, unknown owner, extension crashed, malformed); an extension that crashes loses everything it registered, and the others are untouched. Addon discovery is not active yet. Parameter descriptors gained a default value and a description.
- **`FA-RT-062`:** when the game starts, a machine particle the game doesn't know, or one that needs extra data (such as coloured dust), is reported as a warning instead of being skipped silently. GeckoLib models now hold still with the player's `decorative_animations` off or past `animation_cull_distance`, like moving parts.
- **GeckoLib models (`visual.skeletal`).** Single-block machines draw an animated GeckoLib model in place of their block model on clients that have GeckoLib (optional dependency, client only). The animation named for the machine's state loops, and `play_animation` events trigger the named one-shot animations, from data the client already has: no new payload and nothing on the server. New required field `texture`. Without GeckoLib the `fallback` is drawn and the loader reports `FA-COMPAT-001`. The bridge class is created by name only when GeckoLib is loaded, and nothing is registered either way, so client and server registries never depend on it.
- **Multiblock auto-builder.** With the build guide shown, the "Build it for me" key asks the server to place the missing blocks (new `auto_build_request` / `auto_build_report` payloads). The server plans every position itself, checks reach, cooldown and one task per player, and places up to `auto_build.max_blocks_per_tick` blocks per tick through the player's own placement, so protection mods can refuse. Survival takes one item per placed block; nothing is broken; two-block blocks are skipped; a chat line reports what was placed, missing and in the way. Spawn protection and the world border are checked per block; directional blocks are turned like the structure (tags included); the build stops if the controller is broken or on `/reload`.
- **Multiblock build guide.** Sneak-using an unformed controller with empty hands shows a see-through guide of the missing blocks, from the server's pattern (new `multiblock_hologram` payload, at most 4096 cells). It starts in the closest orientation, hides when the structure forms, after `/reload`, in another level or past `hologram.max_distance`. Key bindings switch between all layers and one layer (`H`), move the layer and rotate.
- **Wrong blocks are outlined in the world.** A failed formation (controller, assembly tool) or `/foundry structure check` outlines every wrong block, coloured by what is wrong (missing, wrong block, wrong state, owned by another structure), for 10 seconds and only for that player. New `multiblock_diagnostic` payload, at most 64 positions, rate-limited to one every 10 ticks per player.
- **Shared multiblock walls.** `wall_sharing` is active: structures of controller multiblocks that both set it may share blocks (up to 8 per block), while controllers and hatches always stay with one structure; controllerless multiblocks refuse it. Breaking a shared block unforms every structure using it. Refusals name the reason: only one machine shares walls, or the block is a controller or hatch.
- **Structure checks know what is wrong.** Each problem is now missing, wrong block, wrong state or owned by another structure, and the check counts every problem even when it lists only the first ones.
- **Silencing and variable upgrades.** Upgrade items can take `silence` (share of the machine's sound volume removed per item; the loop and event sounds get quieter, and a fully silenced machine plays none) and `variables` (machine number variables raised above their default while installed, applied whenever the installed upgrades change). Upgrade tooltips show both.
- **Particles and sounds by state.** `visual.particles` and `visual.sounds` now play. Particles and the looping sound are made by each player's game from the block's state (no network traffic; particles follow the client's distance, density and per-second options; the loop stops on its own). Event sounds (`placed`, `broken`, `formed`, `disassembled`, `recipe_started`, `recipe_completed`, `errored`) are played by the server, at most once every 4 ticks per event and machine. Defaults fill what is left out (state `running`, top centre, one particle every 5 ticks). Pack sounds declared in `sounds.json` work. A machine with only particles or a loop now carries the `status` block property. Item machines, controllerless multiblocks and pack blocks and items refuse `particles` and `sounds`, which could not play there.
- **Animated parts follow progress, variables and events.** `progress`, `variable` and `event` drives now play: the server sends players near the machine its recipe progress, the variables its parts read and the events fired by the `play_animation` logic action, only when something changes (players' games carry the progress on while the recipe runs). Machines whose parts only use `state` drives send nothing extra. These drives no longer report `FA-COMPAT-006`.
- **Parallel batches.** A machine with `upgrades.max_parallelism` (and upgrades with `parallelism`) runs several batches of one recipe at once: as many as its inputs allow and its outputs fit, everything multiplied except catalysts, tools and redstone levels, each batch rolling its own chances. Recipes opt out with `"allow_parallel": false`; shaped grid recipes always run one batch.
- **Animated parts are drawn.** Machines with `visual.animated_parts` get a part renderer: each part is its own model, placed with the block's facing and moved by its `state`-driven animations, held still beyond the client's `visuals.animation_cull_distance` or with `visuals.decorative_animations` off. A machine with parts carries the `status` block property even without per-state looks. `progress`, `variable` and `event` drives still report `FA-COMPAT-006` until the client receives them.
- **Animated parts: motion rules.** `visual.animated_parts` is now read into the machine model, and a pure evaluator computes how each part moves (channels per axis, event > state > progress/variable precedence on one channel, smooth sampling between ticks). Nothing is drawn yet: the renderer comes next. The schema and the *Machines* page describe the exact rules.
- **Capacity upgrades.** An upgrade with `capacity` grows a machine's energy, fluid and experience storages, capped by `upgrades.limits.max_capacity`. Removing it never destroys contents: the storage stays over-full and refuses more until it drops. The example pack adds a Capacity Upgrade for the Fluid Mixer. An over-full storage stays whole across saves, and capabilities report a capacity never below the contents.
- **Overclock.** A machine with `upgrades.overclock` runs recipes faster for more energy, in tiers (`standard`, `perfect` or your own `speed_per_tier` and `cost_per_tier`). It picks the highest tier its stored energy or its recent energy inflow can pay for, and drops one tier, keeping progress, when energy runs short. Recipes opt out with `"allow_overclock": false`; recipes using fluid or items per tick never overclock.
- **Upgrade caps and bonus chance work.** `upgrades.limits` (`max_speed`, `min_efficiency`, `max_bonus_chance`) now caps the installed upgrades, and an upgrade's `bonus_chance` adds percentage points to chance outputs. `/foundry inspect` shows the bonus and the batch limit.

- **Machine logic is on.** Machines now run their `logic`: rules react to recipes, variables, clicks, redstone, neighbours, the weather and time of day, areas, explosions, lightning and landing blocks, and change variables, storages, redstone, light and the world (as the owner) under the server's limits. A new guide, *Machine Logic*, walks through it.
- A structure without a controller that forms by itself now belongs to the player who placed its last block, so its logic can change the world.
- Machine logic's `damage_entities` and `apply_effect` act as the machine's owner: the damage is credited to the owner, each target is checked against protection where it stands (not only at the area's center), and with PvP off (or between players on the same team that can't hurt each other) players are spared from damage and harmful effects. Helpful effects still apply.

- Particles, sounds and animations from machine logic are coalesced per machine per tick (the same effect twice is sent once), up to `logic.max_cosmetic_effects_per_machine_per_tick` (default 8) in `foundry_apparatus-server.toml`.
- `/foundry trace` shows a condition that could not be checked (such as a block in an unloaded chunk) as "could not check", and operators get each traced machine's warnings at most once a second, no longer hidden by other machines of the same type.

- New warning `FA-PF-018`: a `player_interact` rule that wants an item in hand while sneaking. A sneaking player holding an item uses the item instead of clicking the machine, so the rule does not fire.
- Redstone and neighbour triggers, and the `set_redstone_output` and `set_light_level` actions, are refused (`FA-SCH-002`) on multiblocks without a controller: they have no block of their own for a signal to reach or leave.
- `formed` and `disassembled` rules run at the start of the tick after the structure changes, never in the middle of the block change that caused it.
- A description of each machine's physical interactions (clicks with an item, items thrown in, landing blocks, explosions, lightning) for recipe viewers to show.
- `/foundry trace on|off|[limit]` records what a machine's logic does and prints its last runs: the rule, each condition's answer, each action done or blocked with its code, and the time taken. Operators tracing a machine also get its runtime warnings in chat.
- New warning `FA-PF-017`: a `neighbor_changed` rule whose `offset` does not touch the machine, so it can never fire.
- Machine logic reacts to explosions and lightning nearby, falling blocks landing in an area and items thrown into an area, optionally only items lying in a given fluid.
- Machine logic reacts to the time of day being reached, weather changes and entities entering an area (checked on staggered ticks, never firing just because the machine loaded), and the `entity_count` condition now honours its `entity` filter.
- Machine logic reacts to redstone changes (with level ranges and rising edges), neighbouring block changes, clicks on the machine (optionally with a given item) and uses of an item machine. Rules raised by world updates run at the start of the next tick, never in the middle of the update.
- Machine logic can set the machine's redstone output (optionally for a number of ticks, kept across saves) and its light level, on block machines and controllers.
- Machine logic can change the world as the machine's owner: placing, breaking and transforming blocks, dropping items, spawning mobs (with their spawn equipment), damaging, effects, controlled explosions, particles and sounds. Changes go through the game's break and place events, so protection mods decide; chunks are never loaded, and unbreakable blocks, containers and the machine's own blocks are never touched, explosions included. A machine without an owner changes nothing in the world.
- Machine logic is wired into block, structure and item machines: delayed steps survive saving and reloads, `fire_trigger` buttons fire `gui_button` rules, offsets turn with the machine's facing, and `insert_resource`, `extract_resource` and `block_at` work.
- Machine logic engine: triggers, conditions, variable/event/delay/world/cosmetic actions under the server's limits (cooldown, per-machine and server step budgets with deferral, recursion depth, radius, entity cap, owner checks).
- Groundwork for machine logic: delayed-step queue with saved game steps, execution trace, lifecycle events and world-action port. Saved `scheduled_actions` are now read as typed values, and step ids follow the published formula (`<logic_id>|<step path>`, with `rule/`, `node/` and `@<id>` paths).
- Variable buttons (`foundry_apparatus:button_toggle`) work: toggle, cycle, add, subtract or set a machine variable,
  checked on the server through the new `widget_trigger` payload (operation read from the server's layout, per-button
  cooldown, 10 clicks per 20 ticks per player, `FA-RT-058` on refusals). `fire_trigger` buttons stay accepted and
  ignored until machine logic runs.
- `/foundry machine set-var <name> <value>` (permission 4) sets a variable of the machine you look at or the item
  machine you hold, with typed parsing, clamping, suggestions and an audit log line.
- Machine variables are kept by the running machine: numbers stay in their range, strings within their allowed values,
  only non-default values are saved, and pack updates migrate saved values (`FA-RT-059` when one is reset).
- Recipe `conditions` with `variable_compare` (and `all`, `any`, `not` around it) now hold a recipe until the machine's
  variables allow it; a variable change wakes the machine.
- A client config, `config/foundry_apparatus-client.toml`, where each player tunes machine animations, particles, the
  build preview and one-shot sounds for their own computer. The visuals that read it arrive in a later release.
- `FA-PF-013` warns when a logic radius, area center or offset goes beyond the server's default maximum action radius
  (8 blocks), including conditions nested in `all`, `any` and `not`.
- Four official examples for machine logic and scaling in the example pack: the Thermal Press (typed variables, variable
  bar and text, the three button operations and a recipe that waits on a variable), the Storm Altar (the same logic as
  rules and as a node graph), the Overclocked Smelter (upgrade caps, overclock, parallel batches and a recipe that opts
  out of parallel) and the Animated Turbine (moving parts, particles and sounds).
- Ten diagnostics corpus cases for logic, buttons, overclock and animated visuals.
- A skeletal visual whose provider mod (GeckoLib) is not installed, and a logic type from a mod that is not installed,
  now warn with `FA-COMPAT-001` instead of passing silently or failing as an unknown type. A type a letter or two away
  from a known one is still reported as a typo (`FA-REF-001` with a suggestion).
- Machines, blocks, items, recipes and screens defined in JSON inside the `foundry_apparatus` pack folder, validated
  with clear diagnostics (`FA-*` codes) in game and offline.
- Single-block machines with item, fluid, energy, experience and redstone storages, side configuration, automatic eject
  and pull, comparator output, redstone control, upgrades and tiers.
- Multiblocks with a controller or without one (structure machines), hatches that also eject and pull by themselves, and
  a capture wand that writes a structure into a machine file.
- Item machines that work in the inventory, in the hand or while used.
- Customizable screens: panels, windows, side panels, themes and colors per storage.
- Recipe imports that turn every recipe of another type (such as smelting) into machine recipes.
- Grid recipes: item storages laid out as a grid of any size (up to 16 × 16) and recipes that match items by position
  (`shape` with a `pattern`) or exactly one item per slot (`ingredients`); imported crafting recipes keep their shape.
- Authoring commands: `/foundry reload`, `report`, `validate`, `machine inspect`, `give [filled]`, `capture` and
  `purge-missing`.
- The full machine logic vocabulary (20 triggers, 14 conditions, 23 actions) in `logic.schema.json`, validated in game
  and offline: which machine shapes each trigger and action works on, positions and areas, values read from variables
  (`{"var": ...}`), per-action `id` and `delay`, trigger `cooldown_ticks` and the `delay` node of node graphs. Machines
  start running logic in a later release.
- Logic buttons: `button_toggle` takes an `operation` (`toggle_variable`, `cycle_variable`, `add_variable`,
  `subtract_variable`, `set_variable` or `fire_trigger`), a `cooldown_ticks` and an `icon`.
- Server settings for logic, the multiblock auto-builder and logic buttons in `foundry_apparatus-server.toml`.
- Upgrade caps (`upgrades.limits`: `max_speed`, `min_efficiency`, `max_bonus_chance`, `max_capacity`), recipe opt-outs
  (`allow_overclock`, `allow_parallel`) and the full shape of `visual.animated_parts`, `skeletal`, `particles` and
  `sounds`, all checked now and taking effect in a later release.

### Fixed
- The example pack, the mod's fallback machine model and fallback item, and the Multiblock Capture Wand use the mod's own textures and models instead of vanilla ones.
- The example Fluid Input Hatch uses a solid copper texture: the copper grate's holes showed the sky through it with shader packs.
- An item machine reached by another mod (a charger's slot) writes its changes to the stack that mod holds now and counts as used, so it is no longer dropped from memory and rebuilt after 10 seconds.
- The build guide is one view for controller multiblocks: it outlines wrong blocks (red), wrong directions (yellow) and blocks of another structure (purple) by itself, with the right block see-through inside; no separate outlines come from the server any more (controllerless structures, which have no guide, keep them).
- Jade and machine item tooltips never repeat the same word ("Source: 5,000 / 5,000").
- A machine moves on to its next recipe in the tick the last one ends, so its running look (a lit furnace) no longer flickers off between recipes.
- One build guide: using an incomplete controller (sneaking or not) opens or closes it; it draws the missing blocks see-through and outlines the wrong ones until each is fixed (the outlines no longer stay 10 seconds after a second click). Its chat message has a [Build it for me] button.
- The build guide (hologram) is built into the chunk mesh, so it shows with Iris shader packs too.
- An idle multiblock controller says its structure is incomplete as soon as a block of it is gone (it kept its old idle reason, such as "No matching recipe").
- With hatches in a pattern, pipes no longer connect to the controller and fill it directly: the hatches are the ports.
- Breaking a hatch or a machine tells pipes at once, so they never stay joined to the empty spot.
- Side configuration has tabs for resource types of integrations (Mekanism chemicals, Ars Source).
- Jade shows a storage's readable name and its substance's name, and no longer repeats a chemical Mekanism already shows.
- A machine item's tooltip lists integration contents too (such as "Gas: 10,000 mB Oxygen").
- Side configuration faces are as big as slots, show the neighbouring block as it looks in the inventory, and the Eject and Pull buttons are small icon buttons with room around them.
- Other mods' chargers fill an item machine gradually: its storages follow `max_input_per_tick` and `max_output_per_tick`, and energy without them moves at most a 200th of its capacity per tick (it filled at once before).
- The example pack's machines, blocks and items each have their own look (vanilla models and textures), and the furnaces light up while running.
- Structure overlays are built into the chunk mesh: they no longer flicker when the camera moves and show with Iris shader packs.
- GeckoLib models stand on the block's floor (they were drawn half a block up), are no longer black, and no longer open a see-through hole in the block below.
- The JEI and EMI structure preview draws a GeckoLib controller with its block model instead of leaving its cell empty.
- Diagnostics in chat fit on short lines (the whole text is on hover), repeated notices of one file share an entry, counts say "1 error", and pages have previous and next buttons.

- Machine recipes whose game id differs from the file's `id` (script recipes, datapack recipes) no longer lose `shape`,
  `allow_overclock` and `allow_parallel` when they are indexed.
- Loading a formed multiblock controller no longer announces its structure as newly formed, so logic rules
  on the `formed` trigger and the `formed` sound and effects don't run again each time its chunk loads.
- The `formed` and `disassembled` event sounds now play on multiblocks without machine logic: the structure change was
  only announced when the machine had logic.
- **`anchor: "target"` works.** `block_at` and the world actions with `"anchor": "target"` now count their offset from
  the block the trigger points at (the changed neighbour, the clicked block, the block an item machine's holder looks
  at, or where an explosion, lightning bolt or falling block happened) instead of from the machine. Delayed steps and
  events raised by the rule keep the target; a firing without one skips the step (`no-target` in `/foundry trace`), and
  a target beyond the action radius is refused with `FA-RT-054`.
- **Multiblock outlines:** they no longer crash the client (the outlines are drawn after particles, where the game passes a pose stack), they disappear as soon as the structure forms, and they no longer replace the action bar line that names the first wrong block.
- Variables raised by upgrades no longer reset when the machine loads: the bonus already applied is saved with the machine, so a value machine logic set while the upgrades were installed survives saving and loading.

### Changed

- The client setting `sounds.one_shot_cooldown_ticks` is gone. It was never read; the server's
  `effects.one_shot_cooldown_ticks` decides how often a machine repeats a one-shot sound.
- **Network protocol version 2.** Every payload is now registered with version "2" (spec 003 changed the shape of `menu_delta`). A client and a server on different versions are refused while connecting, with NeoForge's message naming the mod and both versions.
- **Upgrades now have default caps:** recipes run at most 16 times faster and energy never drops below a quarter (it was 10%), unless the machine sets its own `upgrades.limits`.
- Logic comparisons use `op` with `eq`, `ne`, `lt`, `le`, `gt` or `ge` (was `operator` with `==`, `<`…), and
  `state_changed` uses `from`/`to` (was `state`). Old files are reported with `FA-SCH-011` and `FA-SCH-002`.
- `upgrades.overclock` follows the contract: `max_tiers` (`0` to `8`) is required, `speed_per_tier` is more than `1`
  and up to `16`, `cost_per_tier` is `1` to `64`, and a `preset` cannot be mixed with explicit factors (`FA-SCH-002`).
  `max_parallelism` and an upgrade item's `parallelism` go up to `256`; `bonus_chance` is `0` to `100`; `capacity` is a
  bonus (`0.5` = half the base capacity more), like `speed`.
- `visual.sounds` is an object (`loop`, `events`) instead of a list.
