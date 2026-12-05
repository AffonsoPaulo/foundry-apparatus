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
 * Built-in vocabulary: widgets (spec 001/002) and the full logic vocabulary of spec 003 (contract schema-v1-vocabulary
 * §3–§4). Declarative descriptors only; behavior lives in the logic runtime. Spec 004 opens registration to addons.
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

    /** Operational machine states (formation is the separate {@code formed}). */
    private static final String[] STATES = {"idle", "running", "paused", "errored"};

    private static TriggerDescriptor trigger(String path, ParameterDescriptor... params) {
        return new TriggerDescriptor(id(path), List.of(params));
    }

    private static ConditionDescriptor condition(String path, ParameterDescriptor... params) {
        return new ConditionDescriptor(id(path), List.of(params));
    }

    /**
     * @param cosmetic never persisted when delayed (particles, sounds, animations)
     * @param world changes the world around the machine (needs the owner's permission, FA-RT-051)
     */
    private static ActionDescriptor action(String path, boolean cosmetic, boolean world, ParameterDescriptor... params) {
        return new ActionDescriptor(id(path), List.of(params), cosmetic, world);
    }

    private static ParameterDescriptor state(String name) {
        return optional(name, ValueType.STRING).withAllowedValues(STATES);
    }

    private static ParameterDescriptor variable(boolean required) {
        return (required ? required("variable", ValueType.STRING) : optional("variable", ValueType.STRING)).referencing(ReferenceKind.VARIABLE);
    }

    private static ParameterDescriptor comparison(boolean required) {
        return (required ? required("op", ValueType.STRING) : optional("op", ValueType.STRING))
                .withAllowedValues("eq", "ne", "lt", "le", "gt", "ge");
    }

    private static ParameterDescriptor anchor() {
        return optional("anchor", ValueType.STRING).withAllowedValues("machine", "holder", "target");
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
                widget("button_toggle", true, ReferenceKind.VARIABLE, optional("label", ValueType.STRING),
                        optional("operation", ValueType.OBJECT), optional("cooldown_ticks", ValueType.INTEGER).withMin(2),
                        optional("icon", ValueType.IDENTIFIER)),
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
                // Triggers (spec 003, contract schema-v1-vocabulary §3)
                trigger("recipe_started", optional("recipe", ValueType.IDENTIFIER)),
                trigger("recipe_completed", optional("recipe", ValueType.IDENTIFIER)),
                trigger("state_changed", state("from"), state("to")),
                trigger("formed"),
                trigger("disassembled"),
                trigger("variable_changed", variable(true), comparison(false), optional("value", ValueType.SCALAR)),
                trigger("custom_event", required("event", ValueType.STRING)),
                trigger("interval", required("period_ticks", ValueType.INTEGER).withRange(20, 72000)),
                trigger("player_interact", optional("item", ValueType.STRING), optional("sneaking", ValueType.BOOLEAN)),
                trigger("item_used", optional("sneaking", ValueType.BOOLEAN)),
                trigger("gui_button", required("widget", ValueType.STRING)),
                trigger("redstone_changed", optional("min", ValueType.INTEGER).withRange(0, 15), optional("max", ValueType.INTEGER).withRange(0, 15),
                        optional("rising_edge", ValueType.BOOLEAN)),
                trigger("neighbor_changed", optional("offset", ValueType.LIST), optional("block", ValueType.STRING)),
                trigger("weather_changed", required("to", ValueType.STRING).withAllowedValues("clear", "rain", "thunder")),
                trigger("time_reached", required("time_of_day", ValueType.INTEGER).withRange(0, 23999)),
                trigger("entity_in_area", required("area", ValueType.OBJECT), optional("entity", ValueType.STRING),
                        optional("min_count", ValueType.INTEGER).withMin(1), optional("check_interval_ticks", ValueType.INTEGER).withRange(5, 72000)),
                trigger("item_thrown_in_area", required("area", ValueType.OBJECT), optional("item", ValueType.STRING), optional("fluid", ValueType.STRING),
                        optional("check_interval_ticks", ValueType.INTEGER).withRange(5, 72000)),
                trigger("falling_block_landed", required("area", ValueType.OBJECT), optional("block", ValueType.STRING)),
                trigger("explosion_nearby", required("radius", ValueType.INTEGER).withRange(1, 32), optional("min_power", ValueType.NUMBER).withMin(0)),
                trigger("lightning_struck", required("radius", ValueType.INTEGER).withRange(1, 32)),
                // Conditions (§4.1)
                condition("variable_compare", variable(true), comparison(true), required("value", ValueType.SCALAR)),
                condition("resource_amount", required("storage", ValueType.STRING).referencing(ReferenceKind.STORAGE), comparison(true),
                        required("value", ValueType.NUMBER)),
                condition("redstone_level", comparison(true), required("value", ValueType.INTEGER).withRange(0, 15)),
                condition("machine_state", required("is", ValueType.STRING).withAllowedValues(STATES)),
                condition("formed", required("is", ValueType.BOOLEAN)),
                condition("weather", required("is", ValueType.STRING).withAllowedValues("clear", "rain", "thunder")),
                condition("time_of_day", required("min", ValueType.INTEGER).withRange(0, 23999), required("max", ValueType.INTEGER).withRange(0, 23999)),
                condition("dimension", required("dimension", ValueType.IDENTIFIER)),
                condition("biome", required("biome", ValueType.STRING)),
                condition("block_at", required("offset", ValueType.LIST), required("block", ValueType.STRING), anchor()),
                condition("entity_count", required("area", ValueType.OBJECT), optional("entity", ValueType.STRING), comparison(true),
                        required("value", ValueType.INTEGER).withMin(0)),
                condition("all", required("conditions", ValueType.LIST)),
                condition("any", required("conditions", ValueType.LIST)),
                condition("not", required("condition", ValueType.OBJECT)),
                // Actions (§4.2): game actions persist when delayed, cosmetic ones never do
                action("set_variable", false, false, variable(true), required("value", ValueType.SCALAR)),
                action("add_variable", false, false, variable(true), required("amount", ValueType.SCALAR)),
                action("subtract_variable", false, false, variable(true), required("amount", ValueType.SCALAR)),
                action("toggle_variable", false, false, variable(true)),
                action("cycle_variable", false, false, variable(true), optional("reverse", ValueType.BOOLEAN)),
                action("clamp_variable", false, false, variable(true), required("min", ValueType.SCALAR), required("max", ValueType.SCALAR)),
                action("insert_resource", false, false, required("storage", ValueType.STRING).referencing(ReferenceKind.STORAGE),
                        required("resource", ValueType.RESOURCE_AMOUNT)),
                action("extract_resource", false, false, required("storage", ValueType.STRING).referencing(ReferenceKind.STORAGE),
                        required("resource", ValueType.RESOURCE_AMOUNT)),
                action("set_redstone_output", false, false, required("level", ValueType.INTEGER).withRange(0, 15),
                        optional("duration_ticks", ValueType.INTEGER).withMin(1)),
                action("set_light_level", false, false, required("level", ValueType.INTEGER).withRange(0, 15)),
                action("emit_event", false, false, required("event", ValueType.STRING)),
                action("place_block", false, true, required("offset", ValueType.LIST), required("block", ValueType.OBJECT),
                        optional("replace", ValueType.STRING).withAllowedValues("air_only", "replaceable"), anchor()),
                action("break_block", false, true, required("offset", ValueType.LIST), optional("drop", ValueType.BOOLEAN), anchor()),
                action("transform_block", false, true, required("offset", ValueType.LIST), required("from", ValueType.STRING),
                        required("to", ValueType.OBJECT), anchor()),
                action("drop_item", false, true, required("offset", ValueType.LIST), required("item", ValueType.OBJECT), anchor()),
                action("spawn_entity", false, true, required("entity", ValueType.IDENTIFIER), required("offset", ValueType.LIST),
                        optional("count", ValueType.INTEGER).withRange(1, 16), anchor()),
                action("damage_entities", false, true, required("area", ValueType.OBJECT), required("amount", ValueType.NUMBER).withMin(0),
                        optional("entity", ValueType.STRING), anchor()),
                action("apply_effect", false, true, required("area", ValueType.OBJECT), required("effect", ValueType.IDENTIFIER),
                        required("duration_ticks", ValueType.INTEGER).withRange(1, 72000), optional("amplifier", ValueType.INTEGER).withRange(0, 9),
                        optional("entity", ValueType.STRING), anchor()),
                action("controlled_explosion", false, true, required("offset", ValueType.LIST), required("power", ValueType.NUMBER).withRange(0.5, 4.0),
                        optional("breaks_blocks", ValueType.BOOLEAN), anchor()),
                action("spawn_particles", true, false, required("particle", ValueType.IDENTIFIER), optional("offset", ValueType.LIST),
                        optional("spread", ValueType.LIST), optional("speed", ValueType.NUMBER).withMin(0),
                        required("count", ValueType.INTEGER).withRange(1, 64), optional("color", ValueType.STRING), optional("scale", ValueType.NUMBER).withMin(0)),
                action("play_sound", true, false, required("sound", ValueType.IDENTIFIER), optional("volume", ValueType.NUMBER).withRange(0, 4),
                        optional("pitch", ValueType.NUMBER).withRange(0.5, 2), optional("offset", ValueType.LIST)),
                action("play_animation", true, false, required("event", ValueType.STRING)));
    }

    /** A registry containing only the built-in baseline. */
    public static VocabularyRegistry registry() {
        return VocabularyRegistry.of(descriptors());
    }
}
