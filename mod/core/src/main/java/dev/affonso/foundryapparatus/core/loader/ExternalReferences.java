package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.loader.KnownIdCatalog.Kind;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.ComponentSpec;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.StartupModels;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.AcquisitionCraftingRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Collects every external block/item/fluid id or tag referenced by definitions, with the element that depends on
 * it. Ids declared by the pack itself (machines, auxiliary blocks and items) are not external.
 */
public final class ExternalReferences {

    /** Namespaces always present in every game instance. */
    public static final Set<String> ALWAYS_PRESENT = Set.of("minecraft", "c", "neoforge", "fabric", "foundry_apparatus");

    /**
     * One external reference.
     *
     * @param elementKey element disabled when the reference is missing ({@code recipe:<id>}, {@code machine:<id>/...})
     */
    public record ExternalRef(Kind kind, Identifier id, SourceSpan span, String elementKey) {
    }

    private ExternalReferences() {
    }

    /** Ids declared by the pack (they are registered by Foundry Apparatus and are never external). */
    public static Set<Identifier> packIds(StartupModels models) {
        Set<Identifier> ids = new TreeSet<>();
        ids.addAll(models.machines().keySet());
        ids.addAll(models.blocks().keySet());
        ids.addAll(models.items().keySet());
        return ids;
    }

    /** Namespaces that must not be treated as optional mods. */
    public static Set<String> presentNamespaces(StartupModels models, Set<String> loadedMods) {
        Set<String> namespaces = new TreeSet<>(ALWAYS_PRESENT);
        namespaces.addAll(loadedMods);
        packIds(models).forEach(id -> namespaces.add(id.namespace()));
        return namespaces;
    }

    public static List<ExternalRef> collect(StartupModels models, Collection<RecipeDefinition> recipes) {
        Set<Identifier> packIds = packIds(models);
        List<ExternalRef> refs = new ArrayList<>();
        for (ApparatusDefinition machine : models.machines().values()) {
            for (StorageSlotSpec storage : machine.storages()) {
                for (ResourceRef f : storage.filter()) {
                    String elementKey = "machine:" + machine.id() + "/storage:" + storage.id();
                    kindFor(storage.resourceType(), f.tag()).ifPresent(k -> add(refs, packIds, k, f.id(), f.span(), elementKey));
                    addComponents(refs, f.components(), elementKey);
                }
            }
            var access = machine.interaction(); // a missing key item would lock the machine for everyone
            if (access.requiresItem()) {
                SourceSpan root = machine.header().source();
                String reqPtr = JsonPointer.child(JsonPointer.child(root.fieldPath(), "interaction"), "requires");
                access.requiredItem().ifPresent(i -> add(refs, packIds, Kind.ITEM, i, root.withFieldPath(JsonPointer.child(reqPtr, "item")),
                        "machine:" + machine.id() + "/interaction"));
                access.requiredTag().ifPresent(t -> add(refs, packIds, Kind.ITEM_TAG, t, root.withFieldPath(JsonPointer.child(reqPtr, "tag")),
                        "machine:" + machine.id() + "/interaction"));
            }
            if (machine.carrier() instanceof MultiblockCarrier mb) {
                for (PatternKeyEntry e : mb.pattern().key().values()) {
                    e.block().ifPresent(b -> add(refs, packIds, Kind.BLOCK, b, child(e.span(), "block"), "machine:" + machine.id() + "/structure"));
                    e.tag().ifPresent(t -> add(refs, packIds, Kind.BLOCK_TAG, t, child(e.span(), "tag"), "machine:" + machine.id() + "/structure"));
                }
                mb.assemblyTool().ifPresent(tool -> {
                    addComponents(refs, tool.components(), "machine:" + machine.id() + "/assembly_tool");
                    SourceSpan root = machine.header().source();
                    String toolPtr = JsonPointer.child(JsonPointer.child(root.fieldPath(), "carrier"), "assembly_tool");
                    tool.item().ifPresent(i -> add(refs, packIds, Kind.ITEM, i, root.withFieldPath(JsonPointer.child(toolPtr, "item")),
                            "machine:" + machine.id() + "/assembly_tool"));
                    tool.tag().ifPresent(t -> add(refs, packIds, Kind.ITEM_TAG, t, root.withFieldPath(JsonPointer.child(toolPtr, "tag")),
                            "machine:" + machine.id() + "/assembly_tool"));
                });
            }
        }
        for (var tab : models.creativeTabs().values()) { // a missing id is only left out of the tab when it is shown
            String key = "creative_tab:" + tab.id();
            tab.icon().ifPresent(i -> add(refs, packIds, Kind.ITEM, i.id(), i.span(), key));
            tab.contents().forEach(e -> add(refs, packIds, Kind.ITEM, e.id(), e.span(), key));
        }
        for (RecipeDefinition recipe : recipes) {
            String key = "recipe:" + recipe.header().id();
            switch (recipe) {
                case MachineRecipe mr -> {
                    for (ResourceEntry e : concat(mr.inputs(), mr.allOutputEntries())) {
                        e.resource().ifPresent(r -> {
                            kindFor(e.type(), r.tag()).ifPresent(k -> add(refs, packIds, k, r.id(), r.span(), key));
                            addComponents(refs, r.components(), key);
                        });
                        e.remainder().item().ifPresent(r -> {
                            add(refs, packIds, Kind.ITEM, r.id(), r.span(), key);
                            addComponents(refs, r.components(), key);
                        });
                    }
                }
                case AcquisitionCraftingRecipe cr -> {
                    cr.key().values().forEach(r -> {
                        add(refs, packIds, r.tag() ? Kind.ITEM_TAG : Kind.ITEM, r.id(), r.span(), key);
                        addComponents(refs, r.components(), key);
                    });
                    cr.ingredients().forEach(r -> {
                        add(refs, packIds, r.tag() ? Kind.ITEM_TAG : Kind.ITEM, r.id(), r.span(), key);
                        addComponents(refs, r.components(), key);
                    });
                    addComponents(refs, cr.resultComponents(), key);
                    SourceSpan root = cr.header().source();
                    add(refs, packIds, Kind.ITEM, cr.result(), root.withFieldPath(JsonPointer.child(JsonPointer.child(root.fieldPath(), "result"), "id")), key);
                }
                case RecipeDefinition.RecipeImport ri -> {
                    for (ResourceEntry e : ri.extraInputs()) {
                        e.resource().ifPresent(r -> {
                            kindFor(e.type(), r.tag()).ifPresent(k -> add(refs, packIds, k, r.id(), r.span(), key));
                            addComponents(refs, r.components(), key);
                        });
                    }
                }
            }
        }
        return refs;
    }

