package dev.affonso.foundryapparatus.core.api;

import static dev.affonso.foundryapparatus.core.api.ParameterDescriptor.optional;
import static dev.affonso.foundryapparatus.core.api.ParameterDescriptor.required;

import dev.affonso.foundryapparatus.core.api.ParameterDescriptor.ReferenceKind;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor.ValueType;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ActionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.Carrier;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.TriggerDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.VocabularyDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.WidgetDescriptor;
import java.util.List;
import java.util.Optional;
import java.util.Set;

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

    private static final String[] WEATHER = {"clear", "rain", "thunder"};
    private static final Set<Carrier> ALL = Carrier.ALL;
    /** Machines placed in the world (blocks and multiblocks), never item machines. */
    private static final Set<Carrier> PLACED = Set.of(Carrier.SINGLE_BLOCK, Carrier.MULTIBLOCK);
    private static final Set<Carrier> MULTIBLOCK = Set.of(Carrier.MULTIBLOCK);
    private static final Set<Carrier> ITEM = Set.of(Carrier.ITEM);

    private static TriggerDescriptor trigger(String path, Set<Carrier> carriers, ParameterDescriptor... params) {
        return new TriggerDescriptor(id(path), List.of(params), carriers);
    }

    private static ConditionDescriptor condition(String path, ParameterDescriptor... params) {
        return new ConditionDescriptor(id(path), List.of(params));
    }

    /**
     * A game action: persisted when delayed.
     *
     * @param world changes the world around the machine (needs the owner's permission, FA-RT-051)
     */
    private static ActionDescriptor game(String path, boolean world, Set<Carrier> carriers, ParameterDescriptor... params) {
        return new ActionDescriptor(id(path), List.of(params), false, world, carriers);
    }

    /** A cosmetic action: client-side only, never persisted when delayed. */
    private static ActionDescriptor cosmetic(String path, ParameterDescriptor... params) {
        return new ActionDescriptor(id(path), List.of(params), true, false, ALL);
    }

    private static ParameterDescriptor event() {
        return required("event", ValueType.STRING);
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
                        optional("direction", ValueType.STRING).withAllowedValues("up", "down", "left", "right"),
                        optional("show_recipes", ValueType.BOOLEAN)),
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
                trigger("recipe_started", ALL, optional("recipe", ValueType.IDENTIFIER)),
                trigger("recipe_completed", ALL, optional("recipe", ValueType.IDENTIFIER)),
                trigger("state_changed", ALL, state("from"), state("to")),
                trigger("formed", MULTIBLOCK),
                trigger("disassembled", MULTIBLOCK),
                trigger("variable_changed", ALL, variable(true), comparison(false), optional("value", ValueType.SCALAR)),
                trigger("custom_event", ALL, event()),
                trigger("interval", PLACED, required("period_ticks", ValueType.INTEGER).withRange(20, 72000)),
                trigger("player_interact", PLACED, optional("item", ValueType.STRING), optional("sneaking", ValueType.BOOLEAN)),
                trigger("item_used", ITEM, optional("sneaking", ValueType.BOOLEAN)),
                trigger("gui_button", ALL, required("widget", ValueType.STRING)),
                trigger("redstone_changed", PLACED, optional("min", ValueType.INTEGER).withRange(0, 15),
                        optional("max", ValueType.INTEGER).withRange(0, 15), optional("rising_edge", ValueType.BOOLEAN)),
                trigger("neighbor_changed", PLACED, optional("offset", ValueType.REL_POS), optional("block", ValueType.STRING)),
                trigger("weather_changed", ALL, required("to", ValueType.STRING).withAllowedValues(WEATHER)),
                trigger("time_reached", ALL, required("time_of_day", ValueType.INTEGER).withRange(0, 23999)),
                trigger("entity_in_area", ALL, required("area", ValueType.AREA), optional("entity", ValueType.STRING),
                        optional("min_count", ValueType.INTEGER).withMin(1), optional("check_interval_ticks", ValueType.INTEGER).withRange(5, 72000)),
                trigger("item_thrown_in_area", PLACED, required("area", ValueType.AREA), optional("item", ValueType.STRING),
                        optional("fluid", ValueType.STRING), optional("check_interval_ticks", ValueType.INTEGER).withRange(5, 72000)),
                trigger("falling_block_landed", PLACED, required("area", ValueType.AREA), optional("block", ValueType.STRING)),
                trigger("explosion_nearby", PLACED, required("radius", ValueType.INTEGER).withRange(1, 32),
                        optional("min_power", ValueType.NUMBER).withMin(0)),
                trigger("lightning_struck", PLACED, required("radius", ValueType.INTEGER).withRange(1, 32)),
                // Conditions (§4.1)
                condition("variable_compare", variable(true), comparison(true), required("value", ValueType.SCALAR)),
                condition("resource_amount", required("storage", ValueType.STRING).referencing(ReferenceKind.STORAGE), comparison(true),
                        required("value", ValueType.NUMBER)),
                condition("redstone_level", comparison(true), required("value", ValueType.INTEGER).withRange(0, 15)),
                condition("machine_state", required("is", ValueType.STRING).withAllowedValues(STATES)),
                condition("formed", required("is", ValueType.BOOLEAN)),
                condition("weather", required("is", ValueType.STRING).withAllowedValues(WEATHER)),
                condition("time_of_day", required("min", ValueType.INTEGER).withRange(0, 23999), required("max", ValueType.INTEGER).withRange(0, 23999)),
                condition("dimension", required("dimension", ValueType.IDENTIFIER)),
                condition("biome", required("biome", ValueType.STRING)),
                condition("block_at", required("offset", ValueType.REL_POS), required("block", ValueType.STRING), anchor()),
                condition("entity_count", required("area", ValueType.AREA), optional("entity", ValueType.STRING), comparison(true),
                        required("value", ValueType.INTEGER).withMin(0)),
                condition("all", required("conditions", ValueType.LIST)),
                condition("any", required("conditions", ValueType.LIST)),
                condition("not", required("condition", ValueType.OBJECT)),
                // Actions (§4.2): game actions persist when delayed, cosmetic ones never do
                game("set_variable", false, ALL, variable(true), required("value", ValueType.SCALAR)),
                game("add_variable", false, ALL, variable(true), required("amount", ValueType.NUMBER_OR_VAR)),
                game("subtract_variable", false, ALL, variable(true), required("amount", ValueType.NUMBER_OR_VAR)),
                game("toggle_variable", false, ALL, variable(true)),
                game("cycle_variable", false, ALL, variable(true), optional("reverse", ValueType.BOOLEAN)),
                game("clamp_variable", false, ALL, variable(true), required("min", ValueType.NUMBER_OR_VAR), required("max", ValueType.NUMBER_OR_VAR)),
                game("insert_resource", false, ALL, required("storage", ValueType.STRING).referencing(ReferenceKind.STORAGE),
                        required("resource", ValueType.RESOURCE_AMOUNT)),
                game("extract_resource", false, ALL, required("storage", ValueType.STRING).referencing(ReferenceKind.STORAGE),
                        required("resource", ValueType.RESOURCE_AMOUNT)),
                game("set_redstone_output", false, PLACED, required("level", ValueType.INTEGER).withRange(0, 15),
                        optional("duration_ticks", ValueType.INTEGER).withMin(1)),
                game("set_light_level", false, PLACED, required("level", ValueType.INTEGER).withRange(0, 15)),
                game("emit_event", false, ALL, event()),
                game("delay", false, ALL, required("ticks", ValueType.INTEGER).withRange(1, 72000)),
                game("place_block", true, ALL, required("offset", ValueType.REL_POS), required("block", ValueType.OBJECT),
                        optional("replace", ValueType.STRING).withAllowedValues("air_only", "replaceable"), anchor()),
                game("break_block", true, ALL, required("offset", ValueType.REL_POS), optional("drop", ValueType.BOOLEAN), anchor()),
                game("transform_block", true, ALL, required("offset", ValueType.REL_POS), required("from", ValueType.STRING),
                        required("to", ValueType.OBJECT), anchor()),
                game("drop_item", true, ALL, required("offset", ValueType.REL_POS), required("item", ValueType.OBJECT), anchor()),
                game("spawn_entity", true, ALL, required("entity", ValueType.IDENTIFIER), required("offset", ValueType.REL_POS),
                        optional("count", ValueType.INTEGER).withRange(1, 16), anchor()),
                game("damage_entities", true, ALL, required("area", ValueType.AREA), required("amount", ValueType.NUMBER).withMin(0),
                        optional("entity", ValueType.STRING), anchor()),
                game("apply_effect", true, ALL, required("area", ValueType.AREA), required("effect", ValueType.IDENTIFIER),
                        required("duration_ticks", ValueType.INTEGER).withRange(1, 72000), optional("amplifier", ValueType.INTEGER).withRange(0, 9),
                        optional("entity", ValueType.STRING), anchor()),
                game("controlled_explosion", true, ALL, required("offset", ValueType.REL_POS),
                        required("power", ValueType.NUMBER).withRange(0.5, 4.0), optional("breaks_blocks", ValueType.BOOLEAN), anchor()),
                cosmetic("spawn_particles", required("particle", ValueType.IDENTIFIER), optional("offset", ValueType.LIST),
                        optional("spread", ValueType.LIST), optional("speed", ValueType.NUMBER).withMin(0),
                        required("count", ValueType.INTEGER).withRange(1, 64), optional("color", ValueType.STRING),
                        optional("scale", ValueType.NUMBER).withMin(0)),
                cosmetic("play_sound", required("sound", ValueType.IDENTIFIER), optional("volume", ValueType.NUMBER).withRange(0, 4),
                        optional("pitch", ValueType.NUMBER).withRange(0.5, 2), optional("offset", ValueType.LIST)),
                cosmetic("play_animation", required("event", ValueType.STRING)));
    }

    /** A registry containing only the built-in baseline. */
    public static VocabularyRegistry registry() {
        return VocabularyRegistry.of(descriptors());
    }
}
