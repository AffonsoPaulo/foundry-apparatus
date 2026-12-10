package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** How a machine exists in the world: a single block, a multiblock structure, or an item. */
public sealed interface CarrierDefinition
        permits CarrierDefinition.SingleBlockCarrier, CarrierDefinition.MultiblockCarrier, CarrierDefinition.ItemCarrier {

    enum RotationMode { NONE, HORIZONTAL, ALL_DIRECTIONS }

    enum RelativeFace { FRONT, BACK, LEFT, RIGHT, TOP, BOTTOM }

    /** {@code NONE} blocks the face. */
    enum SideMode { IN, OUT, BOTH, NONE }

    enum FormationMode { CONTROLLER, CONTROLLERLESS }

    enum ItemOperationMode { ON_USE, IN_HAND, IN_INVENTORY, CURIO_TRINKET }

    /** How a player opens an item machine's screen. */
    enum ScreenOpening {
        /** Using the item opens it. */
        USE,
        /** Using the item while sneaking opens it (plain use runs an {@code on_use} machine). */
        SNEAK_USE,
        /** The item has no screen to open, even when it declares a GUI. */
        NEVER
    }

    /** A machine occupying one block. */
    /** Which way a placed machine's front looks: at the player, away from them, out of the clicked face, or always north. */
    enum PlacementFacing { PLAYER, AWAY, CLICKED_FACE, FIXED }

    record SingleBlockCarrier(
            BlockPhysicalProperties properties,
            RotationMode rotation,
            Map<RelativeFace, SideMode> defaultSides,
            boolean allowPlayerSideConfig,
            PlacementFacing placementFacing) implements CarrierDefinition {

        public SingleBlockCarrier(BlockPhysicalProperties properties, RotationMode rotation, Map<RelativeFace, SideMode> defaultSides,
                boolean allowPlayerSideConfig) {
            this(properties, rotation, defaultSides, allowPlayerSideConfig, PlacementFacing.PLAYER);
        }

        public SingleBlockCarrier {
            EnumMap<RelativeFace, SideMode> copy = new EnumMap<>(RelativeFace.class);
            copy.putAll(defaultSides);
            defaultSides = Collections.unmodifiableMap(copy);
        }
    }

    /**
     * What a pattern symbol matches.
     *
     * @param block block id (external or auxiliary block)
     * @param tag block tag
     * @param controller whether the symbol is the controller (controller mode)
     * @param interact whether using a block of this symbol opens the machine's screen (controllerless mode; when no
     *     symbol sets it, every block of the structure does)
     * @param span location of the key entry
     * @param overlay what is drawn over this symbol's blocks while the structure is formed (FR-049), if anything
     */
    record PatternKeyEntry(Optional<Identifier> block, Optional<Identifier> tag, Map<String, String> properties,
            boolean controller, boolean interact, dev.affonso.foundryapparatus.core.json.SourceSpan span, Optional<Overlay> overlay,
            boolean keepsBlockInteraction) {
        public PatternKeyEntry {
            properties = Collections.unmodifiableMap(new TreeMap<>(properties));
        }

        public PatternKeyEntry(Optional<Identifier> block, Optional<Identifier> tag, Map<String, String> properties,
                boolean controller, boolean interact, dev.affonso.foundryapparatus.core.json.SourceSpan span, Optional<Overlay> overlay) {
            this(block, tag, properties, controller, interact, span, overlay, false);
        }

        public PatternKeyEntry(Optional<Identifier> block, Optional<Identifier> tag, Map<String, String> properties,
                boolean controller, boolean interact, dev.affonso.foundryapparatus.core.json.SourceSpan span) {
            this(block, tag, properties, controller, interact, span, Optional.empty(), false);
        }

        /**
         * Whether clicks on this block, while its structure is formed, are taken from the block: its own use and the use
         * of items other than blocks on it (a compass on a lodestone, an axe on a log). The controller always keeps
         * its own; {@code "block_interaction": "kept"} keeps a block's normal behaviour (a working lever).
         */
        public boolean locksInteraction() {
            return !controller && !keepsBlockInteraction;
        }
    }

    /**
     * A layer drawn over the blocks of one pattern symbol while the structure is formed, only on clients (FR-049). The
     * blocks themselves never change.
     *
     * @param texture a block texture drawn on the {@code faces} (easy mode), or empty
     * @param model a block model drawn over the block, turned with the structure (advanced mode), or empty
     * @param faces the faces the texture covers, relative to the structure's front: {@code front}, {@code back},
     *     {@code left}, {@code right}, {@code up}, {@code down}; all six when not given
     * @param emissive whether it is drawn at full brightness (glowing runes) or lit like the block under it
     */
    record Overlay(Optional<Identifier> texture, Optional<Identifier> model, java.util.Set<String> faces, boolean emissive) {
        public static final java.util.Set<String> ALL_FACES = java.util.Set.of("front", "back", "left", "right", "up", "down");

        public Overlay {
            faces = java.util.Set.copyOf(faces);
        }
    }

    /**
     * 3D pattern: {@code layers.get(y).get(z).charAt(x)}, bottom layer first. A space matches any block.
     */
    record StructurePattern(List<List<String>> layers, Map<Character, PatternKeyEntry> key) {

        public StructurePattern {
            List<List<String>> copy = new ArrayList<>();
            for (List<String> layer : layers) {
                copy.add(List.copyOf(layer));
            }
            layers = List.copyOf(copy);
            key = Collections.unmodifiableMap(new TreeMap<>(key));
        }

        public int sizeY() {
            return layers.size();
        }

        public int sizeZ() {
            return layers.isEmpty() ? 0 : layers.get(0).size();
        }

        public int sizeX() {
            return layers.isEmpty() || layers.get(0).isEmpty() ? 0 : layers.get(0).get(0).length();
        }
    }

    /** One block of a transformed pattern, relative to the anchor (the controller, or the center-most cell of a controllerless pattern). */
    record PatternOffset(int dx, int dy, int dz, char symbol) {
    }

    /**
     * A rotated and/or mirrored pattern, precomputed on load.
     *
     * @param rotation 3x3 integer rotation matrix (row-major), including the mirror when {@code mirrored}
     * @param offsets every non-space block relative to the anchor, sorted by (dy, dz, dx)
     * @param min inclusive lower corner of the bounding box relative to the anchor
     * @param max inclusive upper corner of the bounding box relative to the anchor
     */
    record TransformedPatternVariant(List<Integer> rotation, boolean mirrored, List<PatternOffset> offsets,
            List<Integer> min, List<Integer> max) {

        public TransformedPatternVariant {
            rotation = List.copyOf(rotation);
            offsets = List.copyOf(offsets);
            min = List.copyOf(min);
            max = List.copyOf(max);
        }
    }

    /** Assembly tool requirement of a multiblock. */
    record AssemblyToolRequirement(Optional<Identifier> item, Optional<Identifier> tag, ComponentSpec components,
            boolean consumeDurability, int damageAmount) {
    }

    /** A machine formed by a multiblock structure. */
    record MultiblockCarrier(
            FormationMode mode,
            Optional<BlockPhysicalProperties> controllerProperties,
            StructurePattern pattern,
            Set<RotationMode> allowedRotations,
            boolean allowMirror,
            Optional<AssemblyToolRequirement> assemblyTool,
            boolean wallSharing,
            boolean allowPlayerSideConfig,
            List<TransformedPatternVariant> variants,
            PlacementFacing placementFacing,
            Optional<Boolean> controllerIo,
            PreviewSettings preview) implements CarrierDefinition {

        public MultiblockCarrier(FormationMode mode, Optional<BlockPhysicalProperties> controllerProperties, StructurePattern pattern,
                Set<RotationMode> allowedRotations, boolean allowMirror, Optional<AssemblyToolRequirement> assemblyTool,
                boolean wallSharing, boolean allowPlayerSideConfig, List<TransformedPatternVariant> variants, PlacementFacing placementFacing,
                Optional<Boolean> controllerIo) {
            this(mode, controllerProperties, pattern, allowedRotations, allowMirror, assemblyTool, wallSharing, allowPlayerSideConfig,
                    variants, placementFacing, controllerIo, PreviewSettings.DEFAULT);
        }

        /**
         * Whether pipes reach the controller's own storages: {@code controller_io} when set, else only when the pattern
         * has no hatch ({@code hasHatch}), since hatches are then the structure's ports, as in other multiblock mods.
         */
        public boolean controllerExposed(boolean hasHatch) {
            return controllerIo.orElse(!hasHatch);
        }

        public MultiblockCarrier(FormationMode mode, Optional<BlockPhysicalProperties> controllerProperties, StructurePattern pattern,
                Set<RotationMode> allowedRotations, boolean allowMirror, Optional<AssemblyToolRequirement> assemblyTool,
                boolean wallSharing, boolean allowPlayerSideConfig, List<TransformedPatternVariant> variants, PlacementFacing placementFacing) {
            this(mode, controllerProperties, pattern, allowedRotations, allowMirror, assemblyTool, wallSharing, allowPlayerSideConfig,
                    variants, placementFacing, Optional.empty());
        }

        public MultiblockCarrier(FormationMode mode, Optional<BlockPhysicalProperties> controllerProperties, StructurePattern pattern,
                Set<RotationMode> allowedRotations, boolean allowMirror, Optional<AssemblyToolRequirement> assemblyTool,
                boolean wallSharing, boolean allowPlayerSideConfig, List<TransformedPatternVariant> variants) {
            this(mode, controllerProperties, pattern, allowedRotations, allowMirror, assemblyTool, wallSharing, allowPlayerSideConfig,
                    variants, PlacementFacing.PLAYER);
        }

        public MultiblockCarrier {
            allowedRotations = Collections.unmodifiableSet(allowedRotations.isEmpty()
                    ? EnumSet.of(RotationMode.HORIZONTAL) : EnumSet.copyOf(allowedRotations));
            variants = List.copyOf(variants);
        }

        /** Precomputes the distinct transformed variants of a valid pattern (symmetric orientations collapse into one). */
        public static List<TransformedPatternVariant> computeVariants(StructurePattern pattern, Set<RotationMode> rotations,
                boolean allowMirror) {
            Map<List<PatternOffset>, TransformedPatternVariant> distinct = new LinkedHashMap<>();
            for (TransformedPatternVariant v : allTransforms(pattern, rotations, allowMirror)) {
                distinct.putIfAbsent(v.offsets(), v);
            }
            return List.copyOf(distinct.values());
        }

        /**
         * Every allowed orientation of the pattern, symmetric ones included, in a fixed order: unmirrored first, the identity
         * first of all. Matching tries them in this order, so the same world always forms with the same orientation.
         */
        public static List<TransformedPatternVariant> allTransforms(StructurePattern pattern, Set<RotationMode> rotations,
                boolean allowMirror) {
            List<TransformedPatternVariant> all = new ArrayList<>();
            for (boolean mirrored : allowMirror ? List.of(false, true) : List.of(false)) {
                for (List<Integer> base : baseMatrices(rotations)) {
                    all.add(transform(pattern, mirrored ? multiply(base, MIRROR_X) : base, mirrored));
                }
            }
            return List.copyOf(all);
        }

        /**
         * The pattern under one orientation. {@code matrix} already includes the mirror when {@code mirrored}; a stored
         * orientation is applied to the current pattern this way, never looked up among the deduplicated variants.
         */
        public static TransformedPatternVariant transform(StructurePattern pattern, List<Integer> matrix, boolean mirrored) {
            int[] anchor = anchorOf(pattern);
            List<PatternOffset> offsets = new ArrayList<>();
            int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
            int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
            for (int y = 0; y < pattern.sizeY(); y++) {
                List<String> layer = pattern.layers().get(y);
                for (int z = 0; z < layer.size(); z++) {
                    String row = layer.get(z);
                    for (int x = 0; x < row.length(); x++) {
                        char c = row.charAt(x);
                        if (c == ' ') {
                            continue;
                        }
                        int[] p = apply(matrix, new int[] {x - anchor[0], y - anchor[1], z - anchor[2]});
                        offsets.add(new PatternOffset(p[0], p[1], p[2], c));
                        for (int k = 0; k < 3; k++) {
                            lo[k] = Math.min(lo[k], p[k]);
                            hi[k] = Math.max(hi[k], p[k]);
                        }
                    }
                }
            }
            offsets.sort(Comparator.comparingInt(PatternOffset::dy).thenComparingInt(PatternOffset::dz)
                    .thenComparingInt(PatternOffset::dx));
            if (offsets.isEmpty()) {
                lo = new int[3];
                hi = new int[3];
            }
            return new TransformedPatternVariant(matrix, mirrored, offsets, List.of(lo[0], lo[1], lo[2]),
                    List.of(hi[0], hi[1], hi[2]));
        }

        /** Whether an orientation (matrix with the mirror applied when {@code mirrored}) is allowed by these settings. */
        public static boolean allows(Set<RotationMode> rotations, boolean allowMirror, List<Integer> matrix, boolean mirrored) {
            if (mirrored && !allowMirror) {
                return false;
            }
            List<Integer> base = mirrored ? multiply(matrix, MIRROR_X) : matrix; // MIRROR_X is its own inverse
            return baseMatrices(rotations).contains(base);
        }

        private static Set<List<Integer>> baseMatrices(Set<RotationMode> rotations) {
            Set<RotationMode> modes = rotations.isEmpty() ? EnumSet.of(RotationMode.HORIZONTAL) : rotations;
            Set<List<Integer>> matrices = new LinkedHashSet<>();
            matrices.add(IDENTITY);
            if (modes.contains(RotationMode.HORIZONTAL)) {
                matrices.addAll(closure(List.of(ROT_Y)));
            }
            if (modes.contains(RotationMode.ALL_DIRECTIONS)) {
                matrices.addAll(closure(List.of(ROT_Y, ROT_X)));
            }
            return matrices;
        }

        /**
         * The anchor cell offsets are measured from: the controller symbol, or (controllerless mode) the non-space cell
         * closest to the pattern's center. The same pattern always picks the same cell.
         */
        private static int[] anchorOf(StructurePattern pattern) {
            for (int y = 0; y < pattern.sizeY(); y++) {
                List<String> layer = pattern.layers().get(y);
                for (int z = 0; z < layer.size(); z++) {
                    String row = layer.get(z);
                    for (int x = 0; x < row.length(); x++) {
                        PatternKeyEntry entry = pattern.key().get(row.charAt(x));
                        if (entry != null && entry.controller()) {
                            return new int[] {x, y, z};
                        }
                    }
                }
            }
            // Controllerless: the non-space cell closest to the pattern's center (ties: first from the bottom layer up, row by
            // row). On a symmetric pattern it sits on the symmetry axes, so orientations that look the same collapse into one.
            int[] best = {0, 0, 0};
            long bestDistance = Long.MAX_VALUE;
            for (int y = 0; y < pattern.sizeY(); y++) {
                List<String> layer = pattern.layers().get(y);
                for (int z = 0; z < layer.size(); z++) {
                    String row = layer.get(z);
                    for (int x = 0; x < row.length(); x++) {
                        if (row.charAt(x) == ' ') {
                            continue;
                        }
                        long dx = 2L * x - (row.length() - 1);
                        long dy = 2L * y - (pattern.sizeY() - 1);
                        long dz = 2L * z - (layer.size() - 1);
                        long distance = dx * dx + dy * dy + dz * dz;
                        if (distance < bestDistance) {
                            bestDistance = distance;
                            best = new int[] {x, y, z};
                        }
                    }
                }
            }
            return best;
        }

        private static final List<Integer> IDENTITY = List.of(1, 0, 0, 0, 1, 0, 0, 0, 1);
        private static final List<Integer> ROT_Y = List.of(0, 0, 1, 0, 1, 0, -1, 0, 0);
        private static final List<Integer> ROT_X = List.of(1, 0, 0, 0, 0, -1, 0, 1, 0);
        private static final List<Integer> MIRROR_X = List.of(-1, 0, 0, 0, 1, 0, 0, 0, 1);

        private static Set<List<Integer>> closure(List<List<Integer>> generators) {
            Set<List<Integer>> group = new LinkedHashSet<>();
            group.add(IDENTITY);
            boolean grew = true;
            while (grew) {
                grew = false;
                for (List<Integer> a : List.copyOf(group)) {
                    for (List<Integer> g : generators) {
                        grew |= group.add(multiply(a, g));
                    }
                }
            }
            return group;
        }

        private static List<Integer> multiply(List<Integer> a, List<Integer> b) {
            Integer[] r = new Integer[9];
            for (int i = 0; i < 3; i++) {
                for (int j = 0; j < 3; j++) {
                    int sum = 0;
                    for (int k = 0; k < 3; k++) {
                        sum += a.get(i * 3 + k) * b.get(k * 3 + j);
                    }
                    r[i * 3 + j] = sum;
                }
            }
            return List.of(r);
        }

        private static int[] apply(List<Integer> m, int[] p) {
            int[] r = new int[3];
            for (int i = 0; i < 3; i++) {
                r[i] = m.get(i * 3) * p[0] + m.get(i * 3 + 1) * p[1] + m.get(i * 3 + 2) * p[2];
            }
            return r;
        }
    }

    /**
     * A portable machine carried as an item.
     *
     * @param maxStackSize effective stack size (clamped to 1 when the item is stateful, {@code FA-PF-009})
     * @param declaredMaxStackSize value written by the author
     * @param openScreen how its screen opens ({@code sneak_use} by default when it runs {@code on_use}, else {@code use})
     */
    /**
     * Using the item switches one of its boolean variables on and off (a portable charger's "charging"), which the pack
     * can use anywhere: {@code active_while} on a storage, a recipe condition, the logic, a widget.
     *
     * @param variable the boolean variable flipped
     * @param trigger {@code sneak_use} (sneaking and using the item in the air) or {@code use}
     * @param glint whether the item shines like an enchanted one while the variable is true
     * @param message whether the action bar says the new state
     */
    record ItemToggle(String variable, String trigger, boolean glint, boolean message) {
    }

    record ItemCarrier(Set<ItemOperationMode> operationModes, int maxStackSize, int declaredMaxStackSize,
            Optional<String> barBinding, ScreenOpening openScreen, java.util.OptionalInt maxStateBytes, Optional<ItemToggle> toggle)
            implements CarrierDefinition {

        public ItemCarrier(Set<ItemOperationMode> operationModes, int maxStackSize, int declaredMaxStackSize,
                Optional<String> barBinding, ScreenOpening openScreen, java.util.OptionalInt maxStateBytes) {
            this(operationModes, maxStackSize, declaredMaxStackSize, barBinding, openScreen, maxStateBytes, Optional.empty());
        }

        /** Without a per-machine state size limit (the server's {@code item_state.max_bytes} applies). */
        public ItemCarrier(Set<ItemOperationMode> operationModes, int maxStackSize, int declaredMaxStackSize,
                Optional<String> barBinding, ScreenOpening openScreen) {
            this(operationModes, maxStackSize, declaredMaxStackSize, barBinding, openScreen, java.util.OptionalInt.empty());
        }

        public ItemCarrier {
            operationModes = Collections.unmodifiableSet(operationModes.isEmpty()
                    ? EnumSet.noneOf(ItemOperationMode.class) : EnumSet.copyOf(operationModes));
        }

        /** The default way to open the screen: sneaking when plain use already runs the machine. */
        public static ScreenOpening defaultOpening(Set<ItemOperationMode> modes) {
            return modes.contains(ItemOperationMode.ON_USE) ? ScreenOpening.SNEAK_USE : ScreenOpening.USE;
        }
    }
}
