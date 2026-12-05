package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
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
            if (!hasRecipe && !hasLogic) {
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

    private void checkLogic(LogicDefinition logic) {
        switch (logic) {
            case StructuredRuleSet rules -> {
                int limit = ctx.limits().runtimeDefaults().maxDelayTicks();
                for (StructuredRule rule : rules.rules()) {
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
                    if (n.kind() == NodeKind.ACTION && n.entry().type().equals(DELAY_NODE)
                            && n.entry().params().get("ticks").orElse(null) instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber t
                            && t.isLong() && t.longValue() > limit) {
                        ctx.out().report(DiagnosticCodes.FA_PF_012, t.span(), Map.of("value", t.longValue(), "limit", limit));
                    }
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
