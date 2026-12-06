package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor.ReferenceKind;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ActionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.Carrier;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.TriggerDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.VocabularyDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.WidgetDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyRegistry;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiWidgetDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.model.TypedEntry;
import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;

/**
 * Validates open-vocabulary entries against the registered descriptors ({@link VocabularyRegistry}).
 *
 * <ul>
 *   <li>Unknown {@code type} → {@code FA-REF-001} at {@code .../type} with "did you mean" over registered ids.</li>
 *   <li>Unknown parameter → {@code FA-SCH-011}; missing required or wrong JSON type → {@code FA-SCH-002};
 *       bounds or allowed values → {@code FA-SCH-004}; malformed identifier → {@code FA-SCH-003}.</li>
 *   <li>With a {@link MachineScope}: unknown variable/storage reference → {@code FA-REF-001}; value of the wrong
 *       type for the referenced variable → {@code FA-REF-002}.</li>
 * </ul>
 */
public final class VocabularyValidator {

    /** Which descriptor family an entry belongs to. */
    public enum Kind { TRIGGER, CONDITION, ACTION, WIDGET }

    /** Variables and storages of the machine an entry is evaluated for. */
    /** @param ownBlock whether the machine has a block of its own (single block, controller multiblock) */
    public record MachineScope(Identifier machineId, List<VariableDefinition> variables, List<StorageSlotSpec> storages,
            int upgradeSlots, Optional<Carrier> carrier, boolean ownBlock) {
        public MachineScope(Identifier machineId, List<VariableDefinition> variables, List<StorageSlotSpec> storages,
                int upgradeSlots, Optional<Carrier> carrier) {
            this(machineId, variables, storages, upgradeSlots, carrier, carrier.map(c -> c != Carrier.ITEM).orElse(true));
        }

        public MachineScope(Identifier machineId, List<VariableDefinition> variables, List<StorageSlotSpec> storages) {
            this(machineId, variables, storages, 0);
        }

        public MachineScope(Identifier machineId, List<VariableDefinition> variables, List<StorageSlotSpec> storages, int upgradeSlots) {
            this(machineId, variables, storages, upgradeSlots, Optional.empty());
        }

        public Optional<VariableDefinition> variable(String name) {
            return variables.stream().filter(v -> v.name().equals(name)).findFirst();
        }

        public Optional<StorageSlotSpec> storage(String id) {
            return storages.stream().filter(s -> s.id().equals(id)).findFirst();
        }
    }

    private static final Identifier ADD_VARIABLE = Identifier.of("foundry_apparatus", "add_variable");
    private static final Identifier VARIABLE_COMPARE = Identifier.of("foundry_apparatus", "variable_compare");
    private static final Identifier VARIABLE_CHANGED = Identifier.of("foundry_apparatus", "variable_changed");
    /** Built-in entries that only work on one variable type (contract schema-v1-vocabulary §4.2). */
    private static final Map<String, String> NEEDS = Map.of("add_variable", "number", "subtract_variable", "number",
            "clamp_variable", "number", "toggle_variable", "boolean", "cycle_variable", "string");
    private static final Identifier BUTTON_TOGGLE = Identifier.of("foundry_apparatus", "button_toggle");
    private static final Identifier VARIABLE_BAR = Identifier.of("foundry_apparatus", "variable_bar");
    private static final Identifier VARIABLE_TEXT = Identifier.of("foundry_apparatus", "variable_text");

    /** Path prefix of KubeJS hook words (spec 004 T022a). */
    static final String SCRIPT_HOOK_PREFIX = "kubejs/";

    private final ValidationContext ctx;
    private final VocabularyRegistry vocabulary;

    public VocabularyValidator(ValidationContext ctx) {
        this.ctx = ctx;
        this.vocabulary = ctx.environment().vocabulary();
    }

