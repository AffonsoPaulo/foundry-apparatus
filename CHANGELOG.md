# Changelog

Every notable change to Foundry Apparatus, newest first. Versions follow [Semantic Versioning](https://semver.org/);
before 1.0.0, any release may change the pack format without a migration.

## [Unreleased]

### Added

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
