package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlan;
import dev.affonso.foundryapparatus.core.logic.ExecutableLogicPlanCompiler;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.LogicNodeSpec;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.NodeGraphDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.StructuredRule;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.StructuredRuleSet;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.model.TypedEntry;
import dev.affonso.foundryapparatus.core.validation.VocabularyValidator.Kind;
import dev.affonso.foundryapparatus.core.validation.VocabularyValidator.MachineScope;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Validation pass 1 cross-references between definitions, vocabulary checks in machine context, and logic plan
 * compilation.
 *
 * <ul>
 *   <li>Unknown machine, GUI, logic, storage, variable or resource type → {@code FA-REF-001} (did you mean).</li>
 *   <li>Resource type of an optional mod that is not loaded → {@code FA-COMPAT-001}; only the dependent element
 *       (storage, recipe) is disabled.</li>
 *   <li>Recipe entry bound to a storage of another resource type → {@code FA-REF-002}.</li>
 *   <li>Node graph structure → {@code FA-SCH-009} (once per logic definition).</li>
 * </ul>
 * {@code FA-SCH-008} (circular references) cannot occur with the v1 shapes: GUIs and logic files do not reference
 * other GUIs or logic files.
 */
public final class CrossReferenceValidator {

    /** Outcome: compiled plans per machine and the keys of disabled elements. */
    public record Result(SortedMap<Identifier, ExecutableLogicPlan> plans, Set<String> disabledElements, Set<Identifier> invalidRecipes) {
        public Result {
            plans = Collections.unmodifiableSortedMap(new TreeMap<>(plans));
            disabledElements = Collections.unmodifiableSet(new TreeSet<>(disabledElements));
            invalidRecipes = Collections.unmodifiableSet(new TreeSet<>(invalidRecipes));
        }
    }

    private static final Set<String> BUILTIN_NAMESPACES = Set.of("foundry_apparatus", "minecraft");

    private final ValidationContext ctx;
    private final VocabularyValidator vocabulary;
    private final ExecutableLogicPlanCompiler compiler;

    public CrossReferenceValidator(ValidationContext ctx) {
        this.ctx = ctx;
        this.vocabulary = new VocabularyValidator(ctx);
        this.compiler = new ExecutableLogicPlanCompiler(ctx.out(), ctx.environment().vocabulary(),
                ctx.limits().maxGraphNodes(), ctx.limits().maxGraphEdges());
    }

    public Result validate(Collection<ApparatusDefinition> machines, Collection<RecipeDefinition> recipes,
            Map<Identifier, GuiLayoutDefinition> guis, Map<Identifier, LogicDefinition> logics) {
        Set<String> disabled = new TreeSet<>();
        Set<Identifier> invalidRecipes = new TreeSet<>();
        SortedMap<Identifier, ExecutableLogicPlan> plans = new TreeMap<>();
        Map<Identifier, ApparatusDefinition> machinesById = new TreeMap<>();
        machines.forEach(m -> machinesById.put(m.id(), m));

        // Standalone GUIs and logic: context-free checks, once, so unattached files are validated too.
        guis.values().forEach(g -> g.allWidgets().forEach(w -> vocabulary.checkWidget(w, Optional.empty())));
        Set<Identifier> validGraphs = new TreeSet<>();
        logics.forEach((id, logic) -> {
            int logicMark = ctx.out().size();
            if (checkLogicShape(logic) && !ctx.out().hasErrorsSince(logicMark)) {
                validGraphs.add(id);
            }
        });

        for (ApparatusDefinition machine : machinesById.values()) {
            MachineScope scope = scopeOf(machine);
            SourceSpan root = machine.header().source();
            for (StorageSlotSpec storage : machine.storages()) {
                if (!resolveResourceType(storage.resourceType(), child(storage.span(), "resource_type"))) {
                    disabled.add("machine:" + machine.id() + "/storage:" + storage.id());
                }
            }
            if (machine.carrier() instanceof ItemCarrier item && item.barBinding().isPresent()) {
                String bar = item.barBinding().get();
                if (scope.storage(bar).isEmpty() && scope.variable(bar).isEmpty()) {
                    List<String> candidates = new ArrayList<>();
                    machine.storages().forEach(s -> candidates.add(s.id()));
                    machine.variables().forEach(v -> candidates.add(v.name()));
                    vocabulary.reportUnknown("storage or variable", bar, candidates,
                            root.withFieldPath(JsonPointer.child(JsonPointer.child(root.fieldPath(), "carrier"), "bar_binding")));
                }
            }
            machine.inlineGui().ifPresent(g -> checkGuiInScope(g, scope));
            machine.guiRef().ifPresent(ref -> {
                GuiLayoutDefinition gui = guis.get(ref);
                if (gui == null) {
                    vocabulary.reportUnknown("GUI", ref.toString(), ids(guis.keySet()), child(root, "gui"));
                    disabled.add("gui:" + machine.id());
                } else {
                    checkGuiInScope(gui, scope);
                }
            });

            List<ExecutableLogicPlan> parts = new ArrayList<>();
            int mark = ctx.out().size();
            if (machine.logic().isPresent()) {
                LogicDefinition logic = machine.logic().get();
                boolean shapeOk = checkLogicShape(logic);
                checkLogicEntries(logic, Optional.of(scope));
                if (shapeOk && !ctx.out().hasErrorsSince(mark)) {
                    parts.add(compiler.compile(machine.id(), machine.id() + "#inline", logic, machine.variables()));
                }
            }
            for (int i = 0; i < machine.logicRefs().size(); i++) {
                Identifier ref = machine.logicRefs().get(i);
                LogicDefinition logic = logics.get(ref);
                SourceSpan refSpan = root.withFieldPath(JsonPointer.child(JsonPointer.child(root.fieldPath(), "logic_refs"), i));
                if (logic == null) {
                    vocabulary.reportUnknown("logic", ref.toString(), ids(logics.keySet()), refSpan);
                    continue;
                }
                int refMark = ctx.out().size();
                checkLogicEntries(logic, Optional.of(scope));
                if (validGraphs.contains(ref) && !ctx.out().hasErrorsSince(refMark)) {
                    parts.add(compiler.compile(machine.id(), ref.toString(), logic, machine.variables()));
                }
            }
            if (ctx.out().hasErrorsSince(mark)) {
                disabled.add("logic:" + machine.id());
            }
            if (!parts.isEmpty()) {
                plans.put(machine.id(), merge(machine.id(), parts));
            }
        }

        RecipeOutcome outcome = validateRecipes(machinesById, recipes);
        disabled.addAll(outcome.disabled());
        invalidRecipes.addAll(outcome.invalid());
        return new Result(plans, disabled, invalidRecipes);
    }

