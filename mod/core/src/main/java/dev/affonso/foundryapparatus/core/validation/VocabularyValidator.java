package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor.ReferenceKind;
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
    public record MachineScope(Identifier machineId, List<VariableDefinition> variables, List<StorageSlotSpec> storages,
            int upgradeSlots) {
        public MachineScope(Identifier machineId, List<VariableDefinition> variables, List<StorageSlotSpec> storages) {
            this(machineId, variables, storages, 0);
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
            reportUnknown(kind.name().toLowerCase(java.util.Locale.ROOT) + " type", entry.type().toString(),
                    ids.stream().map(Identifier::toString).toList(),
                    entry.span().withFieldPath(JsonPointer.child(entry.span().fieldPath(), "type")));
            return Optional.empty();
        }
        checkParams(entry, descriptor.get(), scope);
        return descriptor;
    }

    /** Validates a widget: type, params, target binding and phase gates. */
    public void checkWidget(GuiWidgetDefinition widget, Optional<MachineScope> scope) {
        TypedEntry entry = new TypedEntry(widget.type(), widget.params(), widget.span());
        Optional<? extends VocabularyDescriptor> d = check(entry, Kind.WIDGET, scope);
        if (d.isEmpty()) {
            return;
        }
        WidgetDescriptor descriptor = (WidgetDescriptor) d.get();
        if (widget.type().equals(BUTTON_TOGGLE)) {
            ctx.gate().use(FeatureGate.Construct.BUTTON_TOGGLE, typeSpan(widget.span())).ifPresent(ctx.out()::add);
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
            } else if (widget.type().equals(BUTTON_TOGGLE) && !(variable.get() instanceof VariableDefinition.BooleanVariable)) {
                mismatch(bindingSpan, "button_toggle needs a boolean variable, '" + target + "' is " + variable.get().typeName(), "boolean");
            } else if (widget.type().equals(VARIABLE_BAR) && !(variable.get() instanceof VariableDefinition.NumberVariable)) {
                mismatch(bindingSpan, "variable_bar needs a number variable, '" + target + "' is " + variable.get().typeName(), "number");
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
        return switch (variable) {
            case VariableDefinition.NumberVariable n -> value instanceof JsonNumber;
            case VariableDefinition.BooleanVariable b -> value instanceof JsonBoolean;
            case VariableDefinition.StringVariable s -> value instanceof JsonString;
        };
    }

    private boolean checkType(ParameterDescriptor p, JsonValue value, SourceSpan span) {
        boolean ok = switch (p.valueType()) {
            case NUMBER -> value instanceof JsonNumber;
            case INTEGER -> value instanceof JsonNumber n && n.isLong();
            case BOOLEAN -> value instanceof JsonBoolean;
            case STRING, IDENTIFIER -> value instanceof JsonString;
            case RESOURCE_AMOUNT, OBJECT -> value instanceof JsonObject;
            case LIST -> value instanceof JsonArray;
            case SCALAR -> value instanceof JsonNumber || value instanceof JsonBoolean || value instanceof JsonString;
        };
        if (!ok) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, span, Map.of("field", p.name(), "expected", typeName(p.valueType())));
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
        if (value instanceof JsonString s && !p.allowedValues().isEmpty() && !p.allowedValues().contains(s.value())) {
            ctx.out().report(DiagnosticCodes.FA_SCH_004, span, Map.of("field", p.name(), "value", "'" + s.value() + "'",
                    "constraint", "one of " + String.join(", ", p.allowedValues())));
            return false;
        }
        return true;
    }

    private static String typeName(ParameterDescriptor.ValueType type) {
        return switch (type) {
            case SCALAR -> "number, boolean or string";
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
