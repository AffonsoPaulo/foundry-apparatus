# Foundry Apparatus

[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1%20--%2026.3-62B47A?style=flat-square)](https://www.minecraft.net/)
[![Loaders](https://img.shields.io/badge/Loaders-NeoForge%20%7C%20Fabric%20(Planned)-orange?style=flat-square)](#version--loader-support)
[![License](https://img.shields.io/badge/License-PolyForm%20Shield%201.0.0-blue?style=flat-square)](./LICENSE)
[![Status](https://img.shields.io/badge/Status-Early%20Development-yellow?style=flat-square)](#roadmap)

**Foundry Apparatus** is a **data-driven custom machinery and apparatus engine for Minecraft**, designed from the ground up for modpack creators — both programmers and non-programmers.

Define custom **single-block machines**, **multiblock structures** (with or without a dedicated controller), **portable item machines**, auxiliary casings/hatches/tools, custom GUIs, multi-resource recipes, 3D animations, and in-world action/reaction mechanics — all from a single versioned JSON contract that powers manual IDE editing, an offline **Web Editor**, and an **In-Game Visual Editor**.

> **Project Status:** Early development. The repository is currently laying down the `v1` data contract and multi-version foundation.

---

## Why Foundry Apparatus?

Modpack creators today are often forced to choose between simple frameworks with rigid UIs/logic, overly complex tools with steep learning curves, or stitching together multiple separate mods and addons that break across Minecraft updates.

Foundry Apparatus aims to bridge that gap around five core design goals:

1. **Single Source of Truth:** One versioned JSON format + official JSON Schema powers IDE editing (with autocomplete), the Web Editor, and the In-Game Editor — zero divergence.
2. **Progressive Complexity:** Creating a basic electric furnace takes minimal config or a few clicks from built-in templates; advanced mechanics (typed internal variables, optional free-form Node Graphs, 3D part animations, overclocking/parallelism) stay opt-in.
3. **Unified Apparatus Model:** Single-block machines, multiblocks, and portable **Item Apparatus** run on the exact same core engine of resources, recipes, variables, GUIs, and world triggers/actions.
4. **In-World Action & Reaction:** Machines aren't confined to static GUI crafting — they can react to world events, player/tool interactions, items in fluids, redstone, weather, or block changes and trigger real world effects, all surfaced natively in recipe viewers.
5. **Batteries-Included Compatibility:** First-class optional native integration modules (no fragmented addon ecosystem required) alongside a public API for third-party addons.

---

## Planned Feature Highlights

### Unified Machine Formats & Auxiliary Content
- **Single Block:** Custom physical properties, rotation, visual states (`idle`, `running`, `paused`, `errored`), and hybrid per-machine Side Config.
- **Multiblock:** 3D layer patterns with rotation/mirroring, **dedicated controller** or **controllerless proxy mode** (built purely from vanilla/modded blocks and activated via tool/interaction), holographic layer preview, missing-block highlighting, server-authoritative **auto-builder**, and opt-in **`wall_sharing`**.
- **Item Apparatus:** Portable machines persisted on the item stack with configurable operating modes (`on_use`, `in_hand`, `in_inventory`, and optional accessory slots).
- **Auxiliary Blocks & Items:** Declare custom casings, thin-delegate I/O hatches, assembly tools, and upgrades in the same JSON pack — or freely reuse vanilla and modded blocks/items.

### Deep Mechanics & Visuals
- **Multi-Resource Recipes:** Combine items, fluids (`mB`), energy, XP, redstone, and third-party mod resources with chances, continuous/start/end consumption, deterministic priority, upgrades, **overclocking**, and **parallelism**.
- **Typed Internal Variables:** Declare per-machine `number` (with min/max), `boolean`, and `string`/enum state usable in recipes, actions, GUI gauges/text, and inspection HUDs.
- **Progressive Action & Reaction Engine:** Structured declarative rules (`When [Trigger] + If [Conditions] → Do [Actions]`) by default, an optional free-form **Node Graph** running on the same event-driven runtime with server TPS/radius/anti-recursion budgets, and an optional KubeJS bridge.
- **Lightweight 3D Visuals & FPS Protection:** Built-in zero-dependency Blockbench model & part-animation engine, optional skeletal animation extension, particles, audio loops, distance culling, and client quality controls.

### Native Integrations ("Batteries Included")
All third-party integrations load conditionally as optional soft dependencies with zero hard requirements:
- **Built-in Native Resources:** Items, Fluids, Energy, Experience (XP), Redstone.
- **First Wave (`1.21.1` NeoForge):** **Mekanism** (chemicals/gases/slurries/pigments/infuse types), **Ars Nouveau** (Source), **JEI / EMI** (multi-resource recipes, layer-by-layer multiblock previews, and in-world interactions), **Jade** (real-time inspection HUD).
- **Public Extension API:** Register custom `ResourceTypes`, conditions, triggers, actions, and GUI widgets with automatic validation, recipe viewer, HUD, and editor catalog support.
- **Future Wave:** Create, PneumaticCraft, Botania, Curios/Trinkets, REI, WTHIT, and KubeJS.

### Dual-Audience Authoring Tools
- **For Programmers:** Unified `foundry_apparatus/` pack folder, comment-tolerant JSON parsing, official JSON Schemas, deterministic loading with multiplayer fingerprinting, fast `/reload`, and live debug/trace commands.
- **For Non-Programmers:**
  - **In-Game Productivity Tools:** Multiblock capture wand, `/foundry export catalog`, and live execution trace.
  - **Web Editor (`web-editor/`):** 100% static client-side web app (offline-capable, no backend) with templates, 3D multiblock layer painter, drag-and-drop GUI designer, recipe/rule/Node Graph editors, catalog import, and `.zip` / local-folder export.
  - **In-Game Visual Editor:** Full in-world multiblock editor, GUI designer, and recipe/logic editor writing to the exact same `foundry_apparatus/` format.

---

## Modpack Directory Layout (`foundry_apparatus/`)

All custom definitions live in a single predictable folder at the modpack root (with optional per-world datapack overrides for reloadable definitions):

```text
foundry_apparatus/
├── machines/    # Single-block, multiblock, and item apparatus definitions
├── blocks/      # Optional custom casings and I/O hatches
├── items/       # Optional assembly tools and upgrades
├── recipes/     # Machine processing recipes and acquisition crafting recipes
├── guis/        # Declarative custom menu/GUI layouts
├── logic/       # Optional reusable action/reaction rules and Node Graphs
└── assets/      # Custom textures, Blockbench models, animations, and translations
```

---

## Version & Loader Support

| Target | Loader | Status |
| :--- | :--- | :--- |
| **Minecraft 1.21.1** | NeoForge | Anchor target (in progress) |
| **Minecraft 26.1 – 26.3** | NeoForge | Planned (Phase 5, multi-version build) |
| **Minecraft 1.21.1 & 26.1 – 26.3** | Fabric | Planned (Phase 6, shared loader-agnostic core) |

---

## Repository Structure

```text
foundry-apparatus/
├── schemas/       # Official versioned JSON Schemas (v1) & reference examples
├── mod/           # Java mod source (loader-agnostic common core + multi-version platform adapters)
├── web-editor/    # Static client-side Web Editor sharing schemas/ directly
├── LICENSE        # PolyForm Shield License 1.0.0
└── README.md
```

*(Subdirectories `schemas/`, `mod/`, and `web-editor/` are introduced progressively as each roadmap phase is implemented.)*

---

## Building & Validating a Pack

Requirements: any JDK 17+ on the `PATH`. Gradle runs on Java 25 and compiles with Java 21; both are downloaded automatically when missing.

```bash
cd mod
./gradlew :core:test                      # unit, schema-contract and diagnostics-corpus tests
./gradlew ":1.21.1-neoforge:build"        # mod jar for Minecraft 1.21.1 (NeoForge)

# Validate a foundry_apparatus/ folder offline (exit code 0 = no errors, 1 = errors, 2 = usage/IO error)
./gradlew :core:validatePack --pack ../schemas/v1/examples/foundry_apparatus --format text

# Stop earlier for faster feedback: syntax, schema, references, assets or full (default)
./gradlew :core:validatePack --pack ../schemas/v1/examples/foundry_apparatus --format text --level syntax
```

By default the validator also uses the bundled catalog of the game version (`schemas/v1/catalogs/vanilla-1.21.1.json`): typos in `minecraft:` ids, tags, data component types and references to vanilla models, textures and sounds are caught without the game, while ids and assets of other namespaces are left alone (`--no-vanilla-catalog` turns it off; maintainers regenerate the file with `./gradlew ":1.21.1-neoforge:generateVanillaCatalog"`).

To also check the ids and assets of the other mods of a modpack without the game, export a catalog from your installation with `/foundry export` (aliases `/fa`, `/apparatus`, `/foundryapparatus`; it writes `foundry_apparatus/exports/pack-catalog-<target>.json`; run it in singleplayer to include every model, texture and sound). `/foundry export <blocks|items|fluids|tags|components|mods|assets> [mod]` writes a smaller reference list, for example the items of one mod and pass it to the validator:

```bash
./gradlew :core:validatePack --pack <your pack folder> --format text --catalog <path>/pack-catalog-1.21.1-neoforge.json
```

Validation levels are cumulative: `syntax` (JSON/JSONC, file layout and names), `schema` (fields, types, identifiers), `references` (links between pack files), `assets` (models, textures, blockstates, animations, languages, sounds) and `full`. Every report states its level and what it did not check. The game always validates at `full` and then checks game ids, tags and data components; assets of Minecraft or other mods can only be checked by the game client, which logs any block or item that renders with a missing model or texture.

Inside `foundry_apparatus/`, each category folder (`machines/`, `blocks/`, `items/`, `recipes/`, `guis/`, `logic/`, `assets/`) may contain any number of nested subfolders, e.g. `recipes/applied/press_quartz.json`.

---

## Roadmap

- **Phase 0 — Data Contract `v1` & Unified Loader:** Official JSON Schemas, reference examples, multi-level validator, deterministic `foundry_apparatus/` loader, and multi-version repository foundation.
- **Phase 1 — Unified Runtime MVP (`1.21.1` NeoForge):** Single-block, multiblock (controller & controllerless proxy), and Item Apparatus runtime, native base resources, custom GUIs, auxiliary blocks/items, capture wand, and `/foundry export catalog`.
- **Phase 2 — Action/Reaction, Variables, QoL & 3D Visuals:** Typed variables, event-driven rules + optional Node Graph runtime, holographic preview, missing-block highlighting, auto-builder, `wall_sharing`, upgrades/overclocking/parallelism, and lightweight 3D animations/VFX.
- **Phase 3 — First-Wave Native Integrations & Public API:** Mekanism, Ars Nouveau, JEI, EMI, Jade, and versioned Public Extension API.
- **Phase 4 — Web Editor (`web-editor/`):** Offline client-side visual studio sharing `schemas/` and `/foundry export catalog`.
- **Phase 5 — Multi-Version Expansion (`26.1` – `26.3`):** Full NeoForge parity and pack portability across `1.21.1` and `26.1`–`26.3`.
- **Phase 6 — In-Game Visual Editor & Fabric Port:** Complete in-game visual editor and full Fabric port with ecosystem integrations.

---

## License

Foundry Apparatus is licensed under the source-available [**PolyForm Shield License 1.0.0**](./LICENSE) ([polyformproject.org/licenses/shield/1.0.0](https://polyformproject.org/licenses/shield/1.0.0)).

**In plain terms:**
- **Allowed:** Using the mod in personal or monetized modpacks (CurseForge, Modrinth, etc.), running servers, creating videos/streams, reading/studying the source code, submitting contributions, and building compatible addons.
- **Not allowed:** Using this software or its source code to create or distribute a competing product or service (even free of charge).

See [LICENSE](./LICENSE) for the full legal terms.
