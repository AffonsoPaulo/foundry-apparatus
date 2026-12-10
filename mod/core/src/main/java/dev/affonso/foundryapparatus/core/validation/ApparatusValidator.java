package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.BreakRules;
import dev.affonso.foundryapparatus.core.model.InteractionRules;
import dev.affonso.foundryapparatus.core.model.ProcessingRules;
import dev.affonso.foundryapparatus.core.model.XpFluidSpec;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition.UpgradeConfig;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockKind;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemKind;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.HatchDirection;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.HatchSpec;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.UpgradeModifierSpec;
import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.AssemblyToolRequirement;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemOperationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RotationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import dev.affonso.foundryapparatus.core.model.AutomationSpec;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.StructurePattern;
import dev.affonso.foundryapparatus.core.model.ComponentSpec;
import dev.affonso.foundryapparatus.core.model.DefinitionHeader;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.LogicDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import dev.affonso.foundryapparatus.core.model.VisualDefinition;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Parses and structurally validates startup definitions: machines ({@code machines/}), auxiliary blocks
 * ({@code blocks/}) and auxiliary items ({@code items/}). A model is returned only when the file produced no
 * error; warnings and infos do not reject it.
 */
public final class ApparatusValidator {

    /** Range of an item machine's {@code max_state_bytes}: the mod's hard cap keeps every item small enough to send to clients. */
    public static final int MIN_ITEM_STATE_BYTES = 4096;
    public static final int MAX_ITEM_STATE_BYTES = 1 << 20;


    private final ValidationContext ctx;
    private final DefinitionReader reader;
    private final IdentityValidator identity;

    public ApparatusValidator(ValidationContext ctx) {
        this.ctx = ctx;
        this.reader = new DefinitionReader(ctx);
        this.identity = new IdentityValidator(ctx.out());
    }

    /** Result of a startup definition: the model plus its identity facts for cross-definition checks. */
    public record Parsed<T>(T definition, IdentityValidator.IdentityEntry identity) {
    }

    // ------------------------------------------------------------------------------------------ machines

