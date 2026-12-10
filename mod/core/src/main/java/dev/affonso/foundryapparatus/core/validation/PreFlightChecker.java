package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiWidgetDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.LogicEdgeSpec;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.LogicNodeSpec;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.NodeGraphDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.NodeKind;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.StructuredRule;
import dev.affonso.foundryapparatus.core.model.LogicDefinition.StructuredRuleSet;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.AcquisitionCraftingRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.util.ArrayDeque;
import dev.affonso.foundryapparatus.core.runtime.gui.GuiGeometry;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Pre-Flight Problem Hunter (validation pass 1, human-error rules).
 *
 * <ul>
 *   <li>{@code FA-PF-001} recipe amount above every compatible storage capacity (ERROR, recipe disabled);</li>
 *   <li>{@code FA-PF-002} recipe resource type without a compatible storage in a target machine (ERROR, recipe disabled);</li>
 *   <li>{@code FA-PF-003} machine with neither recipes nor logic;</li>
 *   <li>{@code FA-PF-004} controller-mode multiblock with 0 or 2+ controller cells (ERROR);</li>
 *   <li>{@code FA-PF-005} pack assembly tool missing or without an acquisition recipe;</li>
 *   <li>{@code FA-PF-006} widget outside the GUI or overlapping another interactive widget;</li>
 *   <li>{@code FA-PF-007} recipes of one machine with identical inputs and equal priority;</li>
 *   <li>{@code FA-PF-013} logic radii, area centers and offsets beyond the default {@code maxActionRadius};</li>
 *   <li>{@code FA-PF-008} dead logic: node graph nodes unreachable from any trigger, triggers without outgoing edges;</li>
 *   <li>{@code FA-PF-009} stateful item apparatus declaring {@code max_stack_size > 1};</li>
 *   <li>{@code FA-PF-012} rule delay above {@code runtime_defaults.maxDelayTicks} (ERROR).</li>
 * </ul>
 * {@code FA-PF-010} is emitted by validation pass 2 and {@code FA-PF-011} by the identity validator.
 */
public final class PreFlightChecker {

    /** Recipes and machine components disabled by error-level pre-flight rules. */
    public record Result(Set<Identifier> disabledRecipes, Set<String> disabledElements) {
    }

    private final ValidationContext ctx;

    public PreFlightChecker(ValidationContext ctx) {
        this.ctx = ctx;
    }