    /** Disabled and invalid recipes. */
    public record RecipeOutcome(Set<String> disabled, Set<Identifier> invalid) {
    }

    /** Validates recipes only, against the given machines (used for single-document validation as well). */
    public RecipeOutcome validateRecipes(Map<Identifier, ApparatusDefinition> machinesById, Collection<RecipeDefinition> recipes) {
        Set<String> disabled = new TreeSet<>();
        Set<Identifier> invalidRecipes = new TreeSet<>();
        for (RecipeDefinition recipe : recipes) {
            if (recipe instanceof RecipeDefinition.RecipeImport ri) {
                SourceSpan at = ri.header().source();
                for (int i = 0; i < ri.machines().size(); i++) {
                    if (!machinesById.containsKey(ri.machines().get(i))) {
                        vocabulary.reportUnknown("machine", ri.machines().get(i).toString(), ids(machinesById.keySet()),
                                at.withFieldPath(JsonPointer.child(JsonPointer.child(at.fieldPath(), "machines"), i)));
                    }
                }
                continue;
            }
            if (!(recipe instanceof MachineRecipe mr)) {
                continue;
            }
            int mark = ctx.out().size();
            boolean optionalMissing = false;
            SourceSpan root = mr.header().source();
            List<ApparatusDefinition> targets = new ArrayList<>();
            for (int i = 0; i < mr.machines().size(); i++) {
                Identifier target = mr.machines().get(i);
                ApparatusDefinition machine = machinesById.get(target);
                if (machine == null) {
                    vocabulary.reportUnknown("machine", target.toString(), ids(machinesById.keySet()),
                            root.withFieldPath(JsonPointer.child(JsonPointer.child(root.fieldPath(), "machines"), i)));
                } else {
                    targets.add(machine);
                }
            }
            for (ResourceEntry entry : concat(mr.inputs(), mr.allOutputEntries())) {
                int before = ctx.out().size();
                if (!resolveResourceType(entry.type(), child(entry.span(), "type"))) {
                    optionalMissing |= !ctx.out().hasErrorsSince(before);
                    continue;
                }
                entry.storage().ifPresent(storageId -> {
                    for (ApparatusDefinition machine : targets) {
                        Optional<StorageSlotSpec> storage = machine.storage(storageId);
                        SourceSpan span = child(entry.span(), "storage");
                        if (storage.isEmpty()) {
                            vocabulary.reportUnknown("storage", storageId,
                                    machine.storages().stream().map(StorageSlotSpec::id).toList(), span);
                        } else if (!storage.get().resourceType().equals(entry.type())) {
                            ctx.out().report(DiagnosticCodes.FA_REF_002, span, Map.of("detail", "storage '" + storageId + "' of machine '"
                                    + machine.id() + "' holds " + storage.get().resourceType() + ", not " + entry.type(),
                                    "expected", storage.get().resourceType()));
                        }
                    }
                });
            }
            mr.shape().ifPresent(shape -> {
                // A loose item input without its own storage would also draw from the grid and break the shape's "every
                // other slot empty" rule: item inputs of a shaped recipe name a storage other than the grid.
                for (int i = 0; i < mr.inputs().size(); i++) {
                    ResourceEntry in = mr.inputs().get(i);
                    if (in.type().equals(dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.ITEM)
                            && in.storage().map(shape.storage()::equals).orElse(true)) {
                        ctx.out().report(DiagnosticCodes.FA_REF_002, child(in.span(), "storage"), Map.of("detail", "an item input of a recipe with a "
                                + "'shape' must name another storage with \"storage\" (the grid '" + shape.storage() + "' only holds the shape)",
                                "expected", "storage"));
                    }
                }
                SourceSpan span = child(shape.span(), "storage");
                for (ApparatusDefinition machine : targets) {
                    Optional<StorageSlotSpec> storage = machine.storage(shape.storage());
                    if (storage.isEmpty()) {
                        vocabulary.reportUnknown("storage", shape.storage(), machine.storages().stream().map(StorageSlotSpec::id).toList(), span);
                    } else if (storage.get().gridWidth() == 0 || storage.get().direction() == StorageSlotSpec.Direction.OUT) {
                        ctx.out().report(DiagnosticCodes.FA_REF_002, span, Map.of("detail", "storage '" + shape.storage() + "' of machine '"
                                + machine.id() + "' is not an item input laid out as a grid (give it \"grid\": {\"width\", \"height\"})",
                                "expected", "grid"));
                    } else if (shape.shapeless() && shape.ingredients().size() > storage.get().slots()) {
                        ctx.out().report(DiagnosticCodes.FA_REF_002, child(shape.span(), "ingredients"), Map.of("detail", shape.ingredients().size()
                                + " ingredients but the grid '" + shape.storage() + "' of machine '" + machine.id() + "' has "
                                + storage.get().slots() + " slots", "expected", "grid"));
                    } else if (!shape.shapeless() && (shape.width() > storage.get().gridWidth() || shape.height() > storage.get().gridHeight())) {
                        ctx.out().report(DiagnosticCodes.FA_REF_002, child(shape.span(), "pattern"), Map.of("detail", "the pattern is "
                                + shape.width() + "×" + shape.height() + " but the grid '" + shape.storage() + "' of machine '" + machine.id()
                                + "' is " + storage.get().gridWidth() + "×" + storage.get().gridHeight(), "expected", "grid"));
                    }
                }
            });
            for (TypedEntry condition : mr.conditions()) {
                if (targets.isEmpty()) {
                    vocabulary.check(condition, Kind.CONDITION, Optional.empty());
                }
                for (ApparatusDefinition machine : targets) {
                    vocabulary.check(condition, Kind.CONDITION,
                            Optional.of(scopeOf(machine)));
                }
            }
            if (ctx.out().hasErrorsSince(mark)) {
                invalidRecipes.add(mr.header().id());
            } else if (optionalMissing) {
                disabled.add("recipe:" + mr.header().id());
            }
        }
        return new RecipeOutcome(disabled, invalidRecipes);
    }

