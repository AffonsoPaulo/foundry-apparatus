package dev.affonso.foundryapparatus.core.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.api.ResourceTypeRegistry;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.tooling.PackCatalog;
import dev.affonso.foundryapparatus.core.tooling.PackCatalogJson;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** Spec 004 T025: the catalog carries what extensions registered, and offline validation reads it back. */
class CatalogExtensionsTest {

    private static final Identifier MANA = Identifier.parse("manamod:mana");
    private static final Identifier FULL = Identifier.parse("manamod:mana_full");
    private static final Identifier BROKEN = Identifier.parse("brokenmod:steam");

    private static PackCatalog emptyCatalog() {
        return new PackCatalog("1.21.1", "neoforge", Optional.empty(), "2026-12-05T00:00:00Z", Optional.empty(), new TreeMap<>(),
                List.of(), List.of(), List.of(), new TreeSet<>(), new TreeSet<>(), new TreeSet<>(), new TreeSet<>(), Optional.empty(),
                Optional.empty());
    }

    private static LoadEnvironment environmentWithAddons() {
        List<ResourceTypeDescriptor> types = new ArrayList<>(ResourceTypeDescriptor.baseTypes());
        ParameterDescriptor element = new ParameterDescriptor("element", ParameterDescriptor.ValueType.STRING, true, Optional.empty(),
                Optional.empty(), List.of("fire", "water"), Optional.empty(), Optional.empty(), "");
        types.add(new ResourceTypeDescriptor(MANA, "mana", false, true, List.of(element), false, "manamod"));
        types.add(new ResourceTypeDescriptor(BROKEN, "mB", false, false, List.of(), false, "brokenmod"));
        List<dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.VocabularyDescriptor> words = new ArrayList<>();
        var builtin = BuiltinVocabulary.registry();
        builtin.conditionIds().forEach(id -> builtin.findCondition(id).ifPresent(words::add));
        builtin.triggerIds().forEach(id -> builtin.findTrigger(id).ifPresent(words::add));
        builtin.actionIds().forEach(id -> builtin.findAction(id).ifPresent(words::add));
        builtin.widgetIds().forEach(id -> builtin.findWidget(id).ifPresent(words::add));
        words.add(new ConditionDescriptor(FULL, List.of()));
        LoadEnvironment d = LoadEnvironment.defaults();
        return new LoadEnvironment(d.mcVersion(), d.platform(), d.loadedModIds(), d.activeFeatures(),
                ResourceTypeRegistry.of(types).withUnavailableNamespaces(Set.of("brokenmod")),
                dev.affonso.foundryapparatus.core.api.VocabularyRegistry.of(words));
    }

    @Test
    void anExportedCatalogCarriesAddonTypesAndOfflineValidationReadsThemBack() {
        String json = PackCatalogJson.write(emptyCatalog(), environmentWithAddons());
        assertTrue(json.contains("\"id\": \"manamod:mana\", \"owner\": \"manamod\", \"active\": true"), json);
        assertTrue(json.contains("\"id\": \"brokenmod:steam\", \"owner\": \"brokenmod\", \"active\": false"), json);
        LoadEnvironment d = LoadEnvironment.defaults();
        PackCatalogJson.Extensions read = PackCatalogJson.readExtensions("catalog.json", json.getBytes(StandardCharsets.UTF_8),
                d.resourceTypes(), d.vocabulary()).orElseThrow();
        ResourceTypeDescriptor mana = read.resourceTypes().find(MANA).orElseThrow();
        assertEquals("mana", mana.authoringUnit());
        assertTrue(mana.supportsProbability());
        assertEquals(List.of("fire", "water"), mana.parameterSchema().get(0).allowedValues());
        assertTrue(mana.parameterSchema().get(0).required());
        assertTrue(read.vocabulary().findCondition(FULL).isPresent(), "the addon's condition is known offline");
        assertTrue(read.resourceTypes().unavailableNamespaces().contains("brokenmod"), "an inactive entry is unavailable, not unknown");
        assertTrue(read.resourceTypes().find(Identifier.parse("foundry_apparatus:energy")).isPresent(), "base types stay");
        assertEquals(d.vocabulary().conditionIds().size() + 1, read.vocabulary().conditionIds().size(), "built-ins are not duplicated");
    }

    @Test
    void aGameDataCatalogHasNoExtensionSections() {
        String json = PackCatalogJson.writeGameData(emptyCatalog());
        LoadEnvironment d = LoadEnvironment.defaults();
        assertTrue(PackCatalogJson.readExtensions("vanilla.json", json.getBytes(StandardCharsets.UTF_8), d.resourceTypes(), d.vocabulary())
                .isEmpty());
    }
}
