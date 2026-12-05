package dev.affonso.foundryapparatus.core.api;

import static dev.affonso.foundryapparatus.core.api.ParameterDescriptor.optional;
import static dev.affonso.foundryapparatus.core.api.ParameterDescriptor.required;

import dev.affonso.foundryapparatus.core.api.ParameterDescriptor.ReferenceKind;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor.ValueType;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ActionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.TriggerDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.VocabularyDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.WidgetDescriptor;
import java.util.List;
import java.util.Optional;

/**
 * Built-in vocabulary baseline shipped by spec 001 (declarative descriptors only, no runtime behavior).
 * Spec 003 registers the rest of the logic vocabulary; spec 004 opens registration to addons.
 */
public final class BuiltinVocabulary {

    private static final String NS = "foundry_apparatus";

    private BuiltinVocabulary() {
    }

    private static Identifier id(String path) {
        return Identifier.of(NS, path);
    }

    private static WidgetDescriptor widget(String path, boolean interactive, ReferenceKind binding, ParameterDescriptor... params) {
        return new WidgetDescriptor(id(path), List.of(params), interactive, Optional.ofNullable(binding));
    }

    /** All built-in descriptors. */
    public static List<VocabularyDescriptor> descriptors() {
        return List.of(
                // Widgets
                widget("item_slot", true, ReferenceKind.STORAGE, optional("slot", ValueType.INTEGER).withMin(0)),
                widget("upgrade_slot", true, null, optional("slot", ValueType.INTEGER).withMin(0)),
                widget("player_inventory", true, null),
                widget("resource_gauge", false, ReferenceKind.STORAGE,
                        optional("direction", ValueType.STRING).withAllowedValues("up", "down", "left", "right"),
                        optional("xp_levels", ValueType.INTEGER).withRange(1, 30),
                        optional("xp_shift_levels", ValueType.INTEGER).withRange(1, 30)),
                widget("progress_bar", false, null,
                        optional("direction", ValueType.STRING).withAllowedValues("up", "down", "left", "right")),
                widget("variable_bar", false, ReferenceKind.VARIABLE,
                        optional("direction", ValueType.STRING).withAllowedValues("up", "down", "left", "right")),
                widget("variable_text", false, ReferenceKind.VARIABLE, optional("format", ValueType.STRING)),
                widget("button_toggle", true, ReferenceKind.VARIABLE, optional("label", ValueType.STRING)),
                widget("status_indicator", false, null),
                widget("side_config_panel", true, null,
                        optional("auto_buttons", ValueType.STRING).withAllowedValues("bottom", "top", "none"),
                        optional("face_content", ValueType.STRING).withAllowedValues("neighbor", "machine_face", "letter", "icon", "none"),
                        optional("face_icons", ValueType.IDENTIFIER),
                        optional("layout", ValueType.STRING).withAllowedValues("mekanism", "cross", "free"),
                        optional("face_positions", ValueType.STRING),
                        optional("show_name", ValueType.BOOLEAN),
                        optional("indicator", ValueType.STRING).withAllowedValues("none", "square", "name"),
                        optional("title", ValueType.STRING)),
                widget("panel_button", true, null, required("panel", ValueType.STRING),
                        optional("icon", ValueType.IDENTIFIER), optional("tooltip", ValueType.STRING)),
                widget("side_config_button", true, ReferenceKind.STORAGE, required("panel", ValueType.STRING)),
                widget("redstone_button", true, null),
                // Triggers
                new TriggerDescriptor(id("recipe_started"), List.of(optional("recipe", ValueType.IDENTIFIER))),
                new TriggerDescriptor(id("recipe_completed"), List.of(optional("recipe", ValueType.IDENTIFIER))),
                new TriggerDescriptor(id("state_changed"), List.of(
                        optional("state", ValueType.STRING).withAllowedValues("idle", "running", "paused", "errored"))),
                // Conditions
                new ConditionDescriptor(id("variable_compare"), List.of(
                        required("variable", ValueType.STRING).referencing(ReferenceKind.VARIABLE),
                        required("operator", ValueType.STRING).withAllowedValues("==", "!=", "<", "<=", ">", ">="),
                        required("value", ValueType.SCALAR))),
                // Actions
                new ActionDescriptor(id("set_variable"), List.of(
                        required("variable", ValueType.STRING).referencing(ReferenceKind.VARIABLE),
                        required("value", ValueType.SCALAR)), false),
                new ActionDescriptor(id("add_variable"), List.of(
                        required("variable", ValueType.STRING).referencing(ReferenceKind.VARIABLE),
                        required("amount", ValueType.NUMBER)), false));
    }

    /** A registry containing only the built-in baseline. */
    public static VocabularyRegistry registry() {
        return VocabularyRegistry.of(descriptors());
    }
}
