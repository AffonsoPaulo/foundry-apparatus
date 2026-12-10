package dev.affonso.foundryapparatus.core.integration.viewer;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.StructurePattern;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What recipe viewers show of a multiblock (spec 004 data-model §4, {@code MultiblockStructureView}): its size, every
 * layer bottom to top as the author wrote it, how many of each block it takes and the tool that forms it. Built from the
 * machine definitions, which a client has exactly as the server does (the registry fingerprint is checked on join).
 */
public final class StructureViewProjector {

    private StructureViewProjector() {
    }

    /**
     * One multiblock.
     *
     * @param titleKey the machine's display name as written in its definition
     * @param controller whether it forms around a controller block (otherwise the structure itself is the machine)
     * @param layers bottom first, each row by row as written ({@code ' '} = any block)
     * @param materials every symbol used, in the order the pattern first uses it, with how many cells take it
     */
    public record MultiblockStructureView(Identifier machineId, String titleKey, boolean controller, int sizeX, int sizeY, int sizeZ,
            List<LayerSliceView> layers, List<MaterialCountView> materials, Optional<AssemblyToolDisplay> assemblyTool,
            dev.affonso.foundryapparatus.core.model.PreviewSettings preview) {
        public MultiblockStructureView {
            layers = List.copyOf(layers);
            materials = List.copyOf(materials);
        }

        /** How many blocks the structure takes in all (spaces don't count). */
        public int totalBlocks() {
            return materials.stream().mapToInt(MaterialCountView::count).sum();
        }

        public Optional<MaterialCountView> material(char symbol) {
            return materials.stream().filter(m -> m.symbol() == symbol).findFirst();
        }
    }

    /** One horizontal layer: {@code rows.get(z).charAt(x)}. */
    public record LayerSliceView(int y, List<String> rows) {
        public LayerSliceView {
            rows = List.copyOf(rows);
        }
    }

    /**
     * One kind of block the structure takes.
     *
     * @param block the block, if the symbol names one
     * @param tag the block tag, if the symbol names one instead
     * @param controller the machine's own controller (shown as the machine's item)
     */
    public record MaterialCountView(char symbol, Optional<Identifier> block, Optional<Identifier> tag, Map<String, String> properties,
            boolean controller, int count) {
        public MaterialCountView {
            properties = Map.copyOf(properties);
        }
    }

    /** The item that forms the structure, when one is required. */
    public record AssemblyToolDisplay(Optional<Identifier> item, Optional<Identifier> tag, boolean consumesDurability, int damage) {
    }

    /** Every multiblock among {@code machines}, ordered by machine id. */
    public static List<MultiblockStructureView> project(Collection<ApparatusDefinition> machines) {
        List<MultiblockStructureView> out = new ArrayList<>();
        machines.stream().sorted(Comparator.comparing(d -> d.id().toString())).forEach(d -> project(d).ifPresent(out::add));
        return List.copyOf(out);
    }

    public static Optional<MultiblockStructureView> project(ApparatusDefinition machine) {
        if (!(machine.carrier() instanceof MultiblockCarrier multiblock)) {
            return Optional.empty();
        }
        StructurePattern pattern = multiblock.pattern();
        List<LayerSliceView> layers = new ArrayList<>();
        Map<Character, Integer> counts = new LinkedHashMap<>();
        for (int y = 0; y < pattern.sizeY(); y++) {
            List<String> rows = pattern.layers().get(y);
            layers.add(new LayerSliceView(y, rows));
            for (String row : rows) {
                for (int x = 0; x < row.length(); x++) {
                    char c = row.charAt(x);
                    if (c != ' ') {
                        counts.merge(c, 1, Integer::sum);
                    }
                }
            }
        }
        List<MaterialCountView> materials = new ArrayList<>();
        counts.forEach((symbol, count) -> {
            PatternKeyEntry entry = pattern.key().get(symbol);
            if (entry != null) {
                materials.add(new MaterialCountView(symbol, entry.block(), entry.tag(), entry.properties(), entry.controller(), count));
            }
        });
        Optional<AssemblyToolDisplay> tool = multiblock.assemblyTool()
                .map(t -> new AssemblyToolDisplay(t.item(), t.tag(), t.consumeDurability(), t.damageAmount()));
        return Optional.of(new MultiblockStructureView(machine.id(), machine.displayName(), multiblock.mode() == FormationMode.CONTROLLER,
                pattern.sizeX(), pattern.sizeY(), pattern.sizeZ(), layers, materials, tool, multiblock.preview()));
    }
}