    /**
     * A declared component spec: a predicate (inputs, filters, ingredients, tools) or a patch (outputs, results,
     * explicit remainders), with the element it belongs to.
     */
    public record ComponentUse(ComponentSpec spec, boolean patch, String elementKey) {
    }

    /** Every non-empty component spec of the models and recipes, in deterministic order. */
    public static List<ComponentUse> componentUses(StartupModels models, Collection<RecipeDefinition> recipes) {
        List<ComponentUse> uses = new ArrayList<>();
        for (ApparatusDefinition machine : models.machines().values()) {
            for (StorageSlotSpec storage : machine.storages()) {
                for (ResourceRef f : storage.filter()) {
                    use(uses, f.components(), false, "machine:" + machine.id() + "/storage:" + storage.id());
                }
            }
            if (machine.carrier() instanceof MultiblockCarrier mb) {
                mb.assemblyTool().ifPresent(tool -> use(uses, tool.components(), false, "machine:" + machine.id() + "/assembly_tool"));
            }
        }
        for (RecipeDefinition recipe : recipes) {
            String key = "recipe:" + recipe.header().id();
            switch (recipe) {
                case MachineRecipe mr -> {
                    for (ResourceEntry e : mr.inputs()) {
                        e.resource().ifPresent(r -> use(uses, r.components(), false, key));
                        e.remainder().item().ifPresent(r -> use(uses, r.components(), true, key));
                    }
                    for (ResourceEntry e : mr.allOutputEntries()) {
                        e.resource().ifPresent(r -> use(uses, r.components(), true, key));
                    }
                }
                case AcquisitionCraftingRecipe cr -> {
                    cr.key().values().forEach(r -> use(uses, r.components(), false, key));
                    cr.ingredients().forEach(r -> use(uses, r.components(), false, key));
                    use(uses, cr.resultComponents(), true, key);
                }
                case RecipeDefinition.RecipeImport ri -> ri.extraInputs().forEach(e -> e.resource().ifPresent(r -> use(uses, r.components(), false, key)));
            }
        }
        return uses;
    }

    private static void use(List<ComponentUse> uses, ComponentSpec spec, boolean patch, String key) {
        if (!spec.isEmpty()) {
            uses.add(new ComponentUse(spec, patch, key));
        }
    }

    private static void add(List<ExternalRef> refs, Set<Identifier> packIds, Kind kind, Identifier id, SourceSpan span, String key) {
        if (!kind.isTag() && kind != Kind.COMPONENT_TYPE && packIds.contains(id)) {
            return;
        }
        refs.add(new ExternalRef(kind, id, span, key));
    }

    /** Component type ids declared in a component spec ({@code "!id"} removals included). */
    private static void addComponents(List<ExternalRef> refs, ComponentSpec spec, String key) {
        if (spec.isEmpty()) {
            return;
        }
        JsoncParser.parse("components", spec.json(), 64).value().ifPresent(v -> {
            if (v instanceof JsonValue.JsonObject o) {
                for (String name : o.members().keySet()) {
                    String idText = name.startsWith("!") ? name.substring(1) : name;
                    Identifier.tryParse(idText).ifPresent(id -> refs.add(new ExternalRef(Kind.COMPONENT_TYPE, id,
                            spec.span().withFieldPath(JsonPointer.child(spec.span().fieldPath(), name)), key)));
                }
            }
        });
    }

    private static Optional<Kind> kindFor(Identifier resourceType, boolean tag) {
        if (resourceType.equals(ResourceTypeDescriptor.ITEM)) {
            return Optional.of(tag ? Kind.ITEM_TAG : Kind.ITEM);
        }
        if (resourceType.equals(ResourceTypeDescriptor.FLUID)) {
            return Optional.of(tag ? Kind.FLUID_TAG : Kind.FLUID);
        }
        return Optional.empty();
    }

    private static SourceSpan child(SourceSpan span, String name) {
        return span.withFieldPath(JsonPointer.child(span.fieldPath(), name));
    }

    private static <T> List<T> concat(List<T> a, List<T> b) {
        List<T> r = new ArrayList<>(a);
        r.addAll(b);
        return r;
    }
}
