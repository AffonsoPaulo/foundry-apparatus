# Foundry Apparatus

[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1-62B47A?style=flat-square)](https://www.minecraft.net/)
[![Loader](https://img.shields.io/badge/Loader-NeoForge-orange?style=flat-square)](https://neoforged.net/)
[![License](https://img.shields.io/badge/License-PolyForm%20Shield%201.0.0-blue?style=flat-square)](./LICENSE)
[![Status](https://img.shields.io/badge/Status-pre--1.0-yellow?style=flat-square)](./CHANGELOG.md)
[![Docs](https://img.shields.io/badge/Docs-foundryapparatus.affonso.dev-5865F2?style=flat-square)](https://foundryapparatus.affonso.dev/docs)

**Build your own Minecraft machines with a few JSON files. No Java, no code.**

Foundry Apparatus is a NeoForge mod for modpack authors. You describe a machine in a small text file (what it
stores, what it crafts, how its screen looks, how pipes connect to it) and the game turns it into a real block,
multiblock or item.

> **Status:** pre-1.0 (version `0.1.0` in development). The pack format may still change between releases; the
> [Upgrade Guide](https://foundryapparatus.affonso.dev/docs/upgrade-guide) lists what to change in your files.

---

## What you can build

- **Single-block machines** with item, fluid, energy, experience and redstone storages, side configuration,
  automatic eject and pull, comparator output, redstone control, upgrades and tiers.
- **Multiblocks**, with a controller or without one, hatches for pipes, a capture wand that writes a structure you
  built into a machine file, a build guide, an auto-builder and shared walls.
- **Item machines** that work in the inventory, in the hand or while used.
- **Recipes** with items, fluids, energy and experience, chances, priorities, per-tick consumption, grid recipes,
  crafting table recipes and imports of whole recipe types (such as smelting).
- **Screens** made of slots, gauges, progress arrows, buttons, panels and windows, with themes and colours.
- **Machine logic**: rules (or node graphs) that react to recipes, clicks, redstone, weather, explosions and more,
  and change variables, storages, redstone output, light and the world, within the server's limits.
- **Looks and feel**: per-state models, animated parts, particles and sounds, and optional GeckoLib models.
- **Upgrades** for speed, efficiency, capacity, bonus chance, overclock and parallel batches.

Every problem in a pack file is reported with a code (`FA-SCH-004`, `FA-REF-001`, ...) that has its own page in the
[Error Codes](https://foundryapparatus.affonso.dev/docs/errors) explaining why it happened and how to fix it.

---

## A first machine

Two files make a working Iron Smelter with its own screen. This is the machine:

```json
{
  "schema_version": 1,
  "id": "mypack:iron_smelter",
  "display_name": "Iron Smelter",
  "carrier": {
    "type": "single_block"
  },
  "storages": [
    {
      "id": "input",
      "resource_type": "foundry_apparatus:item",
      "slots": 1,
      "direction": "in"
    },
    {
      "id": "output",
      "resource_type": "foundry_apparatus:item",
      "slots": 1,
      "direction": "out"
    }
  ],
  "gui": {
    "width": 176,
    "height": 166,
    "widgets": [
      {
        "id": "input",
        "type": "foundry_apparatus:item_slot",
        "x": 55,
        "y": 34,
        "width": 18,
        "height": 18,
        "target_binding": "input"
      },
      {
        "id": "progress",
        "type": "foundry_apparatus:progress_bar",
        "x": 79,
        "y": 35,
        "width": 24,
        "height": 16
      },
      {
        "id": "output",
        "type": "foundry_apparatus:item_slot",
        "x": 115,
        "y": 34,
        "width": 18,
        "height": 18,
        "target_binding": "output"
      },
      {
        "id": "inventory",
        "type": "foundry_apparatus:player_inventory",
        "x": 7,
        "y": 83,
        "width": 162,
        "height": 76
      }
    ]
  }
}
```

Saved as `foundry_apparatus/machines/iron_smelter.json`. And this is its recipe, saved as
`foundry_apparatus/recipes/smelt_iron.json`:

```json
{
  "schema_version": 1,
  "id": "mypack:smelt_iron",
  "type": "foundry_apparatus:machine_recipe",
  "machines": [
    "mypack:iron_smelter"
  ],
  "duration": 100,
  "inputs": [
    {
      "type": "item",
      "id": "minecraft:raw_iron",
      "amount": 1
    }
  ],
  "outputs": [
    {
      "type": "item",
      "id": "minecraft:iron_ingot",
      "amount": 1
    }
  ]
}
```

Start the game, find the Iron Smelter in the Foundry Apparatus creative tab, and 1 raw iron becomes 1 iron ingot
every 5 seconds. The full walkthrough is in
[Your First Machine](https://foundryapparatus.affonso.dev/docs/getting-started/your-first-machine).

---

## Documentation

Everything lives at **[foundryapparatus.affonso.dev/docs](https://foundryapparatus.affonso.dev/docs)**:

| Section | What it covers |
| :--- | :--- |
| [Getting Started](https://foundryapparatus.affonso.dev/docs/getting-started/installation) | Installation, your first machine, the pack folder |
| [The Basics](https://foundryapparatus.affonso.dev/docs/the-basics/machines) | Machines, multiblocks, item machines, storages, recipes, screens, sides, machine logic |
| [Digging Deeper](https://foundryapparatus.affonso.dev/docs/digging-deeper/customization) | Panels and buttons, styles and themes, commands, configuration, extending Foundry |
| [Integrations](https://foundryapparatus.affonso.dev/docs/integrations/jei) | JEI, EMI, Jade, KubeJS, CraftTweaker, Mekanism, Ars Nouveau |
| [Reference](https://foundryapparatus.affonso.dev/docs/reference/machine-schema) | Every field of every file, generated from the official JSON Schemas |
| [Error Codes](https://foundryapparatus.affonso.dev/docs/errors) | Every diagnostic, with wrong and fixed examples |

The JSON Schemas are published at `https://foundryapparatus.affonso.dev/schemas/v1/`. Point a file's optional
`"$schema"` field at one (for example `https://foundryapparatus.affonso.dev/schemas/v1/machine.schema.json`) and
editors such as VS Code check it and show help as you type; the game ignores the field.

---

## Integrations

All integrations are optional: Foundry Apparatus needs no other mod, and each one turns on when its mod is installed.
`/foundry integrations` shows which are active.

| Mod | What it adds |
| :--- | :--- |
| [JEI](https://foundryapparatus.affonso.dev/docs/integrations/jei) | A recipe category per machine, the machine as catalyst, and a "+" button that fills the open machine |
| [EMI](https://foundryapparatus.affonso.dev/docs/integrations/emi) | The same categories, with the machine as workstation and the same "+" button |
| [Jade](https://foundryapparatus.affonso.dev/docs/integrations/jade) | Machine state, progress, why it stopped, and variables you mark `hud_visible` |
| [KubeJS](https://foundryapparatus.affonso.dev/docs/integrations/kubejs) | Add, override and remove machine recipes from scripts |
| [CraftTweaker](https://foundryapparatus.affonso.dev/docs/integrations/crafttweaker) | Add and remove machine recipes from scripts |
| [Mekanism](https://foundryapparatus.affonso.dev/docs/integrations/mekanism) | Chemical storages that Mekanism tubes fill and drain, and chemicals in recipes |
| [Ars Nouveau](https://foundryapparatus.affonso.dev/docs/integrations/ars-nouveau) | Source storages fed by jars and relays, and Source in recipes |
| GeckoLib | Animated models for single-block machines (client only) |

The One Probe also shows what is inside a machine (items, fluids, energy), with nothing to configure.

---

## Installation

**You need:** Minecraft 1.21.1 with NeoForge 21.1 or newer.

1. Put the Foundry Apparatus jar in your instance's `mods` folder.
2. Create a `foundry_apparatus` folder next to `mods`, with `machines` and `recipes` folders inside.
3. Add your files and start the game. Recipe changes only need `/reload`; new machines need a restart.

On a server, the server and every player need the mod and the same `foundry_apparatus` folder; ship it inside your
modpack. Details: [Installation](https://foundryapparatus.affonso.dev/docs/getting-started/installation).

No release is published yet: until then, build the jar from source (see [For developers](#for-developers)).
Downloads on **Modrinth** and **CurseForge** are coming soon.

---

## For developers

Requirements: any JDK 17+ on the `PATH`. Gradle runs on Java 25 and compiles with Java 21; both are downloaded
automatically when missing.

```bash
cd mod
./gradlew build                                   # build everything
./gradlew :core:test                              # unit, schema-contract and diagnostics-corpus tests
./gradlew ":1.21.1-neoforge:build"                # mod jar for Minecraft 1.21.1 (NeoForge)
./gradlew ":1.21.1-neoforge:runGameTestServer"    # in-game GameTests (exit code is non-zero on failure)

# GameTests with optional mods loaded: mekanism, ars_nouveau, kubejs, crafttweaker
./gradlew ":1.21.1-neoforge:runGameTestServer" -Pfoundry.gametest.mods=mekanism

# Validate a pack folder offline (exit code 0 = no errors, 1 = errors, 2 = usage/IO error)
./gradlew :core:validatePack --pack ../schemas/v1/examples/foundry_apparatus --format text
```

The offline validator can also check ids from the other mods of a modpack: export a catalog in game with
`/foundry export` and pass it with `--catalog <path>`. See [Commands](https://foundryapparatus.affonso.dev/docs/digging-deeper/commands).

**Addons.** Mods can add their own resource types, conditions and actions through the public extension API v1
(`dev.affonso.foundryapparatus.api.v1`), discovered through `META-INF/services`. The API is still taking shape before
1.0. See [Extending Foundry](https://foundryapparatus.affonso.dev/docs/digging-deeper/extending-foundry).

### Repository layout

```text
foundry-apparatus/
├── mod/        # The mod: loader-independent core (core/) and the NeoForge target (Stonecutter)
├── schemas/    # Official JSON Schemas (v1), diagnostics catalog, vanilla catalog and the example pack
├── website/    # Documentation portal (Fumadocs / Next.js)
└── tools/      # Helper scripts
```

The official example pack, with machines like an electric furnace, a fluid mixer, a blast furnace multiblock, a
pocket furnace and a storm altar, is in [`schemas/v1/examples/foundry_apparatus`](./schemas/v1/examples/foundry_apparatus).

### Planned

- Item machines working from Curios or Trinkets slots, once those integrations exist.
- Addon triggers and GUI widgets: accepted and validated today, but nothing runs them yet.
- The recipe viewer "+" button for grid recipes and item machines.

---

## License

Foundry Apparatus is source-available under the [**PolyForm Shield License 1.0.0**](./LICENSE).

- **Allowed:** using the mod in personal or monetized modpacks, running servers, making videos and streams, reading
  and studying the source, contributing, and building compatible addons.
- **Not allowed:** using this software or its source to make or distribute a competing product or service (even for
  free).

See [LICENSE](./LICENSE) for the full terms. Changes are listed in the [CHANGELOG](./CHANGELOG.md).