    /** Validates one entry; returns its descriptor when the type is known. */
    public Optional<? extends VocabularyDescriptor> check(TypedEntry entry, Kind kind, Optional<MachineScope> scope) {
        Optional<? extends VocabularyDescriptor> descriptor = switch (kind) {
            case TRIGGER -> vocabulary.findTrigger(entry.type());
            case CONDITION -> vocabulary.findCondition(entry.type());
            case ACTION -> vocabulary.findAction(entry.type());
            case WIDGET -> vocabulary.findWidget(entry.type());
        };
        if (descriptor.isEmpty()) {
            SortedSet<Identifier> ids = switch (kind) {
                case TRIGGER -> vocabulary.triggerIds();
                case CONDITION -> vocabulary.conditionIds();
                case ACTION -> vocabulary.actionIds();
                case WIDGET -> vocabulary.widgetIds();
            };
            String ns = entry.type().namespace();
            List<String> known = ids.stream().map(Identifier::toString).toList();
            boolean probableTypo = !ctx.fuzzy().suggest(entry.type().toString(), known).isEmpty();
            boolean failedExtension = vocabulary.unavailableNamespaces().contains(ns);
            // A KubeJS hook (foundry_apparatus:kubejs/<name>) without KubeJS installed: like any word of a missing optional mod.
            boolean hookWithoutKubeJS = "foundry_apparatus".equals(ns) && entry.type().path().startsWith(SCRIPT_HOOK_PREFIX)
                    && !ctx.environment().loadedModIds().contains("kubejs");
            if (hookWithoutKubeJS || failedExtension || !probableTypo && !"foundry_apparatus".equals(ns) && !"minecraft".equals(ns)
                    && !ctx.environment().loadedModIds().contains(ns)) {
                // A type from an optional mod that is not installed: the element is disabled with a warning, not an error.
                // A close match to a known type (such as 'foundry_aparatus:recipe_completed') is a typo instead: FA-REF-001 below.
                ctx.out().report(DiagnosticCodes.FA_COMPAT_001, entry.span().withFieldPath(JsonPointer.child(entry.span().fieldPath(), "type")),
                        Map.of("value", entry.type(), "mod", hookWithoutKubeJS ? "kubejs" : ns));
                return Optional.empty();
            }
            reportUnknown(kind.name().toLowerCase(java.util.Locale.ROOT) + " type", entry.type().toString(),
                    ids.stream().map(Identifier::toString).toList(),
                    entry.span().withFieldPath(JsonPointer.child(entry.span().fieldPath(), "type")));
            return Optional.empty();
        }
        checkParams(entry, descriptor.get(), scope);
        checkCarrier(entry, descriptor.get(), scope);
        if (kind == Kind.CONDITION) {
            checkNestedConditions(entry, scope);
        }
        return descriptor;
    }