    private static MachineScope scopeOf(ApparatusDefinition machine) {
        boolean ownBlock = machine.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier
                || machine.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier m
                        && m.mode() == dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode.CONTROLLER;
        return new MachineScope(machine.id(), machine.variables(), machine.storages(), machine.upgrades().slots(),
                Optional.of(carrierOf(machine.carrier())), ownBlock);
    }

    /** The vocabulary's view of a machine shape. */
    public static dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.Carrier carrierOf(
            dev.affonso.foundryapparatus.core.model.CarrierDefinition carrier) {
        return switch (carrier) {
            case dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier b ->
                    dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.Carrier.SINGLE_BLOCK;
            case dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier m ->
                    dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.Carrier.MULTIBLOCK;
            case ItemCarrier i -> dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.Carrier.ITEM;
        };
    }

    private static final Identifier DELAY_NODE = Identifier.of("foundry_apparatus", "delay");

    /** Graph structure and context-free vocabulary checks. */
    private boolean checkLogicShape(LogicDefinition logic) {
        boolean ok = true;
        if (logic instanceof NodeGraphDefinition graph) {
            ok = compiler.validateGraph(graph);
        }
        checkLogicEntries(logic, Optional.empty());
        return ok;
    }

    private void checkLogicEntries(LogicDefinition logic, Optional<MachineScope> scope) {
        switch (logic) {
            case StructuredRuleSet rules -> {
                for (StructuredRule rule : rules.rules()) {
                    vocabulary.check(rule.trigger(), Kind.TRIGGER, scope);
                    rule.conditions().forEach(c -> vocabulary.check(c, Kind.CONDITION, scope));
                    rule.actions().forEach(a -> vocabulary.check(a, Kind.ACTION, scope));
                    rule.elseActions().forEach(a -> vocabulary.check(a, Kind.ACTION, scope));
                    if (scope.isEmpty()) {
                        java.util.stream.Stream.concat(rule.actions().stream(), rule.elseActions().stream())
                                .filter(a -> a.type().equals(DELAY_NODE))
                                .forEach(a -> ctx.out().report(DiagnosticCodes.FA_SCH_002, child(a.span(), "type"), Map.of("field", "type",
                                        "expected", "an action ('foundry_apparatus:delay' is a node graph step; in rules, set 'delay' on the action or the rule)")));
                    }
                }
            }
            case NodeGraphDefinition graph -> {
                for (LogicNodeSpec node : graph.nodes()) {
                    Kind kind = switch (node.kind()) {
                        case TRIGGER -> Kind.TRIGGER;
                        case CONDITION -> Kind.CONDITION;
                        case ACTION -> Kind.ACTION;
                    };
                    vocabulary.check(node.entry(), kind, scope);
                }
            }
        }
    }

