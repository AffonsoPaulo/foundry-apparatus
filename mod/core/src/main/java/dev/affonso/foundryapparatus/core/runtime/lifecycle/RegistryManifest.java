package dev.affonso.foundryapparatus.core.runtime.lifecycle;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockKind;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemKind;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.StartupModels;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Content of {@code foundry_apparatus/.registry-manifest.json}: every id registered by the last successful startup and
 * its kind, sorted by id (ordinal). Used to register placeholders for ids whose definition disappeared (ADR 0009).
 */
public record RegistryManifest(int manifestVersion, List<Entry> entries) {

    public static final int VERSION = 1;

    /** Registered content kinds. */
    public enum Kind {
        SINGLE_BLOCK_MACHINE("single_block_machine"), MULTIBLOCK_CONTROLLER("multiblock_controller"), ITEM_MACHINE("item_machine"),
        CASING("casing"), HATCH("hatch"), ASSEMBLY_TOOL("assembly_tool"), UPGRADE("upgrade"),
        TIER_UPGRADE("tier_upgrade");

        private final String jsonName;

        Kind(String jsonName) {
            this.jsonName = jsonName;
        }

        public String jsonName() {
            return jsonName;
        }

        /** Whether the kind registers a block (and therefore a block placeholder). */
        public boolean hasBlock() {
            return this != ITEM_MACHINE && this != ASSEMBLY_TOOL && this != UPGRADE && this != TIER_UPGRADE;
        }

        /** Whether the kind registers a block entity. */
        public boolean hasBlockEntity() {
            return this == SINGLE_BLOCK_MACHINE || this == MULTIBLOCK_CONTROLLER || this == HATCH;
        }

        public static java.util.Optional<Kind> fromJsonName(String name) {
            for (Kind k : values()) {
                if (k.jsonName.equals(name)) {
                    return java.util.Optional.of(k);
                }
            }
            return java.util.Optional.empty();
        }
    }

    /** One registered id. */
    public record Entry(Identifier id, Kind kind) {
    }

    public RegistryManifest {
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparing(Entry::id));
        entries = List.copyOf(sorted);
    }

    /** Manifest entries for the validated startup models. Controllerless multiblocks register no block of their own. */
    public static RegistryManifest of(StartupModels models) {
        List<Entry> entries = new ArrayList<>();
        models.machines().values().forEach(m -> {
            if (m.carrier() instanceof ItemCarrier) {
                entries.add(new Entry(m.id(), Kind.ITEM_MACHINE));
            } else if (m.carrier() instanceof MultiblockCarrier mb) {
                if (mb.mode() == dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode.CONTROLLER) {
                    entries.add(new Entry(m.id(), Kind.MULTIBLOCK_CONTROLLER));
                }
            } else {
                entries.add(new Entry(m.id(), Kind.SINGLE_BLOCK_MACHINE));
            }
        });
        models.blocks().values().forEach(b -> entries.add(new Entry(b.header().id(),
                b.kind() == AuxiliaryBlockKind.HATCH ? Kind.HATCH : Kind.CASING)));
        models.items().values().forEach(i -> entries.add(new Entry(i.header().id(),
                switch (i.kind()) {
                    case UPGRADE -> Kind.UPGRADE;
                    case TIER_UPGRADE -> Kind.TIER_UPGRADE;
                    case ASSEMBLY_TOOL -> Kind.ASSEMBLY_TOOL;
                })));
        return new RegistryManifest(VERSION, entries);
    }
}