    public Optional<Parsed<ApparatusDefinition>> machine(JsonObject root, String relativePath) {
        int mark = ctx.out().size();
        ObjectReader r = ctx.reader(root);
        if (!reader.checkSchemaVersion(r)) {
            return Optional.empty();
        }
        Optional<DefinitionReader.HeaderParts> parts = reader.header(r);
        r.allow("previous_ids", "display_name", "tooltip", "rarity", "name_color", "carrier", "storages", "on_break", "variables", "gui", "logic",
                "logic_refs", "visual", "upgrades", "processing", "tier", "interaction", "inspection", "recipe_viewer");
        List<IdentityValidator.PreviousId> previous = List.of();
        if (parts.isPresent()) {
            identity.checkDeclaration(parts.get().id(), root, relativePath);
            previous = identity.checkPreviousIds(parts.get().id(), root);
        }
        List<Identifier> previousIds = reader.previousIds(r);
        Optional<String> displayName = r.nonEmptyString("display_name", true);
        java.util.Map<String, BreakRules.Rule> storageRules = new java.util.LinkedHashMap<>();
        List<StorageSlotSpec> storages = storages(r, storageRules);
        List<VariableDefinition> variables = reader.variables(r);
        Optional<CarrierDefinition> carrier = r.object("carrier", true).flatMap(c -> carrier(r.child(c)));
        BreakRules onBreak = onBreak(r, storageRules);
        if (carrier.isPresent() && carrier.get() instanceof ItemCarrier && (r.has("on_break") || !storageRules.isEmpty())) {
            r.domain("on_break", "'on_break'", "item machines are never broken as blocks: 'on_break' has no effect on them");
        }
        if (carrier.isPresent() && carrier.get() instanceof CarrierDefinition.MultiblockCarrier m
                && m.mode() == CarrierDefinition.FormationMode.CONTROLLERLESS && explicitKeep(r, storageRules)) {
            r.domain("on_break", "'keep'", "a controllerless multiblock has no machine item to keep contents in: when its "
                    + "structure is fully taken apart, items and experience drop and fluids and energy are lost; use 'drop' or 'discard'");
        }

        Optional<Identifier> guiRef = Optional.empty();
        Optional<GuiLayoutDefinition> inlineGui = Optional.empty();
        Optional<JsonValue> gui = r.raw("gui");
        if (gui.isPresent()) {
            if (gui.get() instanceof JsonString s) {
                guiRef = r.parseIdentifier(s.value(), s.span());
            } else if (gui.get() instanceof JsonObject o) {
                ObjectReader gr = r.child(o);
                inlineGui = reader.guiLayout(gr, Optional.empty());
                gr.finish();
            } else {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, gui.get().span(),
                        Map.of("field", "gui", "expected", "GUI id string or inline layout object"));
            }
        }
        Optional<LogicDefinition> logic = Optional.empty();
        Optional<JsonObject> logicObject = r.object("logic", false);
        if (logicObject.isPresent()) {
            ObjectReader lr = r.child(logicObject.get());
            logic = reader.logicBody(lr, Optional.empty());
            lr.finish();
            ctx.gate().use(FeatureGate.Construct.LOGIC, r.spanOf("logic")).ifPresent(ctx.out()::add);
        }
        List<Identifier> logicRefs = r.identifiers("logic_refs", false);
        if (!logicRefs.isEmpty()) {
            ctx.gate().use(FeatureGate.Construct.LOGIC, r.spanOf("logic_refs")).ifPresent(ctx.out()::add);
        }
        VisualDefinition visual = reader.visual(r);
        visualVariables(visual, variables);
        if (visual.formedProperties() != VisualDefinition.FormedProperties.NONE && carrier.isPresent()
                && !(carrier.get() instanceof CarrierDefinition.MultiblockCarrier mbc && mbc.mode() == CarrierDefinition.FormationMode.CONTROLLER)
                && r.raw("visual").orElse(null) instanceof JsonObject vo && vo.members().containsKey("formed_properties")) {
            r.domain("visual", "'formed_properties'", "only a multiblock controller (and the pack blocks of a structure) can look "
                    + "formed: this machine never forms");
        }
        if (visual.effects().namesStructureStates() && carrier.isPresent()
                && !(carrier.get() instanceof CarrierDefinition.MultiblockCarrier mbc && mbc.mode() == CarrierDefinition.FormationMode.CONTROLLER)) {
            r.domain("visual", "'formed'/'unformed'", "only a multiblock controller's structure forms: effects in these states never play here");
        }
        dev.affonso.foundryapparatus.core.model.ItemPresentation presentation = reader.presentation(r);
        UpgradeConfig upgrades = upgrades(r);
        Optional<JsonObject> tierObject = r.object("tier", false);
        if (tierObject.isPresent()) {
            ObjectReader t = r.child(tierObject.get()).allow("next");
            upgrades = upgrades.withTierNext(t.identifier("next", true));
            t.finish();
            if (carrier.isPresent() && !(carrier.get() instanceof CarrierDefinition.SingleBlockCarrier)) {
                r.domain("tier", "'tier'", "tier upgrades turn single-block machines into another tier: multiblocks and item machines have no tiers");
            }
        }
        ProcessingRules processing = processing(r);
        InteractionRules interaction = interaction(r, carrier);
        dev.affonso.foundryapparatus.core.model.InspectionRules inspection = inspection(r, storages, variables);
        dev.affonso.foundryapparatus.core.model.ViewerLayoutRules viewerLayout = recipeViewer(r);
        if (carrier.isPresent() && carrier.get() instanceof ItemCarrier) {
            // an item shows its base look while idle and gives off no light: these state fields would do nothing
            if (visual.states().containsKey("idle")) {
                r.domain("visual", "'states.idle'", "an item machine shows its base look while idle: give the look to 'visual' itself");
            }
            if (visual.states().values().stream().anyMatch(s -> s.lightLevel().isPresent())) {
                r.domain("visual", "'light_level'", "an item gives off no light: 'light_level' has no effect on an item machine");
            }
            // an item tells the client only its operational state: progress, variables and events never reach it
            if (visual.animatedParts().stream().flatMap(p -> p.animations().stream())
                    .anyMatch(a -> a.drive().type() != dev.affonso.foundryapparatus.core.model.AnimatedPartSpec.DriveType.STATE)) {
                r.domain("visual", "'animated_parts' drive", "parts of an item machine follow its state only: use a 'state' drive");
            }
            if (visual.skeletal().isPresent()) {
                r.domain("visual", "'skeletal'", "a GeckoLib model is drawn on a placed block: an item machine never shows it");
            }
        }
        if (r.has("inspection") && carrier.isPresent() && carrier.get() instanceof ItemCarrier) {
            r.domain("inspection", "'inspection'", "an item machine is never placed, so Jade never shows it: 'inspection' has no effect");
        }
        if (r.raw("inspection").filter(v -> v instanceof JsonObject o && o.members().containsKey("shared_walls")).isPresent() && carrier.isPresent()
                && !(carrier.get() instanceof CarrierDefinition.MultiblockCarrier mb && mb.wallSharing())) {
            r.domain("inspection", "'shared_walls'", "only a multiblock with 'wall_sharing' has shared walls: 'shared_walls' has no effect");
        }
        if (carrier.isPresent() && !processing.redstone().equals(ProcessingRules.RedstoneControl.DEFAULT)
                && (carrier.get() instanceof ItemCarrier || carrier.get() instanceof CarrierDefinition.MultiblockCarrier mb
                        && mb.mode() == CarrierDefinition.FormationMode.CONTROLLERLESS)) {
            r.domain("processing", "'redstone'", "item machines and controllerless multiblocks receive no redstone signal: 'redstone' has no effect");
        }
        if (carrier.isPresent() && (carrier.get() instanceof ItemCarrier || carrier.get() instanceof CarrierDefinition.MultiblockCarrier mb
                && mb.mode() == CarrierDefinition.FormationMode.CONTROLLERLESS)) {
            boolean item = carrier.get() instanceof ItemCarrier;
            for (StorageSlotSpec spec : storages) {
                // an item machine's energy storage with auto_eject charges the holder's other items (a portable charger)
                boolean charges = item && spec.automation().autoEject() && spec.resourceType().equals(ResourceTypeDescriptor.ENERGY)
                        && spec.direction() != StorageSlotSpec.Direction.IN && !spec.automation().autoPull();
                if (!charges && (spec.automation().autoEject() || spec.automation().autoPull())) {
                    r.domain("storages", "'" + spec.id() + "'", item
                            ? "on an item machine only an energy storage that can give energy out takes 'auto_eject' (it charges the holder's other items); 'auto_pull' has no effect"
                            : "controllerless multiblocks have no faces to eject or pull through: 'auto_eject' and 'auto_pull' have no effect");
                }
            }
        }
        if (carrier.isPresent() && !visual.effects().isEmpty() && (carrier.get() instanceof ItemCarrier
                || carrier.get() instanceof CarrierDefinition.MultiblockCarrier mb && mb.mode() == CarrierDefinition.FormationMode.CONTROLLERLESS)) {
            r.domain("visual", "'particles'/'sounds'", "item machines and controllerless multiblocks have no block of their own:"
                    + " their particles and sounds do not play");
        }
        if (carrier.isPresent() && carrier.get() instanceof ItemCarrier item
                && (!storages.isEmpty() || !variables.isEmpty()) && item.declaredMaxStackSize() > 1) {
            carrier = Optional.of(new ItemCarrier(item.operationModes(), 1, item.declaredMaxStackSize(), item.barBinding(), item.openScreen(),
                    item.maxStateBytes(), item.toggle()));
        }
        // 'active_while' and the item 'toggle' name a boolean variable of this machine
        java.util.function.BiConsumer<String, String> booleanVariable = (where, name) -> {
            boolean ok = variables.stream().anyMatch(v -> v.name().equals(name) && v instanceof dev.affonso.foundryapparatus.core.model.VariableDefinition.BooleanVariable);
            if (!ok) {
                r.domain(where, "'" + name + "'", "the name of a boolean variable of this machine");
            }
        };
        for (StorageSlotSpec spec : storages) {
            spec.automation().activeWhile().ifPresent(v -> booleanVariable.accept("storages", v));
        }
        if (carrier.isPresent() && carrier.get() instanceof ItemCarrier item && item.toggle().isPresent()) {
            CarrierDefinition.ItemToggle toggle = item.toggle().get();
            booleanVariable.accept("carrier", toggle.variable());
            String screenTrigger = item.openScreen().name().toLowerCase(Locale.ROOT);
            if (toggle.trigger().equals(screenTrigger)) {
                r.domain("carrier", "'" + toggle.trigger() + "'", "a toggle trigger other than the one that opens the screen ('open_screen': "
                        + screenTrigger + ")");
            }
        }
        Optional<DefinitionHeader> header = parts.map(p -> reader.finishHeader(p, r));
        if (header.isEmpty()) {
            r.finish();
        }
        if (ctx.out().hasErrorsSince(mark) || header.isEmpty() || displayName.isEmpty() || carrier.isEmpty()) {
            return Optional.empty();
        }
        String digest = StartupDigest.machine(header.get().id(), previousIds, displayName.get(), carrier.get(), storages,
                onBreak, visual, presentation);
        ApparatusDefinition definition = new ApparatusDefinition(header.get(), previousIds, displayName.get(), carrier.get(),
                storages, onBreak, variables, guiRef, inlineGui, logic, logicRefs, visual, upgrades, processing, presentation, interaction, inspection, viewerLayout, digest);
        return Optional.of(new Parsed<>(definition, new IdentityValidator.IdentityEntry(header.get().id(), previous)));
    }

    /**
     * {@code inspection}: what Jade shows for this machine. A profile name ({@code full}, the default, {@code compact},
     * {@code minimal}, {@code hidden}) or an object: {@code state}, {@code reason}, {@code progress} (booleans),
     * {@code storages} and {@code variables} (true for the default, false for none, or a list of ids in display order) and
     * {@code lines} (at most 4: {@code text}, or {@code translate} with the variables of {@code with}).
     */
    private dev.affonso.foundryapparatus.core.model.InspectionRules inspection(ObjectReader r, List<StorageSlotSpec> storages,
            List<VariableDefinition> variables) {
        Optional<JsonValue> raw = r.raw("inspection");
        if (raw.isEmpty()) {
            return dev.affonso.foundryapparatus.core.model.InspectionRules.FULL;
        }
        if (raw.get() instanceof JsonValue.JsonString s) {
            return switch (s.value()) {
                case "full" -> dev.affonso.foundryapparatus.core.model.InspectionRules.FULL;
                case "compact" -> dev.affonso.foundryapparatus.core.model.InspectionRules.COMPACT;
                case "minimal" -> dev.affonso.foundryapparatus.core.model.InspectionRules.MINIMAL;
                case "hidden" -> dev.affonso.foundryapparatus.core.model.InspectionRules.HIDDEN;
                default -> {
                    r.domain("inspection", "'" + s.value() + "'", "the inspection profiles are 'full', 'compact', 'minimal' and 'hidden'");
                    yield dev.affonso.foundryapparatus.core.model.InspectionRules.FULL;
                }
            };
        }
        Optional<JsonObject> object = r.object("inspection", false);
        if (object.isEmpty()) {
            return dev.affonso.foundryapparatus.core.model.InspectionRules.FULL;
        }
        ObjectReader in = r.child(object.get()).allow("state", "reason", "progress", "storages", "variables", "lines", "shared_walls");
        java.util.Set<String> storageIds = new java.util.HashSet<>();
        storages.forEach(s -> storageIds.add(s.id()));
        java.util.Set<String> variableNames = new java.util.HashSet<>();
        variables.forEach(v -> variableNames.add(v.name()));
        Optional<List<String>> shownStorages = selection(in, "storages", storageIds, "storage");
        Optional<List<String>> shownVariables = selection(in, "variables", variableNames, "variable");
        List<dev.affonso.foundryapparatus.core.model.InspectionRules.Line> lines = new ArrayList<>();
        List<ObjectReader> rawLines = in.objects("lines", false);
        if (rawLines.size() > dev.affonso.foundryapparatus.core.model.InspectionRules.MAX_LINES) {
            in.domain("lines", rawLines.size() + " lines", "at most " + dev.affonso.foundryapparatus.core.model.InspectionRules.MAX_LINES
                    + " extra lines fit in the inspection box");
        }
        for (ObjectReader line : rawLines.subList(0, Math.min(rawLines.size(), dev.affonso.foundryapparatus.core.model.InspectionRules.MAX_LINES))) {
            line.allow("text", "translate", "with");
            Optional<String> text = line.nonEmptyString("text", false);
            Optional<String> translate = line.nonEmptyString("translate", false);
            if (text.isPresent() == translate.isPresent()) {
                line.domain(text.isPresent() ? "translate" : "text", "a line", "a line has either 'text' or 'translate', not both and not neither");
                line.finish();
                continue;
            }
            for (String key : List.of("text", "translate")) {
                Optional<String> value = key.equals("text") ? text : translate;
                if (value.isPresent() && value.get().length() > dev.affonso.foundryapparatus.core.model.InspectionRules.MAX_LINE_TEXT) {
                    line.domain(key, value.get().length() + " characters", "at most "
                            + dev.affonso.foundryapparatus.core.model.InspectionRules.MAX_LINE_TEXT + " characters");
                }
            }
            List<String> with = line.strings("with", false);
            if (text.isPresent() && !with.isEmpty()) {
                line.domain("with", "'with'", "only a 'translate' line takes variables");
            }
            if (with.size() > dev.affonso.foundryapparatus.core.model.InspectionRules.MAX_LINE_ARGS) {
                line.domain("with", with.size() + " variables", "at most " + dev.affonso.foundryapparatus.core.model.InspectionRules.MAX_LINE_ARGS);
            }
            for (String name : with) {
                if (!variableNames.contains(name)) {
                    line.domain("with", "'" + name + "'", "not a variable of this machine");
                }
            }
            line.finish();
            lines.add(new dev.affonso.foundryapparatus.core.model.InspectionRules.Line(text, translate,
                    with.stream().filter(variableNames::contains).limit(dev.affonso.foundryapparatus.core.model.InspectionRules.MAX_LINE_ARGS).toList()));
        }
        var rules = new dev.affonso.foundryapparatus.core.model.InspectionRules(in.bool("state", true), in.bool("reason", true),
                in.bool("progress", true), shownStorages, shownVariables, lines, in.bool("shared_walls", true));
        in.finish();
        return rules;
    }

    /**
     * How JEI and EMI lay out this machine's recipes ({@code recipe_viewer}, spec 004 T047): {@code input_columns},
     * {@code output_columns}, {@code flow} ({@code horizontal} or {@code vertical}), {@code arrow} ({@code "none"}, a sprite
     * id, or {@code {sprite, width, height}}), {@code background} ({@code {texture, width, height}}), the spots
     * {@code inputs_at}, {@code outputs_at}, {@code arrow_at} and {@code text_at} ({@code {x, y}}), {@code as_text}
     * (resource types drawn as text lines) and {@code min_width}. Absent: the default layout.
     */
    private dev.affonso.foundryapparatus.core.model.ViewerLayoutRules recipeViewer(ObjectReader r) {
        var d = dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.DEFAULT;
        Optional<JsonObject> object = r.object("recipe_viewer", false);
        if (object.isEmpty()) {
            return d;
        }
        int max = dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.MAX_POSITION;
        ObjectReader v = r.child(object.get()).allow("input_columns", "output_columns", "flow", "arrow", "background", "inputs_at",
                "outputs_at", "arrow_at", "text_at", "as_text", "min_width");
        int inputColumns = v.integer("input_columns", 1, dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.MAX_COLUMNS, d.inputColumns());
        int outputColumns = v.integer("output_columns", 1, dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.MAX_COLUMNS, d.outputColumns());
        var flow = v.enumValue("flow", false, List.of("horizontal", "vertical"))
                .map(f -> f.equals("vertical") ? dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Flow.VERTICAL
                        : dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Flow.HORIZONTAL)
                .orElse(d.flow());
        var arrow = d.arrow();
        Optional<JsonValue> rawArrow = v.raw("arrow");
        if (rawArrow.isPresent() && rawArrow.get() instanceof JsonValue.JsonString s) {
            if (s.value().equals("none")) {
                arrow = dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Arrow.NONE;
            } else {
                Optional<Identifier> sprite = v.parseIdentifier(s.value(), v.spanOf("arrow"));
                if (sprite.isPresent()) {
                    arrow = new dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Arrow(true, sprite.get(), 24, 16);
                }
            }
        } else if (rawArrow.isPresent()) {
            Optional<JsonObject> arrowObject = v.object("arrow", false);
            if (arrowObject.isPresent()) {
                ObjectReader a = v.child(arrowObject.get()).allow("sprite", "width", "height");
                Identifier sprite = a.identifier("sprite", true).orElse(d.arrow().sprite());
                arrow = new dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Arrow(true, sprite, a.integer("width", 1, 64, 24),
                        a.integer("height", 1, 64, 16));
                a.finish();
            }
        }
        Optional<dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Background> background = v.object("background", false).flatMap(o -> {
            ObjectReader b = v.child(o).allow("texture", "width", "height");
            Optional<Identifier> texture = b.identifier("texture", true);
            OptionalLong width = b.integer("width", true, 1, max);
            OptionalLong height = b.integer("height", true, 1, max);
            b.finish();
            return texture.isPresent() && width.isPresent() && height.isPresent()
                    ? Optional.of(new dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Background(texture.get(), (int) width.getAsLong(),
                            (int) height.getAsLong()))
                    : Optional.empty();
        });
        List<Identifier> asText = v.identifiers("as_text", false);
        for (Identifier type : asText) {
            if (!type.equals(dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.ITEM)
                    && !type.equals(dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.FLUID)) {
                v.domain("as_text", "'" + type + "'", "only items (foundry_apparatus:item) and fluids (foundry_apparatus:fluid) are ever "
                        + "drawn as slots; every other type is already a text line, so listing it has no effect");
            }
        }
        if (asText.size() > dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.MAX_AS_TEXT) {
            v.domain("as_text", asText.size() + " types", "at most " + dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.MAX_AS_TEXT);
        }
        if (!arrow.shown() && v.has("arrow_at")) {
            v.domain("arrow_at", "'arrow_at'", "the arrow is hidden ('arrow': \"none\"), so 'arrow_at' has no effect");
        }
        var rules = new dev.affonso.foundryapparatus.core.model.ViewerLayoutRules(inputColumns, outputColumns, flow, arrow, background,
                point(v, "inputs_at"), point(v, "outputs_at"), point(v, "arrow_at"), point(v, "text_at"),
                java.util.Set.copyOf(asText.subList(0, Math.min(asText.size(), dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.MAX_AS_TEXT))),
                v.integer("min_width", 0, max, d.minWidth()));
        v.finish();
        return rules;
    }

    private static Optional<dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Point> point(ObjectReader v, String field) {
        return v.object(field, false).flatMap(o -> {
            int max = dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.MAX_POSITION;
            ObjectReader p = v.child(o).allow("x", "y");
            OptionalLong x = p.integer("x", true, 0, max);
            OptionalLong y = p.integer("y", true, 0, max);
            p.finish();
            return x.isPresent() && y.isPresent()
                    ? Optional.of(new dev.affonso.foundryapparatus.core.model.ViewerLayoutRules.Point((int) x.getAsLong(), (int) y.getAsLong()))
                    : Optional.empty();
        });
    }

    /** {@code true} (or absent): the default; {@code false}: none; a list: those ids, in order, each one checked. */
    private static Optional<List<String>> selection(ObjectReader in, String field, java.util.Set<String> known, String what) {
        Optional<JsonValue> value = in.raw(field);
        if (value.isEmpty() || value.get() instanceof JsonValue.JsonBoolean b && b.value()) {
            return Optional.empty();
        }
        if (value.get() instanceof JsonValue.JsonBoolean) {
            return Optional.of(List.of());
        }
        List<String> kept = new ArrayList<>();
        List<String> listed = in.strings(field, false);
        if (listed.size() > 8) {
            in.domain(field, listed.size() + " " + what + "s", "Jade shows at most 8 " + what + "s");
        }
        for (String id : listed) {
            if (!known.contains(id)) {
                in.domain(field, "'" + id + "'", "not a " + what + " of this machine");
            } else if (!kept.contains(id)) {
                kept.add(id);
            }
        }
        return Optional.of(kept);
    }

    /**
     * {@code interaction}: how the screen opens ({@code open_screen}, blocks only), from how far ({@code max_distance}) and
     * who may open it ({@code requires}: {@code item} or {@code tag}, {@code owner_only}, {@code permission_level}, and the
     * {@code message} shown when refused). Item machines use their carrier's {@code open_screen} and are always in reach.
     */
    private InteractionRules interaction(ObjectReader r, Optional<CarrierDefinition> carrier) {
        Optional<JsonObject> raw = r.object("interaction", false);
        if (raw.isEmpty()) {
            return InteractionRules.DEFAULT;
        }
        if (carrier.isPresent() && carrier.get() instanceof ItemCarrier) {
            r.domain("interaction", "'interaction'", "an item machine opens with its carrier's 'open_screen' and is always in its "
                    + "holder's reach: 'interaction' has no effect");
        }
        boolean structure = carrier.isPresent() && carrier.get() instanceof CarrierDefinition.MultiblockCarrier mb
                && mb.mode() == CarrierDefinition.FormationMode.CONTROLLERLESS;
        ObjectReader i = r.child(raw.get()).allow("open_screen", "max_distance", "requires");
        InteractionRules d = InteractionRules.DEFAULT;
        CarrierDefinition.ScreenOpening opening = i.enumValue("open_screen", false, List.of("use", "sneak_use", "never"))
                .map(v -> CarrierDefinition.ScreenOpening.valueOf(v.toUpperCase(Locale.ROOT))).orElse(d.openScreen());
        if (structure && i.has("open_screen")) {
            i.domain("open_screen", "'open_screen'", "a controllerless multiblock opens from the cells marked \"interact\": "
                    + "'open_screen' has no effect");
        }
        double distance = i.number("max_distance", false, 1, 64).orElse(d.maxDistance());
        Optional<Identifier> item = Optional.empty();
        Optional<Identifier> tag = Optional.empty();
        boolean owner = false;
        int level = 0;
        Optional<String> message = Optional.empty();
        Optional<JsonObject> req = i.object("requires", false);
        if (req.isPresent()) {
            ObjectReader q = i.child(req.get()).allow("item", "tag", "owner_only", "permission_level", "message");
            item = q.identifier("item", false);
            tag = q.identifier("tag", false);
            if (item.isPresent() && tag.isPresent()) {
                q.domain("tag", "'tag'", "name the held item by 'item' or by 'tag', not both");
            }
            owner = q.bool("owner_only", false);
            level = q.integer("permission_level", 0, 4, 0);
            message = q.nonEmptyString("message", false);
            q.finish();
        }
        if (opening == CarrierDefinition.ScreenOpening.SNEAK_USE && (item.isPresent() || tag.isPresent())) {
            i.domain("open_screen", "'sneak_use'", "sneaking with an item in hand uses the item, not the block: a machine that "
                    + "requires a held item opens with \"use\"");
        }
        i.finish();
        return new InteractionRules(opening, distance, item, tag, owner, level, message);
    }

    /**
     * {@code processing}: {@code output_full} ({@code pause} default, {@code void}), {@code interrupted} ({@code pause}
     * default, {@code reset}, {@code decay}) and {@code decay_per_tick} (only with {@code decay}).
     */
    private ProcessingRules processing(ObjectReader r) {
        Optional<JsonObject> raw = r.object("processing", false);
        if (raw.isEmpty()) {
            return ProcessingRules.DEFAULT;
        }
        ObjectReader p = r.child(raw.get());
        p.allow("output_full", "interrupted", "decay_per_tick", "redstone");
        ProcessingRules.OutputFull outputFull = p.enumValue("output_full", false, List.of("pause", "void"))
                .map(v -> ProcessingRules.OutputFull.valueOf(v.toUpperCase(java.util.Locale.ROOT))).orElse(ProcessingRules.OutputFull.PAUSE);
        ProcessingRules.Interrupted interrupted = p.enumValue("interrupted", false, List.of("pause", "reset", "decay"))
                .map(v -> ProcessingRules.Interrupted.valueOf(v.toUpperCase(java.util.Locale.ROOT))).orElse(ProcessingRules.Interrupted.PAUSE);
        int decay = p.integer("decay_per_tick", 1, 1_000_000, 1);
        if (p.has("decay_per_tick") && interrupted != ProcessingRules.Interrupted.DECAY) {
            p.domain("decay_per_tick", lexeme(p.raw("decay_per_tick")), "progress only decays with 'interrupted': 'decay'");
        }
        ProcessingRules.RedstoneControl redstone = ProcessingRules.RedstoneControl.DEFAULT;
        Optional<JsonObject> rawRedstone = p.object("redstone", false);
        if (rawRedstone.isPresent()) {
            ObjectReader rs = p.child(rawRedstone.get());
            rs.allow("default", "modes", "player_editable");
            List<String> names = List.of("ignore", "high", "low");
            Optional<String> defaultName = rs.enumValue("default", false, names);
            List<ProcessingRules.RedstoneMode> modes = new ArrayList<>();
            for (String m : rs.strings("modes", false)) {
                if (!names.contains(m)) {
                    rs.domain("modes", "'" + m + "'", "the redstone modes are 'ignore', 'high' and 'low'");
                } else if (!modes.contains(ProcessingRules.RedstoneMode.valueOf(m.toUpperCase(java.util.Locale.ROOT)))) {
                    modes.add(ProcessingRules.RedstoneMode.valueOf(m.toUpperCase(java.util.Locale.ROOT)));
                }
            }
            if (modes.isEmpty()) {
                modes.addAll(ProcessingRules.RedstoneControl.DEFAULT.modes());
            }
            ProcessingRules.RedstoneMode defaultMode = defaultName.map(n -> ProcessingRules.RedstoneMode.valueOf(n.toUpperCase(java.util.Locale.ROOT)))
                    .orElse(modes.get(0));
            if (!modes.contains(defaultMode)) {
                rs.domain("default", "'" + defaultName.orElse("") + "'", "the default redstone mode must be one of 'modes'");
                defaultMode = modes.get(0);
            }
            boolean editable = rs.bool("player_editable", true);
            if (rs.has("player_editable") && editable && modes.size() == 1) {
                rs.domain("player_editable", "true", "with a single redstone mode there is nothing for players to choose");
            }
            rs.finish();
            redstone = new ProcessingRules.RedstoneControl(defaultMode, modes, editable);
        }
        p.finish();
        return new ProcessingRules(outputFull, interrupted, decay, redstone);
    }

    /** Upper bounds for item storages (generous, defensive against pathological definitions). */
    static final long MAX_ITEM_SLOTS = 1024;
    static final long MAX_SLOT_LIMIT = 1_000_000_000L;

    private static String lexeme(Optional<dev.affonso.foundryapparatus.core.json.JsonValue> value) {
        return value.map(v -> v instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber n ? n.lexeme() : "a value").orElse("");
    }

    /**
     * {@code on_break}: a preset for every type ({@code "keep"}, {@code "drop"}, {@code "discard"}) or one rule per type
     * ({@code items}, {@code fluids}, {@code energy}, {@code xp}). Fluids and energy cannot be dropped.
     */
    private BreakRules onBreak(ObjectReader r, Map<String, BreakRules.Rule> storageRules) {
        List<String> rules = List.of("drop", "keep", "discard");
        Optional<JsonValue> raw = r.raw("on_break");
        BreakRules base = BreakRules.DEFAULT;
        if (raw.isPresent() && raw.get() instanceof JsonString) {
            base = r.enumValue("on_break", false, rules).flatMap(BreakRules.Rule::parse).map(BreakRules::preset).orElse(BreakRules.DEFAULT);
        } else if (raw.isPresent() && raw.get() instanceof JsonObject o) {
            ObjectReader br = r.child(o);
            br.allow(BreakRules.TYPES.toArray(String[]::new));
            Map<String, BreakRules.Rule> byType = new java.util.LinkedHashMap<>(BreakRules.DEFAULT.byType());
            for (String type : BreakRules.TYPES) {
                Optional<BreakRules.Rule> rule = br.enumValue(type, false, rules).flatMap(BreakRules.Rule::parse);
                if (rule.isPresent() && rule.get() == BreakRules.Rule.DROP && !BreakRules.DROPPABLE.contains(type)) {
                    br.domain(type, "'drop'", type + " cannot be dropped on the ground: use 'keep' or 'discard'");
                } else {
                    rule.ifPresent(v -> byType.put(type, v));
                }
            }
            br.finish();
            base = new BreakRules(byType, Map.of());
        } else if (raw.isPresent()) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, raw.get().span(),
                    Map.of("field", "on_break", "expected", "'keep', 'drop', 'discard' or an object with one rule per resource type"));
        }
        return new BreakRules(base.byType(), storageRules);
    }

    /** Whether the author wrote {@code keep} somewhere: as the preset, for a resource type or for a storage. */
    private static boolean explicitKeep(ObjectReader r, Map<String, BreakRules.Rule> storageRules) {
        if (storageRules.containsValue(BreakRules.Rule.KEEP)) {
            return true;
        }
        Optional<JsonValue> raw = r.raw("on_break");
        if (raw.isPresent() && raw.get() instanceof JsonString str) {
            return "keep".equals(str.value());
        }
        return raw.isPresent() && raw.get() instanceof JsonObject o && o.members().values().stream()
                .anyMatch(m -> m.value() instanceof JsonString str && "keep".equals(str.value()));
    }

    /** {@code {face: mode}} relative to the machine front; unknown faces and modes are reported and skipped. */
    private static Map<RelativeFace, SideMode> sideMap(ObjectReader r, String field) {
        Map<RelativeFace, SideMode> sides = new EnumMap<>(RelativeFace.class);
        r.object(field, false).ifPresent(o -> {
            for (JsonObject.Member m : o.members().values()) {
                Optional<RelativeFace> face = enumOf(RelativeFace.class, m.name());
                if (face.isEmpty()) {
                    r.out().report(DiagnosticCodes.FA_SCH_011, m.keySpan(), Map.of("field", m.name(), "didYouMean",
                            FuzzyIdMatcher.formatCandidates(r.fuzzy().suggest(m.name(), List.of("front", "back", "left", "right", "top", "bottom")))
                                    .map(c -> " (did you mean " + c + "?)").orElse("")));
                    continue;
                }
                Optional<SideMode> mode = m.value() instanceof JsonString str ? enumOf(SideMode.class, str.value()) : Optional.empty();
                if (mode.isEmpty()) {
                    r.out().report(DiagnosticCodes.FA_SCH_004, m.value().span(), Map.of("field", m.name(),
                            "value", m.value() instanceof JsonString str ? "'" + str.value() + "'" : m.value().typeName(),
                            "constraint", "one of in, out, both, none"));
                    continue;
                }
                sides.put(face.get(), mode.get());
            }
        });
        return sides;
    }

    /**
     * A storage's {@code automation}: {@code exposed}, {@code manual}, {@code max_input_per_tick},
     * {@code max_output_per_tick}, {@code default_sides} and {@code side_modes}. Options that could never have an effect on
     * this storage are reported.
     */
    private static AutomationSpec automation(ObjectReader s, StorageSlotSpec.Direction direction, boolean pipeable, boolean xp,
            boolean addon) {
        Optional<JsonObject> raw = s.object("automation", false);
        if (raw.isEmpty()) {
            return AutomationSpec.DEFAULT;
        }
        ObjectReader a = s.child(raw.get());
        a.allow("exposed", "manual", "max_input_per_tick", "max_output_per_tick", "default_sides", "side_modes", "auto_eject",
                "auto_pull", "auto_interval", "active_while");
        boolean exposed = a.bool("exposed", pipeable);
        Optional<String> activeWhile = a.string("active_while", false); // checked against the machine's variables later
        boolean manual = a.bool("manual", true);
        OptionalLong maxIn = a.integer("max_input_per_tick", false, 1, Long.MAX_VALUE);
        OptionalLong maxOut = a.integer("max_output_per_tick", false, 1, Long.MAX_VALUE);
        Map<RelativeFace, SideMode> sides = sideMap(a, "default_sides");
        boolean autoEject = a.bool("auto_eject", false);
        boolean autoPull = a.bool("auto_pull", false);
        int autoInterval = a.integer("auto_interval", 1, 1200, AutomationSpec.DEFAULT_AUTO_INTERVAL);
        java.util.EnumSet<SideMode> modes = java.util.EnumSet.noneOf(SideMode.class);
        for (String name : a.strings("side_modes", false)) {
            Optional<SideMode> mode = enumOf(SideMode.class, name);
            if (mode.isEmpty()) {
                a.domain("side_modes", "'" + name + "'", "one of in, out, both, none");
            } else {
                modes.add(mode.get());
            }
        }
        if (exposed && !pipeable) {
            a.domain("exposed", "true", "redstone storages can't be exposed to automation");
            exposed = false;
        }
        if (!exposed) {
            for (String field : List.of("max_input_per_tick", "max_output_per_tick", "default_sides", "side_modes", "auto_eject",
                    "auto_pull", "auto_interval")) {
                if (a.has(field)) {
                    a.domain(field, lexeme(a.raw(field)), "an internal storage (\"exposed\": false) never meets automation: '" + field + "' has no effect");
                }
            }
        }
        if (maxIn.isPresent() && direction == StorageSlotSpec.Direction.OUT) {
            a.domain("max_input_per_tick", lexeme(a.raw("max_input_per_tick")), "an output storage takes nothing in from automation");
        }
        if (maxOut.isPresent() && direction == StorageSlotSpec.Direction.IN) {
            a.domain("max_output_per_tick", lexeme(a.raw("max_output_per_tick")), "an input storage gives nothing out to automation");
        }
        if (addon) {
            for (String field : List.of("auto_eject", "auto_pull")) {
                if (a.has(field)) {
                    a.domain(field, lexeme(a.raw(field)), "addon resource types (such as chemicals) are never moved by automatic eject or pull: '"
                            + field + "' has no effect");
                }
            }
        }
        if (xp) {
            for (String field : List.of("auto_eject", "auto_pull")) {
                if (a.has(field)) {
                    a.domain(field, lexeme(a.raw(field)), "experience is never moved by automatic eject or pull: '" + field + "' has no effect");
                }
            }
        }
        if (a.has("auto_eject") && direction == StorageSlotSpec.Direction.IN) {
            a.domain("auto_eject", lexeme(a.raw("auto_eject")), "an input storage gives nothing out: 'auto_eject' has no effect");
        }
        if (a.has("auto_pull") && direction == StorageSlotSpec.Direction.OUT) {
            a.domain("auto_pull", lexeme(a.raw("auto_pull")), "an output storage takes nothing in: 'auto_pull' has no effect");
        }
        if (!modes.isEmpty()) {
            for (Map.Entry<RelativeFace, SideMode> e : sides.entrySet()) {
                if (!modes.contains(e.getValue())) {
                    a.domain("default_sides", "'" + e.getValue().name().toLowerCase(Locale.ROOT) + "'",
                            "a mode listed in 'side_modes' (the " + e.getKey().name().toLowerCase(Locale.ROOT) + " default is not)");
                }
            }
        }
        a.finish();
        if (activeWhile.isPresent() && !autoEject && !autoPull) {
            a.domain("active_while", "'" + activeWhile.get() + "'", "a storage with 'auto_eject' or 'auto_pull': it switches those on and off");
        }
        return new AutomationSpec(exposed, manual, maxIn, maxOut, sides, modes, autoEject, autoPull, autoInterval, activeWhile);
    }

    private List<StorageSlotSpec> storages(ObjectReader r, Map<String, BreakRules.Rule> storageRules) {
        List<StorageSlotSpec> result = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Map<String, ObjectReader> links = new java.util.LinkedHashMap<>();
        for (ObjectReader s : r.objects("storages", false)) {
            s.allow("id", "resource_type", "capacity", "slots", "slot_limit", "direction", "filter", "accept", "on_break", "fluid", "automation",
                    "experience", "grid", "source");
            Optional<String> id = s.localName("id", true);
            Optional<Identifier> type = s.vocabularyType("resource_type", true);
            boolean items = type.filter(ResourceTypeDescriptor.ITEM::equals).isPresent();
            OptionalLong capacity = OptionalLong.empty();
            OptionalLong slots = OptionalLong.empty();
            OptionalLong slotLimit = OptionalLong.empty();
            if (items) {
                slots = s.integer("slots", true, 1, MAX_ITEM_SLOTS);
                slotLimit = s.integer("slot_limit", false, 1, MAX_SLOT_LIMIT);
                if (s.has("capacity")) {
                    s.domain("capacity", lexeme(s.raw("capacity")),
                            "item storages declare 'slots' (and optionally 'slot_limit') instead of 'capacity'");
                }
            } else if (type.isPresent()) {
                capacity = s.integer("capacity", true, 1, Long.MAX_VALUE);
                for (String field : List.of("slots", "slot_limit")) {
                    if (s.has(field)) {
                        s.domain(field, lexeme(s.raw(field)), "only item storages have '" + field + "'");
                    }
                }
            }
            StorageSlotSpec.Direction direction = s.enumValue("direction", false, List.of("in", "out", "both"))
                    .map(d -> StorageSlotSpec.Direction.valueOf(d.toUpperCase(Locale.ROOT))).orElse(StorageSlotSpec.Direction.BOTH);
            Optional<String> accept = s.enumValue("accept", false, List.of("recipe_inputs", "any"));
            if (accept.isPresent() && !items) {
                s.domain("accept", "'" + accept.get() + "'", "only item storages have 'accept'");
            } else if (accept.isPresent() && direction != StorageSlotSpec.Direction.IN) {
                s.domain("accept", "'" + accept.get() + "'", "'accept' applies to input storages only (\"direction\": \"in\")");
            }
            Optional<BreakRules.Rule> breakRule = s.enumValue("on_break", false, List.of("drop", "keep", "discard"))
                    .flatMap(BreakRules.Rule::parse);
            if (breakRule.isPresent() && breakRule.get() == BreakRules.Rule.DROP && type.isPresent()
                    && type.flatMap(BreakRules::typeKey).filter(BreakRules.DROPPABLE::contains).isEmpty()) {
                s.domain("on_break", "'drop'", "only item and experience storages can be dropped on the ground: use 'keep' or 'discard'");
                breakRule = Optional.empty();
            }
            Optional<String> experience = s.localName("experience", false);
            if (experience.isPresent() && (!items || direction == StorageSlotSpec.Direction.IN)) {
                s.domain("experience", "'" + experience.get() + "'", "an item storage that gives items out (\"direction\": \"out\" or \"both\")");
                experience = Optional.empty();
            }
            if (experience.isPresent() && id.isPresent()) {
                links.put(id.get(), s);
            }
            int gridWidth = grid(s, items, slots);
            XpFluidSpec xpFluid = xpFluid(s, type.filter(ResourceTypeDescriptor.XP::equals).isPresent());
            // every type but redstone can meet automation: addon types (Mekanism chemicals...) through their connector
            boolean pipeable = type.filter(t -> !t.equals(ResourceTypeDescriptor.REDSTONE)).isPresent();
            boolean addonType = type.filter(t -> ResourceTypeDescriptor.baseTypes().stream().noneMatch(b -> b.id().equals(t))).isPresent();
            AutomationSpec automation = automation(s, direction, pipeable || type.isEmpty(), type.filter(ResourceTypeDescriptor.XP::equals).isPresent(),
                    addonType);
            List<StorageSlotSpec.ResourceRef> filter = new ArrayList<>();
            for (ObjectReader f : s.objects("filter", false)) {
                f.allow("id", "tag");
                reader.resourceRef(f).ifPresent(filter::add);
                f.finish();
            }
            s.finish();
            if (id.isPresent() && id.get().equals("upgrades")) {
                s.domain("id", "'upgrades'", "a storage id other than 'upgrades', which names the machine's upgrade slots");
                continue;
            }
            if (id.isPresent() && !ids.add(id.get())) {
                s.domain("id", "'" + id.get() + "'", "a storage id unique within the machine");
                continue;
            }
            if (id.isPresent()) {
                breakRule.ifPresent(rule -> storageRules.put(id.get(), rule));
            }
            if (id.isPresent() && items && slots.isPresent()) {
                result.add(StorageSlotSpec.items(id.get(), (int) slots.getAsLong(), slotLimit, direction, filter,
                        accept.filter("any"::equals).isPresent(), s.object().span()).withAutomation(automation).withExperience(experience)
                        .withGridWidth(gridWidth));
            } else if (id.isPresent() && type.isPresent() && capacity.isPresent()) {
                result.add(StorageSlotSpec.of(id.get(), type.get(), capacity.getAsLong(), direction, filter, s.object().span())
                        .withXpFluid(xpFluid).withAutomation(automation).withSourceRadius(sourceRadius(s, type.get())));
            }
        }
        // An output's experience must come from an experience storage of the same machine.
        Map<String, Identifier> types = new java.util.HashMap<>();
        result.forEach(spec -> types.put(spec.id(), spec.resourceType()));
        List<StorageSlotSpec> checked = new ArrayList<>();
        for (StorageSlotSpec spec : result) {
            Optional<String> target = spec.experience();
            if (target.isPresent() && !ResourceTypeDescriptor.XP.equals(types.get(target.get()))) {
                links.get(spec.id()).domain("experience", "'" + target.get() + "'", types.containsKey(target.get())
                        ? "an experience storage ('" + target.get() + "' holds another resource)" : "the id of an experience storage of this machine");
                checked.add(spec.withExperience(Optional.empty()));
            } else {
                checked.add(spec);
            }
        }
        return checked;
    }

    /**
     * An Ars Source storage's {@code source} ({@code {"radius": 0..16}}): how far it looks for jars and relays, 0 for
     * only the blocks touching the machine. Only Source storages take it.
     */
    private java.util.OptionalInt sourceRadius(ObjectReader s, Identifier type) {
        Optional<JsonObject> raw = s.object("source", false);
        if (raw.isEmpty()) {
            return java.util.OptionalInt.empty();
        }
        if (!type.equals(Identifier.of("foundry_apparatus", "source"))) {
            s.domain("source", "'source'", "a foundry_apparatus:source storage (it sets how far the machine looks for Ars jars)");
            return java.util.OptionalInt.empty();
        }
        ObjectReader o = s.child(raw.get());
        o.allow("radius");
        OptionalLong radius = o.integer("radius", false, 0, 16);
        o.finish();
        return radius.isPresent() ? java.util.OptionalInt.of((int) radius.getAsLong()) : java.util.OptionalInt.empty();
    }

    /**
     * An item storage's {@code grid} ({@code {"width", "height"}}) for shaped recipes: width × height must equal its
     * {@code slots}. Returns the width, or 0 without a (valid) grid.
     */
    private int grid(ObjectReader s, boolean items, OptionalLong slots) {
        Optional<JsonObject> raw = s.object("grid", false);
        if (raw.isEmpty()) {
            return 0;
        }
        if (!items) {
            s.domain("grid", "{...}", "only item storages have a 'grid'");
            return 0;
        }
        ObjectReader g = s.child(raw.get()).allow("width", "height");
        OptionalLong width = g.integer("width", true, 1, 16);
        OptionalLong height = g.integer("height", true, 1, 16);
        g.finish();
        if (width.isEmpty() || height.isEmpty() || slots.isEmpty()) {
            return 0;
        }
        if (width.getAsLong() * height.getAsLong() != slots.getAsLong()) {
            s.domain("grid", width.getAsLong() + "×" + height.getAsLong(), "width × height equal to 'slots' (" + slots.getAsLong() + ")");
            return 0;
        }
        return (int) width.getAsLong();
    }

    /**
     * An experience storage's {@code fluid}: {@code "auto"} (the default: fluids tagged {@code c:experience} at 20 mB per
     * point), {@code "none"} (hidden from pipes), or an object with {@code output}, {@code accept}, {@code mb_per_point} and
     * {@code rates}.
     */
    private XpFluidSpec xpFluid(ObjectReader s, boolean xp) {
        Optional<JsonValue> raw = s.raw("fluid");
        if (raw.isEmpty()) {
            return XpFluidSpec.AUTO;
        }
        if (!xp) {
            s.domain("fluid", lexeme(raw), "only experience storages have 'fluid'");
            return XpFluidSpec.AUTO;
        }
        if (raw.get() instanceof JsonString) {
            return s.enumValue("fluid", false, List.of("auto", "none")).filter("none"::equals)
                    .map(n -> XpFluidSpec.NONE).orElse(XpFluidSpec.AUTO);
        }
        Optional<JsonObject> object = s.object("fluid", false);
        if (object.isEmpty()) {
            return XpFluidSpec.AUTO;
        }
        ObjectReader f = s.child(object.get());
        f.allow("output", "accept", "mb_per_point", "rates");
        Optional<Identifier> output = f.identifier("output", false);
        List<StorageSlotSpec.ResourceRef> accept = new ArrayList<>();
        for (ObjectReader a : f.objects("accept", false)) {
            a.allow("id", "tag");
            reader.resourceRef(a).ifPresent(accept::add);
            a.finish();
        }
        if (!f.has("accept")) {
            accept.addAll(XpFluidSpec.AUTO.accept());
        }
        int rate = f.integer("mb_per_point", 1, XpFluidSpec.MAX_RATE, XpFluidSpec.STANDARD_RATE);
        Map<Identifier, Integer> rates = new LinkedHashMap<>();
        for (ObjectReader r : f.objects("rates", false)) {
            r.allow("id", "mb_per_point");
            Optional<Identifier> fluid = r.identifier("id", true);
            OptionalLong value = r.integer("mb_per_point", true, 1, XpFluidSpec.MAX_RATE);
            if (fluid.isPresent() && value.isPresent() && rates.putIfAbsent(fluid.get(), (int) value.getAsLong()) != null) {
                r.domain("id", "'" + fluid.get() + "'", "each fluid listed once in 'rates'");
            }
            r.finish();
        }
        f.finish();
        return new XpFluidSpec(true, output, accept, rate, rates);
    }

    private UpgradeConfig upgrades(ObjectReader parent) {
        Optional<JsonObject> o = parent.object("upgrades", false);
        if (o.isEmpty()) {
            return UpgradeConfig.NONE;
        }
        ObjectReader r = parent.child(o.get()).allow("slots", "max_parallelism", "overclock", "accepts", "max_per_upgrade", "upgrade_limits", "limits");
        int slots = r.integer("slots", 0, (int) MAX_ITEM_SLOTS, 0);
        List<StorageSlotSpec.ResourceRef> accepts = new ArrayList<>();
        Optional<JsonArray> acceptList = r.array("accepts", false);
        if (acceptList.isPresent()) {
            for (JsonValue value : acceptList.get().elements()) {
                if (!(value instanceof JsonString text)) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_002, value.span(), Map.of("field", "accepts", "expected", "an item id or #tag"));
                    continue;
                }
                boolean tag = text.value().startsWith("#");
                r.parseIdentifier(tag ? text.value().substring(1) : text.value(), value.span())
                        .ifPresent(id -> accepts.add(new StorageSlotSpec.ResourceRef(id, tag, value.span())));
            }
        }
        if (slots == 0) {
            for (String field : List.of("accepts", "max_per_upgrade", "upgrade_limits", "limits")) {
                if (r.has(field)) {
                    r.domain(field, "'" + field + "'", "a machine without upgrade slots takes no upgrade: '" + field + "' has no effect");
                }
            }
        }
        OptionalLong perUpgrade = r.integer("max_per_upgrade", false, 1, MAX_SLOT_LIMIT);
        Map<Identifier, Integer> limits = new java.util.TreeMap<>();
        Optional<JsonObject> limitObject = r.object("upgrade_limits", false);
        if (limitObject.isPresent()) {
            ObjectReader l = r.child(limitObject.get());
            for (String key : limitObject.get().members().keySet()) {
                l.allow(key);
                Optional<Identifier> id = l.parseIdentifier(key, l.spanOf(key));
                OptionalLong n = l.integer(key, true, 0, MAX_SLOT_LIMIT);
                if (id.isPresent() && n.isPresent()) {
                    limits.put(id.get(), (int) n.getAsLong());
                }
            }
            l.finish();
        }
        UpgradeConfig.EffectLimits effectLimits = effectLimits(r);
        int parallelism = r.integer("max_parallelism", 1, MAX_PARALLELISM, 1);
        Optional<String> preset = Optional.empty();
        OptionalDouble speed = OptionalDouble.empty();
        OptionalDouble cost = OptionalDouble.empty();
        OptionalInt tiers = OptionalInt.empty();
        Optional<JsonObject> overclock = r.object("overclock", false);
        if (overclock.isPresent()) {
            ObjectReader oc = r.child(overclock.get()).allow("preset", "speed_per_tier", "cost_per_tier", "max_tiers");
            preset = oc.enumValue("preset", false, List.of("standard", "perfect"));
            speed = bounded(oc, "speed_per_tier", 1.0, false, 16.0, "greater than 1 and at most 16");
            cost = bounded(oc, "cost_per_tier", 1.0, true, 64.0, "between 1 and 64");
            boolean explicit = oc.has("speed_per_tier") || oc.has("cost_per_tier");
            if (oc.has("preset") && explicit) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, oc.spanOf("preset"), Map.of("field", "preset",
                        "expected", "nothing ('preset' cannot be combined with 'speed_per_tier' or 'cost_per_tier')"));
            } else if (!oc.has("preset") && oc.has("speed_per_tier") != oc.has("cost_per_tier")) {
                String missing = oc.has("speed_per_tier") ? "cost_per_tier" : "speed_per_tier";
                String other = oc.has("speed_per_tier") ? "speed_per_tier" : "cost_per_tier";
                ctx.out().report(DiagnosticCodes.FA_SCH_002, r.spanOf("overclock"), Map.of("field", missing,
                        "expected", "number (written together with '" + other + "')"));
            } else if (!oc.has("preset") && !explicit) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, r.spanOf("overclock"), Map.of("field", "preset",
                        "expected", "'standard' or 'perfect' (or write 'speed_per_tier' with 'cost_per_tier')"));
            }
            OptionalLong t = oc.integer("max_tiers", true, 0, MAX_OVERCLOCK_TIERS);
            tiers = t.isPresent() ? OptionalInt.of((int) t.getAsLong()) : OptionalInt.empty();
            oc.finish();
        }
        r.finish();
        return new UpgradeConfig(slots, parallelism, preset, speed, cost, tiers, accepts,
                perUpgrade.isPresent() ? OptionalInt.of((int) perUpgrade.getAsLong()) : OptionalInt.empty(), limits, Optional.empty(),
                effectLimits);
    }

    /**
     * Animations driven by a variable read a number variable of the machine: unknown names are {@code FA-REF-001} (pack
     * blocks and items have no variables), other types {@code FA-REF-002}.
     */
    private void visualVariables(VisualDefinition visual, List<VariableDefinition> variables) {
        List<String> names = variables.stream().map(VariableDefinition::name).toList();
        for (VisualDefinition.VariableUse use : visual.variableUses()) {
            Optional<VariableDefinition> v = variables.stream().filter(x -> x.name().equals(use.name())).findFirst();
            if (v.isEmpty()) {
                Map<String, Object> args = new java.util.HashMap<>(Map.of("kind", "variable", "value", use.name()));
                FuzzyIdMatcher.formatCandidates(ctx.fuzzy().suggest(use.name(), names)).ifPresent(c -> args.put("candidates", c));
                ctx.out().report(DiagnosticCodes.FA_REF_001, use.span(), args);
            } else if (!(v.get() instanceof VariableDefinition.NumberVariable)) {
                ctx.out().report(DiagnosticCodes.FA_REF_002, use.span(), Map.of("detail",
                        "the animation reads '" + use.name() + "', which is not a number", "expected", "a number variable"));
            }
        }
    }

    /** Most batches a machine runs at once, upgrades included (contract §6.1). */
    static final int MAX_PARALLELISM = 256;
    /** Most overclock tiers (contract §6.3). */
    static final int MAX_OVERCLOCK_TIERS = 8;

    /** {@code upgrades.limits}: caps of the combined upgrade effects (phase-gated {@code scaling}). */
    private UpgradeConfig.EffectLimits effectLimits(ObjectReader r) {
        Optional<JsonObject> o = r.object("limits", false);
        if (o.isEmpty()) {
            return UpgradeConfig.EffectLimits.DEFAULT;
        }
        ObjectReader l = r.child(o.get()).allow("max_speed", "min_efficiency", "max_bonus_chance", "max_capacity");
        UpgradeConfig.EffectLimits d = UpgradeConfig.EffectLimits.DEFAULT;
        double speed = bounded(l, "max_speed", 1.0, true, Double.MAX_VALUE, "at least 1").orElse(d.maxSpeed());
        double efficiency = bounded(l, "min_efficiency", 0.0, false, 1.0, "greater than 0 and at most 1").orElse(d.minEfficiency());
        double chance = bounded(l, "max_bonus_chance", 0.0, true, 100.0, "between 0 and 100").orElse(d.maxBonusChance());
        double capacity = bounded(l, "max_capacity", 1.0, true, Double.MAX_VALUE, "at least 1").orElse(d.maxCapacity());
        l.finish();
        return new UpgradeConfig.EffectLimits(speed, efficiency, chance, capacity);
    }

    /** An optional number in ({@code min}, {@code max}] or [{@code min}, {@code max}]; out of range is {@code FA-SCH-004}. */
    static OptionalDouble bounded(ObjectReader r, String name, double min, boolean minInclusive, double max, String constraint) {
        OptionalDouble v = r.number(name, false);
        if (v.isPresent()) {
            double x = v.getAsDouble();
            if ((minInclusive ? x < min : x <= min) || x > max || Double.isNaN(x)) {
                r.domain(name, lexeme(r.raw(name)), constraint);
                return OptionalDouble.empty();
            }
        }
        return v;
    }

    // ------------------------------------------------------------------------------------------ carriers

    private Optional<CarrierDefinition> carrier(ObjectReader r) {
        Optional<String> type = r.enumValue("type", true, List.of("single_block", "multiblock", "item"));
        if (type.isEmpty()) {
            r.finish();
            return Optional.empty();
        }
        int mark = ctx.out().size();
        CarrierDefinition result = switch (type.get()) {
            case "single_block" -> singleBlock(r);
            case "multiblock" -> multiblock(r);
            default -> item(r);
        };
        r.finish();
        return ctx.out().hasErrorsSince(mark) || result == null ? Optional.empty() : Optional.of(result);
    }

    private SingleBlockCarrier singleBlock(ObjectReader r) {
        r.allow("properties", "rotation", "default_sides", "allow_player_side_config", "placement_facing");
        BlockPhysicalProperties properties = reader.blockProperties(r, "properties");
        RotationMode rotation = rotation(r, "rotation").orElse(RotationMode.HORIZONTAL);
        Map<RelativeFace, SideMode> sides = sideMap(r, "default_sides");
        boolean playerConfig = r.bool("allow_player_side_config", true);
        CarrierDefinition.PlacementFacing facing = placementFacing(r);
        if (rotation == RotationMode.NONE && r.has("placement_facing")) {
            r.domain("placement_facing", "'placement_facing'", "a machine with \"rotation\": \"none\" never turns: 'placement_facing' has no effect");
        }
        return new SingleBlockCarrier(properties, rotation, sides, playerConfig, facing);
    }

    /** {@code placement_facing}: {@code player} (default), {@code away}, {@code clicked_face} or {@code fixed}. */
    private static CarrierDefinition.PlacementFacing placementFacing(ObjectReader r) {
        return r.enumValue("placement_facing", false, List.of("player", "away", "clicked_face", "fixed"))
                .map(v -> CarrierDefinition.PlacementFacing.valueOf(v.toUpperCase(Locale.ROOT))).orElse(CarrierDefinition.PlacementFacing.PLAYER);
    }

    private MultiblockCarrier multiblock(ObjectReader r) {
        r.allow("mode", "controller_properties", "pattern", "key", "allowed_rotations", "allow_mirror", "assembly_tool",
                "wall_sharing", "allow_player_side_config", "placement_facing", "controller_io", "preview");
        Optional<FormationMode> mode = r.enumValue("mode", true, List.of("controller", "controllerless"))
                .map(m -> FormationMode.valueOf(m.toUpperCase(Locale.ROOT)));
        Optional<BlockPhysicalProperties> controllerProperties = Optional.empty();
        if (r.has("controller_properties")) {
            controllerProperties = Optional.of(reader.blockProperties(r, "controller_properties"));
        } else if (mode.isPresent() && mode.get() == FormationMode.CONTROLLER) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, r.spanOf("controller_properties"),
                    Map.of("field", "controller_properties", "expected", "object (required in controller mode)"));
        }
        Map<Character, PatternKeyEntry> key = patternKey(r, mode);
        Optional<StructurePattern> pattern = pattern(r, key, mode);
        Set<RotationMode> rotations = EnumSet.noneOf(RotationMode.class);
        r.array("allowed_rotations", false).ifPresent(a -> {
            for (JsonValue v : a.elements()) {
                Optional<RotationMode> rm = v instanceof JsonString s ? enumOf(RotationMode.class, s.value()) : Optional.empty();
                if (rm.isEmpty()) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_004, v.span(), Map.of("field", "allowed_rotations",
                            "value", v instanceof JsonString s ? "'" + s.value() + "'" : v.typeName(),
                            "constraint", "one of none, horizontal, all_directions"));
                } else {
                    rotations.add(rm.get());
                }
            }
        });
        boolean mirror = r.bool("allow_mirror", false);
        Optional<AssemblyToolRequirement> tool = r.object("assembly_tool", false).flatMap(o -> {
            ObjectReader t = r.child(o).allow("item", "tag", "consume_durability", "damage_amount", "components", "strict");
            boolean hasItem = t.has("item");
            boolean hasTag = t.has("tag");
            if (hasItem == hasTag) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, t.spanOf(hasItem ? "tag" : "item"),
                        Map.of("field", "item", "expected", "exactly one of 'item' or 'tag'"));
            }
            Optional<Identifier> item = t.identifier("item", false);
            Optional<Identifier> tag = t.identifier("tag", false);
            boolean consume = t.bool("consume_durability", false);
            int damage = t.integer("damage_amount", 0, Integer.MAX_VALUE, 0);
            ComponentSpec components = reader.componentSpec(t, false);
            t.finish();
            return hasItem == hasTag ? Optional.empty() : Optional.of(new AssemblyToolRequirement(item, tag, components, consume, damage));
        });
        boolean wallSharing = r.bool("wall_sharing", false);
        if (wallSharing) {
            ctx.gate().use(FeatureGate.Construct.WALL_SHARING, r.spanOf("wall_sharing")).ifPresent(ctx.out()::add);
        }
        boolean playerConfig = r.bool("allow_player_side_config", true);
        if (wallSharing && mode.isPresent() && mode.get() == FormationMode.CONTROLLERLESS) {
            r.domain("wall_sharing", "'wall_sharing'", "a controller multiblock: a controllerless structure gets its contents back by "
                    + "matching the blocks it remembers, which shared blocks would make ambiguous");
            wallSharing = false;
        }
        if (mode.isPresent() && mode.get() == FormationMode.CONTROLLERLESS) {
            if (r.has("allow_player_side_config")) {
                r.domain("allow_player_side_config", "'allow_player_side_config'", "a controllerless multiblock has no block "
                        + "faces of its own: its storages reach pipes only through hatches, so it has no side configuration");
            }
            playerConfig = false;
        }
        CarrierDefinition.PlacementFacing facing = placementFacing(r);
        if (mode.isPresent() && mode.get() == FormationMode.CONTROLLERLESS && r.has("placement_facing")) {
            r.domain("placement_facing", "'placement_facing'", "a controllerless multiblock places no block of its own: 'placement_facing' has no effect");
        }
        if (mode.isEmpty() || pattern.isEmpty()) {
            return null;
        }
        Set<RotationMode> effective = rotations.isEmpty() ? EnumSet.of(RotationMode.HORIZONTAL) : rotations;
        Optional<Boolean> controllerIo = r.has("controller_io") ? Optional.of(r.bool("controller_io", false)) : Optional.empty();
        if (controllerIo.isPresent() && mode.get() == FormationMode.CONTROLLERLESS) {
            r.domain("controller_io", "'controller_io'", "a controllerless multiblock has no controller: connect pipes through hatches");
        }
        dev.affonso.foundryapparatus.core.model.PreviewSettings preview = r.object("preview", false).map(raw -> {
            ObjectReader pv = r.child(raw);
            pv.allow("yaw", "pitch", "spin_speed", "paused");
            var d = dev.affonso.foundryapparatus.core.model.PreviewSettings.DEFAULT;
            double yaw = pv.number("yaw", false).orElse(d.yaw());
            double pitch = pv.number("pitch", false).orElse(d.pitch());
            double speed = pv.number("spin_speed", false).orElse(d.spinSpeed());
            if (Math.abs(pitch) > dev.affonso.foundryapparatus.core.model.PreviewSettings.MAX_PITCH) {
                pv.domain("pitch", String.valueOf(pitch), "a tilt between -89 and 89 degrees");
                pitch = d.pitch();
            }
            if (speed < 0 || speed > dev.affonso.foundryapparatus.core.model.PreviewSettings.MAX_SPIN_SPEED) {
                pv.domain("spin_speed", String.valueOf(speed), "0 to 360 degrees per second");
                speed = d.spinSpeed();
            }
            boolean paused = pv.bool("paused", d.paused());
            pv.finish();
            return new dev.affonso.foundryapparatus.core.model.PreviewSettings(yaw, pitch, speed, paused);
        }).orElse(dev.affonso.foundryapparatus.core.model.PreviewSettings.DEFAULT);
        MultiblockCarrier built = new MultiblockCarrier(mode.get(), controllerProperties, pattern.get(), effective, mirror, tool, wallSharing,
                playerConfig, MultiblockCarrier.computeVariants(pattern.get(), effective, mirror), facing, controllerIo, preview);
        return built;
    }

    private Map<Character, PatternKeyEntry> patternKey(ObjectReader r, Optional<FormationMode> mode) {
        Map<Character, PatternKeyEntry> key = new LinkedHashMap<>();
        Optional<JsonObject> keyObject = r.object("key", true);
        if (keyObject.isEmpty()) {
            return key;
        }
        for (JsonObject.Member m : keyObject.get().members().values()) {
            if (m.name().length() != 1 || m.name().equals(" ")) {
                patternError(m.keySpan(), "key symbol '" + m.name() + "' must be a single non-space character");
                continue;
            }
            if (!(m.value() instanceof JsonObject entryObject)) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, m.value().span(), Map.of("field", m.name(), "expected", "object"));
                continue;
            }
            ObjectReader e = r.child(entryObject).allow("block", "tag", "properties", "controller", "interact", "overlay", "block_interaction");
            Optional<Identifier> block = e.identifier("block", false);
            Optional<Identifier> tag = e.identifier("tag", false);
            Map<String, String> properties = new java.util.TreeMap<>();
            e.object("properties", false).ifPresent(props -> {
                for (JsonObject.Member p : props.members().values()) {
                    if (p.value() instanceof JsonString value) {
                        properties.put(p.name(), value.value());
                    } else {
                        ctx.out().report(DiagnosticCodes.FA_SCH_002, p.value().span(), Map.of("field", p.name(), "expected", "string"));
                    }
                }
            });
            boolean controller = e.bool("controller", false);
            boolean interact = e.bool("interact", false);
            Optional<CarrierDefinition.Overlay> overlay = overlay(e);
            Optional<String> interaction = e.string("block_interaction", false);
            boolean kept = interaction.map("kept"::equals).orElse(false);
            if (interaction.isPresent() && !interaction.get().equals("kept") && !interaction.get().equals("blocked")) {
                e.domain("block_interaction", "'" + interaction.get() + "'", "one of blocked, kept");
            }
            e.finish();
            SourceSpan span = m.value().span();
            if (block.isPresent() && tag.isPresent()) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, span, Map.of("field", m.name(), "expected", "only one of 'block' or 'tag'"));
                continue;
            }
            if (controller && (block.isPresent() || tag.isPresent())) {
                patternError(span, "controller symbol '" + m.name() + "' cannot also match a block or tag");
                continue;
            }
            if (!controller && block.isEmpty() && tag.isEmpty()) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, span, Map.of("field", m.name(), "expected", "'block', 'tag' or \"controller\": true"));
                continue;
            }
            if (controller && mode.isPresent() && mode.get() == FormationMode.CONTROLLERLESS) {
                patternError(span, "controller symbol '" + m.name() + "' is not allowed in controllerless mode");
                continue;
            }
            if (interact && mode.isPresent() && mode.get() == FormationMode.CONTROLLER) {
                patternError(span, "'interact' on symbol '" + m.name() + "' is only allowed in controllerless mode "
                        + "(a controller multiblock opens its screen from the controller)");
                continue;
            }
            key.put(m.name().charAt(0), new PatternKeyEntry(block, tag, properties, controller, interact, span, overlay, kept));
        }
        return key;
    }

    /**
     * A key symbol's {@code overlay} (FR-049): a texture id for every face, or an object with {@code texture} (and the
     * {@code faces} it covers) or {@code model}, and {@code emissive}.
     */
    private Optional<CarrierDefinition.Overlay> overlay(ObjectReader e) {
        Optional<JsonValue> raw = e.raw("overlay");
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        if (raw.get() instanceof JsonString) {
            return e.identifier("overlay", false).map(t -> new CarrierDefinition.Overlay(Optional.of(t), Optional.empty(),
                    CarrierDefinition.Overlay.ALL_FACES, true));
        }
        Optional<JsonObject> object = e.object("overlay", false);
        if (object.isEmpty()) {
            return Optional.empty();
        }
        ObjectReader o = e.child(object.get()).allow("texture", "model", "faces", "emissive");
        Optional<Identifier> texture = o.identifier("texture", false);
        Optional<Identifier> model = o.identifier("model", false);
        List<String> faces = o.strings("faces", false);
        boolean emissive = o.bool("emissive", true);
        o.finish();
        if (texture.isPresent() == model.isPresent()) {
            o.domain("texture", "'overlay'", "give exactly one of 'texture' (drawn on the faces) or 'model' (drawn over the block)");
            return Optional.empty();
        }
        for (String face : faces) {
            if (!CarrierDefinition.Overlay.ALL_FACES.contains(face)) {
                o.domain("faces", "'" + face + "'", "faces are front, back, left, right, up and down, relative to the structure's front");
                return Optional.empty();
            }
        }
        if (model.isPresent() && !faces.isEmpty()) {
            o.domain("faces", "'faces'", "a model is drawn whole: 'faces' only applies to a 'texture'");
        }
        return Optional.of(new CarrierDefinition.Overlay(texture, model,
                faces.isEmpty() ? CarrierDefinition.Overlay.ALL_FACES : new java.util.LinkedHashSet<>(faces), emissive));
    }

    private Optional<StructurePattern> pattern(ObjectReader r, Map<Character, PatternKeyEntry> key, Optional<FormationMode> mode) {
        Optional<JsonObject> patternObject = r.object("pattern", true);
        if (patternObject.isEmpty()) {
            return Optional.empty();
        }
        ObjectReader p = r.child(patternObject.get()).allow("layers");
        Optional<JsonArray> layersArray = p.array("layers", true);
        p.finish();
        if (layersArray.isEmpty()) {
            return Optional.empty();
        }
        int mark = ctx.out().size();
        List<List<String>> layers = new ArrayList<>();
        int expectedRows = -1;
        int expectedLength = -1;
        for (JsonValue layerValue : layersArray.get().elements()) {
            if (!(layerValue instanceof JsonArray layerArray)) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, layerValue.span(), Map.of("field", "layers item", "expected", "array of strings"));
                continue;
            }
            List<String> rows = new ArrayList<>();
            if (expectedRows < 0) {
                expectedRows = layerArray.elements().size();
            } else if (layerArray.elements().size() != expectedRows) {
                patternError(layerArray.span(), "layer has " + layerArray.elements().size() + " rows, expected " + expectedRows);
            }
            for (JsonValue rowValue : layerArray.elements()) {
                if (!(rowValue instanceof JsonString row)) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_002, rowValue.span(), Map.of("field", "row", "expected", "string"));
                    continue;
                }
                String text = row.value();
                if (expectedLength < 0) {
                    expectedLength = text.length();
                } else if (text.length() != expectedLength) {
                    patternError(row.span(), "row has length " + text.length() + ", expected " + expectedLength);
                }
                for (int i = 0; i < text.length(); i++) {
                    char c = text.charAt(i);
                    if (c != ' ' && !key.containsKey(c) && !keyDeclares(r, c)) {
                        patternError(row.span(), "symbol '" + c + "' is not declared in key");
                        break;
                    }
                }
                rows.add(text);
            }
            layers.add(rows);
        }
        if (expectedRows == 0 || expectedLength == 0) {
            patternError(layersArray.get().span(), "the pattern is empty");
        }
        if (ctx.out().hasErrorsSince(mark)) {
            return Optional.empty();
        }
        StructurePattern pattern = new StructurePattern(layers, key);
        int axisLimit = ctx.limits().maxMultiblockAxisSize();
        long volume = (long) pattern.sizeX() * pattern.sizeY() * pattern.sizeZ();
        if (pattern.sizeX() > axisLimit || pattern.sizeY() > axisLimit || pattern.sizeZ() > axisLimit) {
            patternError(layersArray.get().span(), "size " + pattern.sizeX() + "x" + pattern.sizeY() + "x" + pattern.sizeZ()
                    + " exceeds the maximum of " + axisLimit + " per axis");
            return Optional.empty();
        }
        if (volume > ctx.limits().maxMultiblockVolume()) {
            patternError(layersArray.get().span(), "volume " + volume + " exceeds the maximum of " + ctx.limits().maxMultiblockVolume());
            return Optional.empty();
        }
        return Optional.of(pattern);
    }

    /** True when the raw key object declares the symbol even if its entry was invalid (avoids duplicate errors). */
    private static boolean keyDeclares(ObjectReader r, char c) {
        return r.object().get("key").filter(JsonObject.class::isInstance)
                .map(k -> ((JsonObject) k).has(String.valueOf(c))).orElse(false);
    }

    /** Number of pattern cells whose symbol opens the screen ({@code interact}) or is the controller. */
    public static int countSymbols(StructurePattern pattern, boolean interact) {
        int count = 0;
        for (List<String> layer : pattern.layers()) {
            for (String row : layer) {
                for (int i = 0; i < row.length(); i++) {
                    PatternKeyEntry e = pattern.key().get(row.charAt(i));
                    if (e != null && (interact ? e.interact() : e.controller())) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private void patternError(SourceSpan span, String detail) {
        ctx.out().report(DiagnosticCodes.FA_SCH_007, span, Map.of("detail", detail,
                "axisLimit", ctx.limits().maxMultiblockAxisSize(), "volumeLimit", ctx.limits().maxMultiblockVolume()));
    }

    private ItemCarrier item(ObjectReader r) {
        r.allow("operation_modes", "max_stack_size", "bar_binding", "open_screen", "max_state_bytes", "toggle");
        Set<ItemOperationMode> modes = EnumSet.noneOf(ItemOperationMode.class);
        Optional<JsonArray> array = r.array("operation_modes", true);
        array.ifPresent(a -> {
            for (JsonValue v : a.elements()) {
                Optional<ItemOperationMode> m = v instanceof JsonString s ? enumOf(ItemOperationMode.class, s.value()) : Optional.empty();
                if (m.isEmpty()) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_004, v.span(), Map.of("field", "operation_modes",
                            "value", v instanceof JsonString s ? "'" + s.value() + "'" : v.typeName(),
                            "constraint", "one of on_use, in_hand, in_inventory, curio_trinket"));
                } else {
                    modes.add(m.get());
                    if (m.get() == ItemOperationMode.CURIO_TRINKET) {
                        ctx.gate().use(FeatureGate.Construct.CURIO_TRINKET, v.span()).ifPresent(ctx.out()::add);
                    }
                }
            }
            if (a.elements().isEmpty()) {
                r.domain("operation_modes", "[]", "at least one operation mode");
            }
        });
        int stack = r.integer("max_stack_size", 1, 99, 1);
        Optional<String> bar = r.localName("bar_binding", false);
        CarrierDefinition.ScreenOpening opening = r.enumValue("open_screen", false, List.of("use", "sneak_use", "never"))
                .map(v -> CarrierDefinition.ScreenOpening.valueOf(v.toUpperCase(Locale.ROOT)))
                .orElse(ItemCarrier.defaultOpening(modes));
        java.util.OptionalLong maxState = r.integer("max_state_bytes", false, MIN_ITEM_STATE_BYTES, MAX_ITEM_STATE_BYTES);
        Optional<CarrierDefinition.ItemToggle> toggle = r.object("toggle", false).map(raw -> {
            ObjectReader t = r.child(raw);
            t.allow("variable", "trigger", "glint", "message");
            String variable = t.string("variable", true).orElse("");
            String trigger = t.enumValue("trigger", false, List.of("sneak_use", "use")).orElse("sneak_use");
            CarrierDefinition.ItemToggle out = new CarrierDefinition.ItemToggle(variable, trigger, t.bool("glint", true), t.bool("message", true));
            t.finish();
            return out;
        });
        return new ItemCarrier(modes, stack, stack, bar, opening,
                maxState.isPresent() ? java.util.OptionalInt.of((int) maxState.getAsLong()) : java.util.OptionalInt.empty(), toggle);
    }

    private Optional<RotationMode> rotation(ObjectReader r, String name) {
        return r.enumValue(name, false, List.of("none", "horizontal", "all_directions"))
                .map(v -> RotationMode.valueOf(v.toUpperCase(Locale.ROOT)));
    }

    private static <E extends Enum<E>> Optional<E> enumOf(Class<E> type, String jsonName) {
        for (E e : type.getEnumConstants()) {
            if (e.name().toLowerCase(Locale.ROOT).equals(jsonName)) {
                return Optional.of(e);
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------------------------------ creative tabs

    /**
     * {@code creative_tabs/<path>.json}: {@code display_name}, optional {@code icon} (an item id), {@code order} (default
     * 0) and {@code contents} (item ids, in the order shown; repeated ids are reported and shown once).
     */
    public Optional<dev.affonso.foundryapparatus.core.model.CreativeTabDefinition> creativeTab(JsonObject root, String relativePath) {
        int mark = ctx.out().size();
        ObjectReader r = ctx.reader(root);
        if (!reader.checkSchemaVersion(r)) {
            return Optional.empty();
        }
        Optional<DefinitionReader.HeaderParts> parts = reader.header(r);
        r.allow("display_name", "icon", "order", "contents");
        if (parts.isPresent()) {
            identity.checkDeclaration(parts.get().id(), root, relativePath);
        }
        Optional<String> displayName = r.nonEmptyString("display_name", true);
        Optional<dev.affonso.foundryapparatus.core.model.CreativeTabDefinition.Entry> icon = r.identifier("icon", false)
                .map(id -> new dev.affonso.foundryapparatus.core.model.CreativeTabDefinition.Entry(id, r.spanOf("icon")));
        int order = r.integer("order", -10_000, 10_000, 0);
        List<dev.affonso.foundryapparatus.core.model.CreativeTabDefinition.Entry> contents = new ArrayList<>();
        Set<Identifier> seen = new HashSet<>();
        boolean broken = ctx.out().hasErrorsSince(mark);
        Optional<JsonArray> array = r.array("contents", true);
        broken |= array.isEmpty() && r.has("contents");
        if (array.isPresent()) {
            List<JsonValue> values = array.get().elements();
            for (int i = 0; i < values.size(); i++) {
                SourceSpan span = values.get(i).span();
                if (!(values.get(i) instanceof JsonString text)) {
                    ctx.out().report(DiagnosticCodes.FA_SCH_002, span, Map.of("field", "contents/" + i, "expected", "an item id"));
                    continue;
                }
                Optional<Identifier> id = r.parseIdentifier(text.value(), span);
                if (id.isEmpty()) {
                    continue;
                }
                if (!seen.add(id.get())) {
                    r.domain("contents", "'" + id.get() + "'", "each id listed once");
                    continue;
                }
                if (contents.size() == dev.affonso.foundryapparatus.core.model.CreativeTabDefinition.MAX_CONTENTS) {
                    r.domain("contents", values.size() + " entries", "at most "
                            + dev.affonso.foundryapparatus.core.model.CreativeTabDefinition.MAX_CONTENTS + " entries in one tab");
                    break;
                }
                contents.add(new dev.affonso.foundryapparatus.core.model.CreativeTabDefinition.Entry(id.get(), span));
            }
        }
        int afterContents = ctx.out().size(); // a bad entry is left out; the tab stays
        Optional<DefinitionHeader> header = parts.map(p -> reader.finishHeader(p, r));
        if (header.isEmpty()) {
            r.finish();
        }
        if (broken || ctx.out().hasErrorsSince(afterContents) || header.isEmpty() || displayName.isEmpty() || array.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new dev.affonso.foundryapparatus.core.model.CreativeTabDefinition(header.get(), displayName.get(), icon, order,
                contents));
    }

    /**
     * The pack folder's optional root {@code pack.json}: name, author, the namespaces it speaks for and how content is
     * credited. A bad field is reported and left at its default; the identity is never dropped for it.
     */
    public dev.affonso.foundryapparatus.core.model.PackIdentity packIdentity(JsonObject root) {
        ObjectReader r = ctx.reader(root);
        if (!reader.checkSchemaVersion(r)) {
            return dev.affonso.foundryapparatus.core.model.PackIdentity.NONE;
        }
        r.allow("name", "author", "namespaces", "attribution");
        Optional<String> name = shortText(r, "name");
        Optional<String> author = shortText(r, "author");
        List<String> namespaces = new ArrayList<>();
        for (String ns : r.strings("namespaces", false)) {
            if (!Identifier.isValidNamespace(ns) || ns.equals("foundry_apparatus") || ns.equals("minecraft")) {
                r.domain("namespaces", "'" + ns + "'", "a namespace of your pack (lowercase letters, digits, _ . -; not minecraft or foundry_apparatus)");
            } else if (namespaces.contains(ns)) {
                r.domain("namespaces", "'" + ns + "'", "each namespace listed once");
            } else {
                namespaces.add(ns);
            }
        }
        boolean attribution = true;
        String format = dev.affonso.foundryapparatus.core.model.PackIdentity.DEFAULT_FORMAT;
        boolean tooltip = true;
        Optional<JsonValue> raw = r.raw("attribution");
        if (raw.isPresent() && raw.get() instanceof JsonBoolean flag) {
            attribution = flag.value();
        } else if (raw.isPresent() && raw.get() instanceof JsonObject object) {
            ObjectReader a = r.child(object);
            a.allow("enabled", "format", "tooltip");
            attribution = a.bool("enabled", true);
            Optional<String> written = shortText(a, "format");
            if (written.isPresent() && !written.get().contains("{pack}")) {
                a.domain("format", "'" + written.get() + "'", "text containing {pack}, where the pack's name goes");
            } else if (written.isPresent()) {
                format = written.get();
            }
            tooltip = a.bool("tooltip", true);
            a.finish();
        } else if (raw.isPresent()) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, r.spanOf("attribution"), Map.of("field", "attribution", "expected", "true, false or an object"));
        }
        if (!attribution && name.isEmpty()) {
            r.domain("attribution", "false", "a pack name: without one, content stays credited to Foundry Apparatus");
        }
        r.finish();
        return new dev.affonso.foundryapparatus.core.model.PackIdentity(name, author, namespaces, attribution, format, tooltip);
    }

    private static Optional<String> shortText(ObjectReader r, String field) {
        Optional<String> text = r.nonEmptyString(field, false);
        if (text.isPresent() && text.get().length() > dev.affonso.foundryapparatus.core.model.PackIdentity.MAX_TEXT) {
            r.domain(field, text.get().length() + " characters", "at most " + dev.affonso.foundryapparatus.core.model.PackIdentity.MAX_TEXT + " characters");
            return Optional.empty();
        }
        return text;
    }

    // ------------------------------------------------------------------------------------------ blocks and items

    public Optional<Parsed<AuxiliaryBlockDefinition>> block(JsonObject root, String relativePath) {
        int mark = ctx.out().size();
        ObjectReader r = ctx.reader(root);
        if (!reader.checkSchemaVersion(r)) {
            return Optional.empty();
        }
        Optional<DefinitionReader.HeaderParts> parts = reader.header(r);
        r.allow("previous_ids", "display_name", "tooltip", "rarity", "name_color", "kind", "properties", "hatch", "visual");
        List<IdentityValidator.PreviousId> previous = List.of();
        if (parts.isPresent()) {
            identity.checkDeclaration(parts.get().id(), root, relativePath);
            previous = identity.checkPreviousIds(parts.get().id(), root);
        }
        List<Identifier> previousIds = reader.previousIds(r);
        Optional<String> displayName = r.nonEmptyString("display_name", true);
        Optional<AuxiliaryBlockKind> kind = r.enumValue("kind", true, List.of("casing", "hatch"))
                .map(k -> AuxiliaryBlockKind.valueOf(k.toUpperCase(Locale.ROOT)));
        BlockPhysicalProperties properties = reader.blockProperties(r, "properties");
        Optional<HatchSpec> hatch = Optional.empty();
        if (kind.isPresent() && kind.get() == AuxiliaryBlockKind.HATCH) {
            hatch = r.object("hatch", true).flatMap(h -> hatch(r.child(h)));
        } else if (kind.isPresent() && r.has("hatch")) {
            ctx.out().report(DiagnosticCodes.FA_SCH_002, r.spanOf("hatch"),
                    Map.of("field", "hatch", "expected", "nothing ('hatch' is only allowed when kind is 'hatch')"));
        }
        VisualDefinition visual = reader.visual(r);
        if (!visual.effects().isEmpty()) {
            r.domain("visual", "'particles'/'sounds'", "only machines give off particles and sounds: they do not play here");
        }
        visualVariables(visual, List.of());
        dev.affonso.foundryapparatus.core.model.ItemPresentation presentation = reader.presentation(r);
        Optional<DefinitionHeader> header = parts.map(p -> reader.finishHeader(p, r));
        if (header.isEmpty()) {
            r.finish();
        }
        if (ctx.out().hasErrorsSince(mark) || header.isEmpty() || displayName.isEmpty() || kind.isEmpty()) {
            return Optional.empty();
        }
        AuxiliaryBlockDefinition def = new AuxiliaryBlockDefinition(header.get(), previousIds, displayName.get(), kind.get(),
                properties, hatch, visual, presentation);
        return Optional.of(new Parsed<>(def, new IdentityValidator.IdentityEntry(header.get().id(), previous)));
    }

    private Optional<HatchSpec> hatch(ObjectReader h) {
        h.allow("resource_type", "storage", "direction", "max_transfer_per_tick", "exclusive", "auto_eject", "auto_pull", "auto_interval");
        Optional<Identifier> type = h.vocabularyType("resource_type", true);
        Optional<String> storage = h.localName("storage", false);
        Optional<HatchDirection> direction = h.enumValue("direction", true, List.of("in", "out", "both"))
                .map(d -> HatchDirection.valueOf(d.toUpperCase(Locale.ROOT)));
        OptionalLong transfer = h.integer("max_transfer_per_tick", false, 1, Long.MAX_VALUE);
        boolean exclusive = h.bool("exclusive", false);
        boolean autoEject = h.bool("auto_eject", false);
        boolean autoPull = h.bool("auto_pull", false);
        int interval = (int) h.integer("auto_interval", false, 1, 1200).orElse(HatchSpec.DEFAULT_AUTO_INTERVAL);
        if (direction.isPresent() && autoEject && direction.get() == HatchDirection.IN) {
            h.domain("auto_eject", "true", "a hatch that lets resources out ('direction' 'out' or 'both'): an input hatch cannot eject");
        }
        if (direction.isPresent() && autoPull && direction.get() == HatchDirection.OUT) {
            h.domain("auto_pull", "true", "a hatch that lets resources in ('direction' 'in' or 'both'): an output hatch cannot pull");
        }
        if (type.isPresent() && (autoEject || autoPull) && !List.of("foundry_apparatus:item", "foundry_apparatus:fluid",
                "foundry_apparatus:energy").contains(type.get().toString())) {
            h.domain(autoEject ? "auto_eject" : "auto_pull", "true", "an item, fluid or energy hatch: experience and redstone are never moved automatically");
        }
        h.finish();
        if (type.isEmpty() || direction.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new HatchSpec(type.get(), storage, direction.get(), transfer, exclusive, autoEject, autoPull, interval,
                h.object().span()));
    }

    public Optional<Parsed<AuxiliaryItemDefinition>> item(JsonObject root, String relativePath) {
        int mark = ctx.out().size();
        ObjectReader r = ctx.reader(root);
        if (!reader.checkSchemaVersion(r)) {
            return Optional.empty();
        }
        Optional<DefinitionReader.HeaderParts> parts = reader.header(r);
        r.allow("previous_ids", "display_name", "tooltip", "rarity", "name_color", "kind", "max_stack_size", "max_durability", "upgrade", "visual",
                "tier_upgrade");
        List<IdentityValidator.PreviousId> previous = List.of();
        if (parts.isPresent()) {
            identity.checkDeclaration(parts.get().id(), root, relativePath);
            previous = identity.checkPreviousIds(parts.get().id(), root);
        }
        List<Identifier> previousIds = reader.previousIds(r);
        Optional<String> displayName = r.nonEmptyString("display_name", true);
        Optional<AuxiliaryItemKind> kind = r.enumValue("kind", true, List.of("assembly_tool", "upgrade", "tier_upgrade"))
                .map(k -> AuxiliaryItemKind.valueOf(k.toUpperCase(Locale.ROOT)));
        int stack = r.integer("max_stack_size", 1, 99, 64);
        int durability = r.integer("max_durability", 0, Integer.MAX_VALUE, 0);
        if (durability > 0 && stack > 1 && r.has("max_stack_size")) {
            r.domain("max_stack_size", stack, "1 when max_durability > 0");
        }
        if (durability > 0) {
            stack = 1;
        }
        Optional<UpgradeModifierSpec> upgrade = Optional.empty();
        Optional<JsonObject> upgradeObject = r.object("upgrade", false);
        if (upgradeObject.isPresent()) {
            if (kind.isPresent() && kind.get() != AuxiliaryItemKind.UPGRADE) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, r.spanOf("upgrade"),
                        Map.of("field", "upgrade", "expected", "nothing ('upgrade' is only allowed when kind is 'upgrade')"));
            } else {
                ObjectReader u = r.child(upgradeObject.get()).allow("speed", "efficiency", "bonus_chance", "capacity", "parallelism", "silence",
                        "variables");
                OptionalLong p = u.integer("parallelism", false, 0, MAX_PARALLELISM);
                Map<String, Double> upgradeVariables = new java.util.TreeMap<>();
                u.object("variables", false).ifPresent(vars -> {
                    ObjectReader vr = u.child(vars);
                    for (String name : vars.members().keySet()) {
                        vr.allow(name);
                        if (!name.matches("[a-z0-9_]+")) {
                            vr.domain(name, "'" + name + "'", "a machine variable name (a-z, 0-9, _)");
                            continue;
                        }
                        vr.number(name, true).ifPresent(v -> upgradeVariables.put(name, v));
                    }
                    if (vars.members().size() > 32) {
                        u.domain("variables", vars.members().size() + " variables", "at most 32");
                    }
                    vr.finish();
                });
                upgrade = Optional.of(new UpgradeModifierSpec(u.number("speed", false), u.number("efficiency", false),
                        bounded(u, "bonus_chance", 0.0, true, 100.0, "between 0 and 100"),
                        bounded(u, "capacity", 0.0, true, Double.MAX_VALUE, "at least 0 (0.5 adds half the base capacity)"),
                        p.isPresent() ? OptionalInt.of((int) p.getAsLong()) : OptionalInt.empty(),
                        bounded(u, "silence", 0.0, true, 1.0, "between 0 and 1 (0.25: four of them silence the machine)"),
                        upgradeVariables));
                u.finish();
            }
        }
        Optional<dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.TierUpgradeSpec> tierUpgrade = Optional.empty();
        Optional<JsonObject> tierObject = r.object("tier_upgrade", kind.isPresent() && kind.get() == AuxiliaryItemKind.TIER_UPGRADE);
        if (tierObject.isPresent()) {
            if (kind.isPresent() && kind.get() != AuxiliaryItemKind.TIER_UPGRADE) {
                ctx.out().report(DiagnosticCodes.FA_SCH_002, r.spanOf("tier_upgrade"),
                        Map.of("field", "tier_upgrade", "expected", "nothing ('tier_upgrade' is only allowed when kind is 'tier_upgrade')"));
            } else {
                ObjectReader t = r.child(tierObject.get()).allow("applies_to", "target", "consume", "require_sneak", "owner_only", "sound");
                List<Identifier> appliesTo = t.identifiers("applies_to", true);
                if (t.has("applies_to") && appliesTo.isEmpty()) {
                    t.domain("applies_to", "[]", "at least one machine");
                }
                tierUpgrade = Optional.of(new dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.TierUpgradeSpec(appliesTo,
                        t.identifier("target", false), t.bool("consume", true), t.bool("require_sneak", false), t.bool("owner_only", false),
                        t.identifier("sound", false), r.spanOf("tier_upgrade")));
                t.finish();
            }
        }
        VisualDefinition visual = reader.visual(r);
        if (!visual.effects().isEmpty()) {
            r.domain("visual", "'particles'/'sounds'", "only machines give off particles and sounds: they do not play here");
        }
        visualVariables(visual, List.of());
        dev.affonso.foundryapparatus.core.model.ItemPresentation presentation = reader.presentation(r);
        Optional<DefinitionHeader> header = parts.map(pp -> reader.finishHeader(pp, r));
        if (header.isEmpty()) {
            r.finish();
        }
        if (ctx.out().hasErrorsSince(mark) || header.isEmpty() || displayName.isEmpty() || kind.isEmpty()) {
            return Optional.empty();
        }
        AuxiliaryItemDefinition def = new AuxiliaryItemDefinition(header.get(), previousIds, displayName.get(), kind.get(),
                stack, durability, upgrade, visual, presentation, tierUpgrade);
        return Optional.of(new Parsed<>(def, new IdentityValidator.IdentityEntry(header.get().id(), previous)));
    }

    /** Pointer helper for tests and other validators. */
    static String pointer(SourceSpan parent, String child) {
        return JsonPointer.child(parent.fieldPath(), child);
    }
}