    /**
     * Resolves a resource type; reports {@code FA-COMPAT-001} (optional mod absent, returns false without error) or
     * {@code FA-REF-001} (unknown type).
     */
    private boolean resolveResourceType(Identifier type, SourceSpan span) {
        if (ctx.environment().resourceTypes().find(type).isPresent()) {
            return true;
        }
        String nativeMod = dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.OPTIONAL_NATIVE_TYPES.get(type);
        if (nativeMod != null) { // Foundry's own optional type: its mod is missing, or its integration did not start
            ctx.out().report(DiagnosticCodes.FA_COMPAT_001, span, Map.of("value", type, "mod", nativeMod));
            return false;
        }
        if (ctx.environment().resourceTypes().unavailableNamespaces().contains(type.namespace())
                || !BUILTIN_NAMESPACES.contains(type.namespace()) && !ctx.environment().loadedModIds().contains(type.namespace())) {
            ctx.out().report(DiagnosticCodes.FA_COMPAT_001, span, Map.of("value", type, "mod", type.namespace()));
            return false;
        }
        vocabulary.reportUnknown("resource type", type.toString(), ids(ctx.environment().resourceTypes().ids()), span);
        return false;
    }

    private static ExecutableLogicPlan merge(Identifier machineId, List<ExecutableLogicPlan> parts) {
        Map<Identifier, List<ExecutableLogicPlan.CompiledTrigger>> merged = new TreeMap<>();
        for (ExecutableLogicPlan part : parts) {
            part.stepsByTrigger().forEach((k, v) -> merged.computeIfAbsent(k, x -> new ArrayList<>()).addAll(v));
        }
        return new ExecutableLogicPlan(machineId, merged);
    }

    private static List<String> ids(Collection<Identifier> ids) {
        return ids.stream().map(Identifier::toString).toList();
    }

    /** Widgets of every panel against the machine, and storage styles naming storages the machine has. */
    private void checkGuiInScope(GuiLayoutDefinition gui, MachineScope scope) {
        gui.allWidgets().forEach(w -> vocabulary.checkWidget(w, Optional.of(scope)));
        for (String storage : gui.storageStyles().keySet()) {
            if (scope.storage(storage).isEmpty()) {
                vocabulary.reportUnknown("storage", storage, scope.storages().stream().map(StorageSlotSpec::id).toList(),
                        gui.span().withFieldPath(JsonPointer.child(JsonPointer.child(gui.span().fieldPath(), "storage_styles"), storage)));
            }
        }
    }

    private static SourceSpan child(SourceSpan span, String name) {
        return span.withFieldPath(JsonPointer.child(span.fieldPath(), name));
    }

    private static <T> List<T> concat(List<T> a, List<T> b) {
        List<T> result = new ArrayList<>(a);
        result.addAll(b);
        return result;
    }
}