    public Result check(Map<Identifier, ApparatusDefinition> machines, Map<Identifier, AuxiliaryItemDefinition> items,
            Collection<RecipeDefinition> recipes, Map<Identifier, GuiLayoutDefinition> guis, Map<Identifier, LogicDefinition> logics) {
        Set<Identifier> disabledRecipes = new TreeSet<>();
        Set<String> disabled = new TreeSet<>();
        List<MachineRecipe> machineRecipes = recipes.stream().filter(MachineRecipe.class::isInstance).map(MachineRecipe.class::cast)
                .sorted((a, b) -> a.header().id().compareTo(b.header().id())).toList();

        for (MachineRecipe recipe : machineRecipes) {
            for (Identifier machineId : recipe.machines()) {
                ApparatusDefinition machine = machines.get(machineId);
                if (machine == null) {
                    continue;
                }
                if (checkCapacities(recipe, machine)) {
                    disabledRecipes.add(recipe.header().id());
                }
            }
        }
        checkDuplicateInputs(machineRecipes);

        Set<Identifier> craftable = new TreeSet<>();
        recipes.stream().filter(AcquisitionCraftingRecipe.class::isInstance)
                .forEach(r -> craftable.add(((AcquisitionCraftingRecipe) r).result()));
        for (ApparatusDefinition machine : machines.values()) {
            SourceSpan root = machine.header().source();
            boolean hasRecipe = machineRecipes.stream().anyMatch(r -> r.machines().contains(machine.id()))
                    || recipes.stream().anyMatch(r -> r instanceof RecipeDefinition.RecipeImport ri && ri.machines().contains(machine.id()));
            boolean hasLogic = machine.logic().isPresent() || !machine.logicRefs().isEmpty();
            // a storage that moves by itself (a portable charger charging items, a buffer ejecting) is something to do too
            boolean moves = machine.storages().stream().anyMatch(s -> s.automation().autoEject() || s.automation().autoPull());
            if (!hasRecipe && !hasLogic && !moves) {
                ctx.out().report(DiagnosticCodes.FA_PF_003, at(root, "id"), Map.of("machine", machine.id()));
            }
            if (machine.carrier() instanceof MultiblockCarrier mb) {
                if (mb.mode() == FormationMode.CONTROLLER) {
                    int controllers = ApparatusValidator.countSymbols(mb.pattern(), false);
                    if (controllers != 1) {
                        ctx.out().report(DiagnosticCodes.FA_PF_004, at(at(root, "carrier"), "pattern"), Map.of("count", controllers));
                        disabled.add("machine:" + machine.id() + "/structure");
                    }
                }
                mb.assemblyTool().flatMap(t -> t.item()).ifPresent(tool -> {
                    boolean packNamespace = machines.keySet().stream().anyMatch(id -> id.namespace().equals(tool.namespace()))
                            || items.keySet().stream().anyMatch(id -> id.namespace().equals(tool.namespace()));
                    if (packNamespace && (!items.containsKey(tool) || !craftable.contains(tool))) {
                        ctx.out().report(DiagnosticCodes.FA_PF_005, at(at(at(root, "carrier"), "assembly_tool"), "item"), Map.of("tool", tool));
                    }
                });
            }
            if (machine.carrier() instanceof ItemCarrier item && item.declaredMaxStackSize() > 1
                    && (!machine.storages().isEmpty() || !machine.variables().isEmpty())) {
                ctx.out().report(DiagnosticCodes.FA_PF_009, at(at(root, "carrier"), "max_stack_size"), Map.of("value", item.declaredMaxStackSize()));
            }
            machine.inlineGui().ifPresent(this::checkGui);
            machine.logic().ifPresent(this::checkLogic);
        }
        guis.values().forEach(this::checkGui);
        for (ApparatusDefinition machine : machines.values()) {
            checkRedstoneButton(machine, machine.guiRef().map(guis::get).orElse(null));
        }
        logics.values().forEach(this::checkLogic);
        return new Result(disabledRecipes, disabled);
    }

    // ------------------------------------------------------------------------------------------ recipes

    /** @return {@code true} when an error-level rule disables the recipe */
    private boolean checkCapacities(MachineRecipe recipe, ApparatusDefinition machine) {
        boolean failed = false;
        List<ResourceEntry> outputs = recipe.allOutputEntries();
        for (int i = 0; i < recipe.inputs().size() + outputs.size(); i++) {
            boolean input = i < recipe.inputs().size();
            ResourceEntry entry = input ? recipe.inputs().get(i) : outputs.get(i - recipe.inputs().size());
            if (ctx.environment().resourceTypes().find(entry.type()).isEmpty()) {
                continue; // unknown or optional type: already reported (FA-REF-001 / FA-COMPAT-001)
            }
            List<StorageSlotSpec> candidates = new ArrayList<>();
            if (entry.storage().isPresent()) {
                machine.storage(entry.storage().get()).filter(s -> s.resourceType().equals(entry.type())).ifPresent(candidates::add);
                if (candidates.isEmpty()) {
                    continue; // FA-REF-001 / FA-REF-002 already reported
                }
            } else {
                for (StorageSlotSpec s : machine.storages()) {
                    boolean directionOk = s.direction() == StorageSlotSpec.Direction.BOTH
                            || (input ? s.direction() == StorageSlotSpec.Direction.IN : s.direction() == StorageSlotSpec.Direction.OUT);
                    if (s.resourceType().equals(entry.type()) && directionOk) {
                        candidates.add(s);
                    }
                }
            }
            if (candidates.isEmpty()) {
                ctx.out().report(DiagnosticCodes.FA_PF_002, at(entry.span(), "type"),
                        Map.of("resourceType", entry.type(), "machine", machine.id()));
                failed = true;
                continue;
            }
            StorageSlotSpec largest = candidates.stream().max((a, b) -> Long.compare(a.capacity(), b.capacity())).orElseThrow();
            if (entry.amount() > largest.capacity()) {
                ctx.out().report(DiagnosticCodes.FA_PF_001, at(entry.span(), "amount"), Map.of("amount", entry.amount(),
                        "resource", entry.resource().map(r -> (r.tag() ? "#" : "") + r.id()).orElse(entry.type().toString()),
                        "capacity", largest.capacity(), "storage", largest.id()));
                failed = true;
            }
        }
        return failed;
    }