    /** A trigger or action used on a machine shape it does not support (contract §3–§4.2): {@code FA-SCH-002}. */
    private void checkCarrier(TypedEntry entry, VocabularyDescriptor descriptor, Optional<MachineScope> scope) {
        if (scope.isEmpty() || scope.get().carrier().isEmpty()) {
            return;
        }
        Carrier carrier = scope.get().carrier().get();
        java.util.Set<Carrier> supported = switch (descriptor) {
            case TriggerDescriptor t -> t.carriers();
            case ActionDescriptor a -> a.carriers();
            default -> Carrier.ALL;
        };
        SourceSpan typeSpan = entry.span().withFieldPath(JsonPointer.child(entry.span().fieldPath(), "type"));
        if (!supported.contains(carrier)) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, typeSpan, Map.of("field", "type",
                    "expected", descriptor.kindName() + " for " + carrierName(carrier) + " machines ('" + entry.type() + "' only works on "
                            + String.join(" and ", supported.stream().sorted().map(VocabularyValidator::carrierName).toList()) + " machines)"));
        }
        if (supported.contains(carrier) && carrier == Carrier.MULTIBLOCK && !scope.get().ownBlock()
                && entry.type().namespace().equals("foundry_apparatus") && OWN_BLOCK_ONLY.contains(entry.type().path())) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, typeSpan, Map.of("field", "type",
                    "expected", descriptor.kindName() + " a multiblock without a controller can use ('" + entry.type()
                            + "' needs a block of the machine's own: a single block or a multiblock's controller)"));
        }
        if (carrier != Carrier.ITEM && entry.params().get("anchor").orElse(null) instanceof JsonString a && a.value().equals("holder")) {
            ctx.out().report(DiagnosticCodes.FA_SCH_004, a.span(), Map.of("field", "anchor", "value", "'holder'",
                    "constraint", "'machine' or 'target' ('holder' is the player carrying an item machine)"));
        }
    }

    /** Triggers and actions that need the machine's own block: redstone and neighbours reach it, light and signal leave it. */
    static final java.util.Set<String> OWN_BLOCK_ONLY = java.util.Set.of("redstone_changed", "neighbor_changed", "set_redstone_output",
            "set_light_level");

    private static String carrierName(Carrier carrier) {
        return carrier.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** {@code all}/{@code any}/{@code not} hold conditions: each is checked like a top-level one. */
    private void checkNestedConditions(TypedEntry entry, Optional<MachineScope> scope) {
        if (!entry.type().namespace().equals("foundry_apparatus")) {
            return;
        }
        List<JsonValue> nested = switch (entry.type().path()) {
            case "all", "any" -> entry.params().get("conditions").orElse(null) instanceof JsonArray a ? a.elements() : List.of();
            case "not" -> entry.params().get("condition").map(List::of).orElse(List.of());
            default -> List.of();
        };
        if ((entry.type().path().equals("all") || entry.type().path().equals("any"))
                && entry.params().get("conditions").orElse(null) instanceof JsonArray a && (a.elements().isEmpty() || a.elements().size() > 16)) {
            ctx.out().report(DiagnosticCodes.FA_SCH_004, a.span(), Map.of("field", "conditions", "value", a.elements().size() + " conditions",
                    "constraint", "between 1 and 16 conditions"));
        }
        for (JsonValue v : nested) {
            Optional<TypedEntry> child = nestedEntry(v);
            if (child.isEmpty()) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, v.span(), Map.of("field", "condition", "expected", "{\"type\": ..., \"params\": {...}}"));
                continue;
            }
            check(child.get(), Kind.CONDITION, scope);
        }
    }

    private static Optional<TypedEntry> nestedEntry(JsonValue v) {
        if (!(v instanceof JsonObject o) || !(o.get("type").orElse(null) instanceof JsonString t)) {
            return Optional.empty();
        }
        if (o.members().keySet().stream().anyMatch(k -> !k.equals("type") && !k.equals("params"))) {
            return Optional.empty();
        }
        Optional<Identifier> type = Identifier.tryParseVocabularyType(t.value());
        if (type.isEmpty()) {
            return Optional.empty();
        }
        JsonValue params = o.get("params").orElse(null);
        if (params != null && !(params instanceof JsonObject)) {
            return Optional.empty();
        }
        JsonObject p = params instanceof JsonObject po ? po
                : new JsonObject(Map.of(), o.span().withFieldPath(JsonPointer.child(o.span().fieldPath(), "params")));
        return Optional.of(new TypedEntry(type.get(), p, o.span()));
    }

    /** Validates a widget: type, params, target binding and phase gates. */
    public void checkWidget(GuiWidgetDefinition widget, Optional<MachineScope> scope) {
        TypedEntry entry = new TypedEntry(widget.type(), widget.params(), widget.span());
        Optional<? extends VocabularyDescriptor> d = check(entry, Kind.WIDGET, scope);
        if (d.isEmpty()) {
            return;
        }
        WidgetDescriptor descriptor = (WidgetDescriptor) d.get();
        Optional<String> buttonOperation = Optional.empty();
        if (widget.type().equals(BUTTON_TOGGLE)) {
            ctx.gate().use(FeatureGate.Construct.BUTTON_TOGGLE, typeSpan(widget.span())).ifPresent(ctx.out()::add);
            buttonOperation = buttonOperation(widget);
            if (buttonOperation.isEmpty()) {
                return;
            }
            if (buttonOperation.get().equals("fire_trigger")) {
                // fires gui_button for machine logic: accepted, and does nothing until logic runs
                ctx.gate().use(FeatureGate.Construct.LOGIC, typeSpan(widget.span())).ifPresent(ctx.out()::add);
                return;
            }
        }
        if (widget.type().equals(VARIABLE_BAR) || widget.type().equals(VARIABLE_TEXT)) {
            ctx.gate().use(FeatureGate.Construct.VARIABLE_WIDGET, typeSpan(widget.span())).ifPresent(ctx.out()::add);
        }
        SourceSpan bindingSpan = widget.span().withFieldPath(JsonPointer.child(widget.span().fieldPath(), "target_binding"));
        if (widget.type().equals(UPGRADE_SLOT) && scope.isPresent()) {
            checkUpgradeSlot(widget, scope.get());
        }
        if (descriptor.bindingKind().isEmpty()) {
            if (widget.targetBinding().isPresent()) {
                ctx.out().report(DiagnosticCodes.FA_SCH_004, bindingSpan, Map.of("field", "target_binding",
                        "value", "'" + widget.targetBinding().get() + "'", "constraint", "no binding for widget type " + widget.type()));
            }
            return;
        }
        if (widget.targetBinding().isEmpty()) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, bindingSpan, Map.of("field", "target_binding",
                    "expected", descriptor.bindingKind().get().name().toLowerCase(java.util.Locale.ROOT) + " name"));
            return;
        }
        if (scope.isEmpty()) {
            return;
        }
        String target = widget.targetBinding().get();
        if (descriptor.bindingKind().get() == ReferenceKind.STORAGE) {
            Optional<StorageSlotSpec> storage = scope.get().storage(target);
            if (storage.isEmpty()) {
                reportUnknown("storage", target, scope.get().storages().stream().map(StorageSlotSpec::id).toList(), bindingSpan);
            } else if (widget.type().equals(ITEM_SLOT)) {
                checkItemSlot(widget, storage.get(), bindingSpan);
            }
        } else if (descriptor.bindingKind().get() == ReferenceKind.VARIABLE) {
            Optional<VariableDefinition> variable = scope.get().variable(target);
            if (variable.isEmpty()) {
                reportUnknown("variable", target, scope.get().variables().stream().map(VariableDefinition::name).toList(), bindingSpan);
            } else if (buttonOperation.isPresent()) {
                checkButtonVariable(widget, buttonOperation.get(), variable.get(), bindingSpan);
            } else if (widget.type().equals(VARIABLE_BAR) && !(variable.get() instanceof VariableDefinition.NumberVariable)) {
                mismatch(bindingSpan, "variable_bar needs a number variable, '" + target + "' is " + variable.get().typeName(), "number");
            }
        }
    }

    /** What each button operation may carry in its {@code params} (contract schema-v1-vocabulary §5). */
    private static final Map<String, List<String>> BUTTON_OPERATIONS = Map.of(
            "toggle_variable", List.of(), "cycle_variable", List.of("reverse"), "add_variable", List.of("amount"),
            "subtract_variable", List.of("amount"), "set_variable", List.of("value"), "fire_trigger", List.of());

    /**
     * Reads a button's {@code operation} (default {@code toggle_variable}); reports a forbidden type ({@code FA-SCH-002}),
     * unknown or missing params, and returns the operation's local name when it is usable.
     */
    private Optional<String> buttonOperation(GuiWidgetDefinition widget) {
        JsonValue raw = widget.params().get("operation").orElse(null);
        if (raw == null) {
            return Optional.of("toggle_variable");
        }
        SourceSpan span = raw.span();
        JsonObject o = raw instanceof JsonObject obj ? obj : null;
        Optional<Identifier> type = o != null && o.get("type").orElse(null) instanceof JsonString t
                ? Identifier.tryParseVocabularyType(t.value()) : Optional.empty();
        if (type.isEmpty() || !type.get().namespace().equals("foundry_apparatus") || !BUTTON_OPERATIONS.containsKey(type.get().path())) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, o != null && o.get("type").isPresent() ? o.get("type").get().span() : span,
                    Map.of("field", "operation.type", "expected",
                            "toggle_variable, cycle_variable, add_variable, subtract_variable, set_variable or fire_trigger"));
            return Optional.empty();
        }
        String op = type.get().path();
        for (String k : o.members().keySet()) {
            if (!k.equals("type") && !k.equals("params")) {
                ctx.out().report(DiagnosticCodes.FA_SCH_011, o.members().get(k).keySpan(), Map.of("field", k, "didYouMean", ""));
            }
        }
        JsonObject params = o.get("params").orElse(null) instanceof JsonObject p ? p : null;
        List<String> allowed = BUTTON_OPERATIONS.get(op);
        if (params != null) {
            for (JsonObject.Member m : params.members().values()) {
                if (!allowed.contains(m.name())) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_011, m.keySpan(), Map.of("field", m.name(), "didYouMean", ""));
                }
            }
        }
        boolean ok = true;
        if (op.equals("add_variable") || op.equals("subtract_variable")) {
            JsonValue amount = params == null ? null : params.get("amount").orElse(null);
            if (!(amount instanceof JsonNumber)) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, amount != null ? amount.span() : span, Map.of("field", "amount", "expected", "number"));
                ok = false;
            }
        } else if (op.equals("set_variable")) {
            JsonValue value = params == null ? null : params.get("value").orElse(null);
            if (!(value instanceof JsonNumber || value instanceof JsonBoolean || value instanceof JsonString)) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, value != null ? value.span() : span,
                        Map.of("field", "value", "expected", "number, boolean or string (a fixed value)"));
                ok = false;
            }
        } else if (op.equals("cycle_variable") && params != null && params.get("reverse").isPresent()
                && !(params.get("reverse").get() instanceof JsonBoolean)) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, params.get("reverse").get().span(), Map.of("field", "reverse", "expected", "boolean"));
            ok = false;
        }
        return ok ? Optional.of(op) : Optional.empty();
    }

    /** The bound variable must suit the button's operation: toggle → boolean, cycle → string, add/subtract → number, set → the value's type. */
    private void checkButtonVariable(GuiWidgetDefinition widget, String op, VariableDefinition variable, SourceSpan bindingSpan) {
        String needed = switch (op) {
            case "toggle_variable" -> "boolean";
            case "cycle_variable" -> "string";
            case "add_variable", "subtract_variable" -> "number";
            default -> null;
        };
        if (needed != null && !variable.typeName().equals(needed)) {
            mismatch(bindingSpan, "a button with " + op + " needs a " + needed + " variable, '" + variable.name() + "' is "
                    + variable.typeName(), needed);
            return;
        }
        if (op.equals("set_variable")) {
            JsonValue value = ((JsonObject) ((JsonObject) widget.params().get("operation").orElseThrow()).get("params").orElseThrow())
                    .get("value").orElseThrow();
            if (!matches(variable, value)) {
                mismatch(value.span(), "'value' is a " + value.typeName() + " but variable '" + variable.name() + "' is " + variable.typeName(),
                        variable.typeName());
            }
        }
    }

    private static final Identifier ITEM_SLOT = Identifier.of("foundry_apparatus", "item_slot");
    private static final Identifier UPGRADE_SLOT = Identifier.of("foundry_apparatus", "upgrade_slot");

    /** An upgrade slot shows one of the machine's upgrade slots: the machine needs upgrades.slots and the slot must exist. */
    private void checkUpgradeSlot(GuiWidgetDefinition widget, MachineScope scope) {
        if (scope.upgradeSlots() <= 0) {
            ctx.out().report(DiagnosticCodes.FA_SCH_004, typeSpan(widget.span()), Map.of("field", "type",
                    "value", "'foundry_apparatus:upgrade_slot'",
                    "constraint", "a machine with upgrade slots ('" + scope.machineId() + "' declares no upgrades.slots)"));
            return;
        }
        Optional<JsonValue> slot = widget.params().get("slot");
        if (slot.isPresent() && slot.get() instanceof JsonValue.JsonNumber number
                && number.value().compareTo(java.math.BigDecimal.valueOf(scope.upgradeSlots())) >= 0) {
            ctx.out().report(DiagnosticCodes.FA_SCH_004, number.span(), Map.of("field", "slot", "value", number.lexeme(),
                    "constraint", "an upgrade slot of '" + scope.machineId() + "', which has " + scope.upgradeSlots()
                            + " (0 to " + (scope.upgradeSlots() - 1) + ")"));
        }
    }

    /** An item slot shows one slot of an item storage: the storage must hold items and the slot must exist. */
    private void checkItemSlot(GuiWidgetDefinition widget, StorageSlotSpec storage, SourceSpan bindingSpan) {
        if (!storage.resourceType().equals(dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.ITEM)) {
            mismatch(bindingSpan, "item_slot needs an item storage, '" + storage.id() + "' holds " + storage.resourceType(), "item storage");
            return;
        }
        Optional<JsonValue> slot = widget.params().get("slot");
        if (slot.isPresent() && slot.get() instanceof JsonValue.JsonNumber number
                && number.value().compareTo(java.math.BigDecimal.valueOf(storage.slots())) >= 0) {
            ctx.out().report(DiagnosticCodes.FA_SCH_004, number.span(), Map.of("field", "slot", "value", number.lexeme(),
                    "constraint", "a slot of '" + storage.id() + "', which has " + storage.slots() + " (0 to " + (storage.slots() - 1) + ")"));
        }
    }

    private static SourceSpan typeSpan(SourceSpan entry) {
        return entry.withFieldPath(JsonPointer.child(entry.fieldPath(), "type"));
    }

    private void checkParams(TypedEntry entry, VocabularyDescriptor descriptor, Optional<MachineScope> scope) {
        JsonObject params = entry.params();
        String paramsPointer = JsonPointer.child(entry.span().fieldPath(), "params");
        List<String> names = descriptor.parameterSchema().stream().map(ParameterDescriptor::name).toList();
        for (JsonObject.Member m : params.members().values()) {
            if (!names.contains(m.name())) {
                String didYouMean = FuzzyIdMatcher.formatCandidates(ctx.fuzzy().suggest(m.name(), names))
                        .map(c -> " (did you mean " + c + "?)").orElse("");
                ctx.out().report(DiagnosticCodes.FA_SCH_011, m.keySpan(), Map.of("field", m.name(), "didYouMean", didYouMean));
            }
        }
        Optional<VariableDefinition> referencedVariable = Optional.empty();
        eventNameParam = entry.type().namespace().equals("foundry_apparatus")
                && (entry.type().path().equals("custom_event") || entry.type().path().equals("emit_event"));
        for (ParameterDescriptor p : descriptor.parameterSchema()) {
            Optional<JsonValue> value = params.get(p.name());
            SourceSpan span = value.map(JsonValue::span)
                    .orElse(entry.span().withFieldPath(JsonPointer.child(paramsPointer, p.name())));
            if (value.isEmpty()) {
                if (p.required()) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_002, span, Map.of("field", p.name(), "expected", typeName(p.valueType())));
                }
                continue;
            }
            if (!checkType(p, value.get(), span)) {
                continue;
            }
            if (isVarRef(value.get()) && scope.isPresent()) {
                JsonString ref = (JsonString) ((JsonObject) value.get()).get("var").orElseThrow();
                Optional<VariableDefinition> v = scope.get().variable(ref.value());
                if (v.isEmpty()) {
                    reportUnknown("variable", ref.value(), scope.get().variables().stream().map(VariableDefinition::name).toList(), ref.span());
                } else if (p.valueType() == ParameterDescriptor.ValueType.NUMBER_OR_VAR && !(v.get() instanceof VariableDefinition.NumberVariable)) {
                    mismatch(ref.span(), "'" + p.name() + "' reads variable '" + v.get().name() + "', which is " + v.get().typeName(), "number");
                }
                continue;
            }
            if (p.referenceKind().isPresent() && scope.isPresent() && value.get() instanceof JsonString s) {
                if (p.referenceKind().get() == ReferenceKind.VARIABLE) {
                    referencedVariable = scope.get().variable(s.value());
                    if (referencedVariable.isEmpty()) {
                        reportUnknown("variable", s.value(), scope.get().variables().stream().map(VariableDefinition::name).toList(), span);
                    }
                } else if (p.referenceKind().get() == ReferenceKind.STORAGE && scope.get().storage(s.value()).isEmpty()) {
                    reportUnknown("storage", s.value(), scope.get().storages().stream().map(StorageSlotSpec::id).toList(), span);
                }
            }
        }
        referencedVariable.ifPresent(v -> checkVariableSemantics(entry, descriptor, v, paramsPointer));
    }

    /** Built-in type semantics between a referenced variable and the other parameters. */
    private void checkVariableSemantics(TypedEntry entry, VocabularyDescriptor descriptor, VariableDefinition variable, String paramsPointer) {
        JsonObject params = entry.params();
        for (ParameterDescriptor p : descriptor.parameterSchema()) {
            if (p.valueType() != ParameterDescriptor.ValueType.SCALAR) {
                continue;
            }
            params.get(p.name()).ifPresent(value -> {
                if (!matches(variable, value)) {
                    mismatch(value.span(), "'" + p.name() + "' is a " + value.typeName() + " but variable '" + variable.name()
                            + "' is " + variable.typeName(), variable.typeName());
                } else if (variable instanceof VariableDefinition.StringVariable sv && value instanceof JsonString s
                        && !sv.allowedValues().isEmpty() && !sv.allowedValues().contains(s.value())) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_004, value.span(), Map.of("field", p.name(), "value", "'" + s.value() + "'",
                            "constraint", "one of " + String.join(", ", sv.allowedValues())));
                }
            });
        }
        String needed = NEEDS.get(entry.type().path());
        if (entry.type().namespace().equals("foundry_apparatus") && needed != null && !variable.typeName().equals(needed)) {
            mismatch(params.get("variable").map(JsonValue::span).orElse(entry.span()),
                    entry.type().path() + " needs a " + needed + " variable, '" + variable.name() + "' is " + variable.typeName(), needed);
        }
        if ((entry.type().equals(VARIABLE_COMPARE) || entry.type().equals(VARIABLE_CHANGED)) && !(variable instanceof VariableDefinition.NumberVariable)
                && params.get("op").orElse(null) instanceof JsonString op && List.of("lt", "le", "gt", "ge").contains(op.value())) {
            mismatch(op.span(), "op '" + op.value() + "' needs a number variable, '" + variable.name() + "' is "
                    + variable.typeName(), "number");
        }
    }

    private static boolean matches(VariableDefinition variable, JsonValue value) {
        if (isVarRef(value)) {
            return true;
        }
        return switch (variable) {
            case VariableDefinition.NumberVariable n -> value instanceof JsonNumber;
            case VariableDefinition.BooleanVariable b -> value instanceof JsonBoolean;
            case VariableDefinition.StringVariable s -> value instanceof JsonString;
        };
    }

    /** Set while checking {@code custom_event}/{@code emit_event}, whose event names follow {@code [a-z0-9_]{1,32}}. */
    private boolean eventNameParam;

    private boolean checkType(ParameterDescriptor p, JsonValue value, SourceSpan span) {
        boolean ok = switch (p.valueType()) {
            case NUMBER -> value instanceof JsonNumber;
            case INTEGER -> value instanceof JsonNumber n && n.isLong();
            case BOOLEAN -> value instanceof JsonBoolean;
            case STRING, IDENTIFIER -> value instanceof JsonString;
            case RESOURCE_AMOUNT, OBJECT -> value instanceof JsonObject;
            case LIST -> value instanceof JsonArray;
            case SCALAR -> value instanceof JsonNumber || value instanceof JsonBoolean || value instanceof JsonString || isVarRef(value);
            case NUMBER_OR_VAR -> value instanceof JsonNumber || isVarRef(value);
            case REL_POS -> relPos(value);
            case AREA -> area(value);
        };
        if (!ok) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, span, Map.of("field", p.name(), "expected", typeName(p.valueType())));
            return false;
        }
        if ((p.valueType() == ParameterDescriptor.ValueType.REL_POS || p.valueType() == ParameterDescriptor.ValueType.AREA)
                && !checkSpatialDomain(p, value)) {
            return false;
        }
        if (p.valueType() == ParameterDescriptor.ValueType.IDENTIFIER && Identifier.tryParse(((JsonString) value).value()).isEmpty()) {
            ctx.out().report(DiagnosticCodes.FA_SCH_003, span, Map.of("value", ((JsonString) value).value()));
            return false;
        }
        if (value instanceof JsonNumber n) {
            double d = n.doubleValue();
            if ((p.min().isPresent() && d < p.min().get()) || (p.max().isPresent() && d > p.max().get())) {
                ctx.out().report(DiagnosticCodes.FA_SCH_004, span, Map.of("field", p.name(), "value", n.lexeme(),
                        "constraint", "between " + p.min().map(String::valueOf).orElse("-inf") + " and " + p.max().map(String::valueOf).orElse("+inf")));
                return false;
            }
        }
        if (p.name().equals("event") && p.allowedValues().isEmpty() && eventNameParam && value instanceof JsonString e
                && !e.value().matches("[a-z0-9_]{1,32}")) {
            ctx.out().report(DiagnosticCodes.FA_SCH_004, span, Map.of("field", "event", "value", "'" + e.value() + "'",
                    "constraint", "1 to 32 characters of a-z, 0-9 and _"));
            return false;
        }
        if (value instanceof JsonString s && !p.allowedValues().isEmpty() && !p.allowedValues().contains(s.value())) {
            ctx.out().report(DiagnosticCodes.FA_SCH_004, span, Map.of("field", p.name(), "value", "'" + s.value() + "'",
                    "constraint", "one of " + String.join(", ", p.allowedValues())));
            return false;
        }
        return true;
    }

    /** {@code {"var": "<variable>"}}: a value read from a machine variable. */
    static boolean isVarRef(JsonValue value) {
        return value instanceof JsonObject o && o.members().size() == 1 && o.get("var").orElse(null) instanceof JsonString;
    }

    /** Shape only: three integers. The -32..32 domain is checked by {@link #checkSpatialDomain}. */
    private static boolean relPos(JsonValue value) {
        return value instanceof JsonArray a && a.elements().size() == 3
                && a.elements().stream().allMatch(e -> e instanceof JsonNumber n && n.isLong());
    }

    /** Shape only: an integer radius and an optional center. */
    private static boolean area(JsonValue value) {
        return value instanceof JsonObject o && o.get("radius").orElse(null) instanceof JsonNumber r && r.isLong()
                && o.members().keySet().stream().allMatch(k -> k.equals("radius") || k.equals("center"))
                && o.get("center").map(VocabularyValidator::relPos).orElse(true);
    }

    /** Schema maxima of positions and areas (contract §2): components within -32..32, radius within 1..32. */
    private boolean checkSpatialDomain(ParameterDescriptor p, JsonValue value) {
        JsonValue pos = p.valueType() == ParameterDescriptor.ValueType.AREA ? ((JsonObject) value).get("center").orElse(null) : value;
        if (p.valueType() == ParameterDescriptor.ValueType.AREA) {
            JsonNumber r = (JsonNumber) ((JsonObject) value).get("radius").orElseThrow();
            if (r.longValue() < 1 || r.longValue() > 32) {
                ctx.out().report(DiagnosticCodes.FA_SCH_004, r.span(), Map.of("field", "radius", "value", r.lexeme(), "constraint", "between 1 and 32"));
                return false;
            }
        }
        if (pos instanceof JsonArray a) {
            for (JsonValue e : a.elements()) {
                if (Math.abs(((JsonNumber) e).longValue()) > 32) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_004, e.span(), Map.of("field", p.name(), "value", ((JsonNumber) e).lexeme(),
                            "constraint", "between -32 and 32"));
                    return false;
                }
            }
        }
        return true;
    }

    private static String typeName(ParameterDescriptor.ValueType type) {
        return switch (type) {
            case SCALAR -> "number, boolean, string or {\"var\": name}";
            case NUMBER_OR_VAR -> "number or {\"var\": name}";
            case REL_POS -> "[dx, dy, dz] integers between -32 and 32";
            case AREA -> "{\"center\"?: [dx, dy, dz], \"radius\": 1..32}";
            case RESOURCE_AMOUNT -> "resource amount object";
            default -> type.name().toLowerCase(java.util.Locale.ROOT);
        };
    }

    private void mismatch(SourceSpan span, String detail, String expected) {
        ctx.out().report(DiagnosticCodes.FA_REF_002, span, Map.of("detail", detail, "expected", expected));
    }

    /** {@code FA-REF-001} with fuzzy candidates (suggestion omitted when there is none). */
    public void reportUnknown(String kind, String value, Collection<String> candidates, SourceSpan span) {
        Map<String, Object> args = new java.util.HashMap<>(Map.of("kind", kind, "value", value));
        FuzzyIdMatcher.formatCandidates(ctx.fuzzy().suggest(value, candidates)).ifPresent(c -> args.put("candidates", c));
        ctx.out().report(DiagnosticCodes.FA_REF_001, span, args);
    }
}