    private void checkDuplicateInputs(List<MachineRecipe> recipes) {
        Map<String, MachineRecipe> seen = new TreeMap<>();
        for (MachineRecipe r : recipes) {
            if (r.inputs().isEmpty()) {
                continue;
            }
            List<String> inputs = new ArrayList<>();
            for (ResourceEntry e : r.inputs()) {
                inputs.add(e.type() + "|" + e.resource().map(x -> (x.tag() ? "#" : "") + x.id()).orElse("") + "|" + e.amount()
                        + "|" + e.storage().orElse(""));
            }
            inputs.sort(null);
            for (Identifier machine : r.machines()) {
                String key = machine + "#" + r.priority() + "#" + inputs;
                MachineRecipe first = seen.putIfAbsent(key, r);
                if (first != null && !first.header().id().equals(r.header().id())) {
                    ctx.out().report(DiagnosticCodes.FA_PF_007, at(r.header().source(), "inputs"),
                            Map.of("recipe", r.header().id(), "other", first.header().id(), "machine", machine));
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------ GUIs

    /**
     * Widgets must stay inside the panel they are drawn on (the main panel or an extra panel, at its resolved size) and
     * interactive widgets must not overlap others of the same panel. Panels covering each other is intended (an overlay
     * hides what is under it while it is open), so widgets of different panels are never compared.
     */
    private static final Identifier REDSTONE_BUTTON = Identifier.of("foundry_apparatus", "redstone_button");
    private static final Identifier SIDE_CONFIG_PANEL = Identifier.of("foundry_apparatus", "side_config_panel");

    /**
     * {@code FA-PF-016}: players may pick a redstone mode, but nothing on the screen lets them: the layout has its own side
     * configuration (the automatic redstone tab would cover its tabs, so it is not added) or turns the automatic tabs off,
     * and places no {@code redstone_button} itself.
     */
    private void checkRedstoneButton(ApparatusDefinition machine, GuiLayoutDefinition gui) {
        boolean hears = machine.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier
                || machine.carrier() instanceof MultiblockCarrier m && m.mode() == FormationMode.CONTROLLER;
        if (gui == null || !hears || !machine.processing().redstone().choosable()
                || gui.allWidgets().stream().anyMatch(w -> REDSTONE_BUTTON.equals(w.type()))) {
            return;
        }
        boolean ownSides = gui.allWidgets().stream().anyMatch(w -> SIDE_CONFIG_PANEL.equals(w.type()));
        if (!ownSides && gui.autoSideConfig()) {
            return; // the automatic redstone tab is added
        }
        String detail = ownSides ? "the screen has its own side configuration, so no automatic redstone tab is added"
                : "the screen turns the automatic tabs off (auto_side_config: false)";
        ctx.out().report(DiagnosticCodes.FA_PF_016, at(machine.header().source(), "gui"),
                Map.of("machine", machine.id(), "gui", machine.guiRef().orElseThrow(), "detail", detail));
    }

    private void checkGui(GuiLayoutDefinition gui) {
        checkWidgets(gui.widgets(), gui.width(), gui.height());
        List<GuiGeometry.PlacedPanel> placed = GuiGeometry.place(gui);
        for (int i = 0; i < gui.panels().size() && i < placed.size(); i++) {
            GuiGeometry.Rect rect = placed.get(i).rect();
            checkWidgets(gui.panels().get(i).widgets(), rect.width(), rect.height());
        }
    }

    private void checkWidgets(List<GuiWidgetDefinition> widgets, int width, int height) {
        List<GuiWidgetDefinition> interactive = new ArrayList<>();
        for (GuiWidgetDefinition w : widgets) {
            if (w.x() + w.width() > width || w.y() + w.height() > height) {
                ctx.out().report(DiagnosticCodes.FA_PF_006, w.span(), Map.of("widget", w.id(),
                        "detail", "extends outside the " + width + "x" + height + " panel"));
            }
            boolean isInteractive = ctx.environment().vocabulary().findWidget(w.type()).map(d -> d.interactive()).orElse(false);
            if (!isInteractive) {
                continue;
            }
            for (GuiWidgetDefinition other : interactive) {
                if (w.x() < other.x() + other.width() && other.x() < w.x() + w.width()
                        && w.y() < other.y() + other.height() && other.y() < w.y() + w.height()) {
                    ctx.out().report(DiagnosticCodes.FA_PF_006, w.span(), Map.of("widget", w.id(),
                            "detail", "overlaps interactive widget '" + other.id() + "'"));
                    break;
                }
            }
            interactive.add(w);
        }
    }

    // ------------------------------------------------------------------------------------------ logic

    private static final dev.affonso.foundryapparatus.core.api.Identifier DELAY_NODE =
            dev.affonso.foundryapparatus.core.api.Identifier.of("foundry_apparatus", "delay");

    private static final Identifier NEIGHBOR_CHANGED = Identifier.of("foundry_apparatus", "neighbor_changed");


    private static final Identifier PLAYER_INTERACT = Identifier.of("foundry_apparatus", "player_interact");

    /**
     * {@code FA-PF-017}: a {@code neighbor_changed} offset that is not one of the six blocks touching the machine. The game
     * only tells a block about changes next to it, so such a rule can never fire.
     */
    private void checkNeighborOffset(dev.affonso.foundryapparatus.core.model.TypedEntry trigger) {
        if (!NEIGHBOR_CHANGED.equals(trigger.type())
                || !(trigger.params().get("offset").orElse(null) instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray offset)
                || offset.elements().size() != 3) {
            return;
        }
        long distance = 0;
        for (var element : offset.elements()) {
            if (!(element instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber n) || !n.isLong()) {
                return; // the schema reports malformed offsets
            }
            distance += Math.abs(n.longValue());
        }
        if (distance != 1) {
            ctx.out().report(DiagnosticCodes.FA_PF_017, offset.span(), Map.of("offset", offset.elements().stream()
                    .map(e -> ((dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber) e).lexeme()).collect(java.util.stream.Collectors.joining(", ", "[", "]"))));
        }
    }

    /**
     * A click rule that wants a held item while sneaking: a sneaking player holding anything uses the item instead of the
     * block, so the machine never sees that click ({@code FA-PF-018}).
     */
    /** Built-in triggers that point at a block: the only ones an {@code anchor: "target"} step can measure from. */
    static final java.util.Set<String> TARGETED_TRIGGERS = java.util.Set.of("neighbor_changed", "player_interact", "item_used",
            "explosion_nearby", "lightning_struck", "falling_block_landed");

    /**
     * {@code FA-PF-019}: a step with {@code anchor: "target"} under a built-in trigger that never points at a block (a
     * recipe, state, timer or variable trigger): the step is skipped on every firing. {@code custom_event} keeps the
     * target of the rule that raised it, and addon triggers may give one, so neither is reported.
     */
    private void checkTargetAnchor(StructuredRule rule) {
        Identifier trigger = rule.trigger().type();
        if (!"foundry_apparatus".equals(trigger.namespace()) || TARGETED_TRIGGERS.contains(trigger.path())
                || "custom_event".equals(trigger.path())) {
            return;
        }
        java.util.stream.Stream.of(rule.conditions(), rule.actions(), rule.elseActions()).flatMap(List::stream).forEach(step -> {
            if (step.params().get("anchor").orElse(null) instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonString a
                    && "target".equals(a.value())) {
                ctx.out().report(DiagnosticCodes.FA_PF_019, a.span(), Map.of("trigger", trigger.toString()));
            }
        });
    }

    private void checkSneakingClick(dev.affonso.foundryapparatus.core.model.TypedEntry trigger) {
        if (PLAYER_INTERACT.equals(trigger.type())
                && trigger.params().get("sneaking").orElse(null) instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean b && b.value()
                && trigger.params().get("item").orElse(null) instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonString item) {
            ctx.out().report(DiagnosticCodes.FA_PF_018, b.span(), Map.of("item", item.value()));
        }
    }

    private void checkLogic(LogicDefinition logic) {
        switch (logic) {
            case StructuredRuleSet rules -> {
                int limit = ctx.limits().runtimeDefaults().maxDelayTicks();
                for (StructuredRule rule : rules.rules()) {
                    checkSpatial(rule.trigger());
                    checkNeighborOffset(rule.trigger());
                    checkSneakingClick(rule.trigger());
                    checkTargetAnchor(rule);
                    rule.conditions().forEach(this::checkSpatial);
                    rule.actions().forEach(this::checkSpatial);
                    rule.elseActions().forEach(this::checkSpatial);
                    if (rule.delayTicks() > limit) {
                        ctx.out().report(DiagnosticCodes.FA_PF_012, at(rule.span(), "delay"), Map.of("value", rule.delayTicks(), "limit", limit));
                    }
                    java.util.stream.Stream.concat(rule.actions().stream(), rule.elseActions().stream())
                            .filter(a -> a.delayTicks() > limit)
                            .forEach(a -> ctx.out().report(DiagnosticCodes.FA_PF_012, at(a.span(), "delay"),
                                    Map.of("value", a.delayTicks(), "limit", limit)));
                }
            }
            case NodeGraphDefinition graph -> {
                checkDeadNodes(graph);
                int limit = ctx.limits().runtimeDefaults().maxDelayTicks();
                for (LogicNodeSpec n : graph.nodes()) {
                    checkSpatial(n.entry());
                    if (n.kind() == NodeKind.TRIGGER) {
                        checkNeighborOffset(n.entry());
                        checkSneakingClick(n.entry());
                    }
                    if (n.kind() == NodeKind.ACTION && n.entry().type().equals(DELAY_NODE)
                            && n.entry().params().get("ticks").orElse(null) instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber t
                            && t.isLong() && t.longValue() > limit) {
                        ctx.out().report(DiagnosticCodes.FA_PF_012, t.span(), Map.of("value", t.longValue(), "limit", limit));
                    }
                }
            }
        }
    }

    /** Values above the schema maximum are already {@code FA-SCH-004} errors and are not warned about again. */
    private static final long SCHEMA_MAX_RADIUS = 32;

    private void checkSpatial(dev.affonso.foundryapparatus.core.model.TypedEntry entry) {
        checkSpatial(entry.type(), entry.params());
    }

    /**
     * {@code FA-PF-013}: radii, area centers and offsets beyond the server's default {@code maxActionRadius}. The schema
     * allows up to 32, so this is only a warning: a server with a larger limit runs them, the default one denies them at
     * runtime ({@code FA-RT-054}). Nested conditions of {@code all}/{@code any}/{@code not} are checked too.
     */
    private void checkSpatial(Identifier type, JsonObject params) {
        var vocabulary = ctx.environment().vocabulary();
        java.util.Optional<List<dev.affonso.foundryapparatus.core.api.ParameterDescriptor>> schema = vocabulary.findTrigger(type)
                .map(d -> d.parameterSchema())
                .or(() -> vocabulary.findCondition(type).map(d -> d.parameterSchema()))
                .or(() -> vocabulary.findAction(type).map(d -> d.parameterSchema()));
        if (schema.isEmpty()) {
            return; // unknown types were already reported
        }
        int limit = ctx.limits().runtimeDefaults().logic().maxActionRadius();
        for (var p : schema.get()) {
            JsonValue value = params.get(p.name()).orElse(null);
            switch (p.valueType()) {
                case REL_POS -> overRadius(value, limit);
                case AREA -> {
                    if (value instanceof JsonObject area) {
                        if (area.get("radius").orElse(null) instanceof JsonNumber r && r.isLong() && r.longValue() > limit && r.longValue() <= SCHEMA_MAX_RADIUS) {
                            ctx.out().report(DiagnosticCodes.FA_PF_013, r.span(), Map.of("value", r.lexeme(), "limit", limit));
                        }
                        overRadius(area.get("center").orElse(null), limit);
                    }
                }
                case INTEGER -> {
                    if (p.name().equals("radius") && value instanceof JsonNumber r && r.isLong() && r.longValue() > limit && r.longValue() <= SCHEMA_MAX_RADIUS) {
                        ctx.out().report(DiagnosticCodes.FA_PF_013, r.span(), Map.of("value", r.lexeme(), "limit", limit));
                    }
                }
                default -> { }
            }
        }
        List<JsonValue> nested = new ArrayList<>();
        params.get("conditions").ifPresent(v -> { if (v instanceof JsonArray a) nested.addAll(a.elements()); });
        params.get("condition").ifPresent(nested::add);
        for (JsonValue n : nested) {
            if (n instanceof JsonObject o && o.get("type").orElse(null) instanceof JsonString t) {
                Identifier.tryParse(t.value()).ifPresent(id -> checkSpatial(id,
                        o.get("params").orElse(null) instanceof JsonObject np ? np : new JsonObject(Map.of(), o.span())));
            }
        }
    }

    /** Reports the first component of a {@code [dx, dy, dz]} offset beyond the limit. */
    private void overRadius(JsonValue value, int limit) {
        if (value instanceof JsonArray a) {
            for (JsonValue e : a.elements()) {
                if (e instanceof JsonNumber n && n.isLong() && Math.abs(n.longValue()) > limit && Math.abs(n.longValue()) <= SCHEMA_MAX_RADIUS) {
                    ctx.out().report(DiagnosticCodes.FA_PF_013, n.span(), Map.of("value", n.lexeme(), "limit", limit));
                    return;
                }
            }
        }
    }

    private void checkDeadNodes(NodeGraphDefinition graph) {
        Set<String> reachable = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        for (LogicNodeSpec n : graph.nodes()) {
            if (n.kind() == NodeKind.TRIGGER && reachable.add(n.id())) {
                queue.add(n.id());
            }
        }
        while (!queue.isEmpty()) {
            String current = queue.poll();
            for (LogicEdgeSpec e : graph.edges()) {
                if (e.from().equals(current) && reachable.add(e.to())) {
                    queue.add(e.to());
                }
            }
        }
        for (LogicNodeSpec n : graph.nodes()) {
            if (!reachable.contains(n.id())) {
                ctx.out().report(DiagnosticCodes.FA_PF_008, n.span(), Map.of("detail", "node '" + n.id() + "' is never reached from a trigger"));
            } else if (n.kind() == NodeKind.TRIGGER && graph.edges().stream().noneMatch(e -> e.from().equals(n.id()))) {
                ctx.out().report(DiagnosticCodes.FA_PF_008, n.span(), Map.of("detail", "trigger '" + n.id() + "' has no outgoing edge"));
            }
        }
    }

    private static SourceSpan at(SourceSpan span, String child) {
        return span.withFieldPath(JsonPointer.child(span.fieldPath(), child));
    }
}
