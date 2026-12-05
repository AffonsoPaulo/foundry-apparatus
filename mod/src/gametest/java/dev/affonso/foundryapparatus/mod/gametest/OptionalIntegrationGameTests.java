package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.BuiltInFoundryExtension;
import dev.affonso.foundryapparatus.core.integration.ExtensionProvider;
import dev.affonso.foundryapparatus.core.integration.ExtensionRegistry;
import dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor;
import dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor.ActivationPhase;
import dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor.IntegrationModuleStatus;
import dev.affonso.foundryapparatus.mod.compat.OptionalIntegrationBootstrap;
import dev.affonso.foundryapparatus.mod.compat.OptionalIntegrationBootstrap.Module;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T006: optional integration modules inside the extension window. An absent target is skipped quietly
 * ({@code FA-COMPAT-010}); a module that throws is switched off alone and leaves nothing behind ({@code FA-COMPAT-011}); a
 * version outside the tested range warns but still runs ({@code FA-COMPAT-012}).
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class OptionalIntegrationGameTests {

    private OptionalIntegrationGameTests() {
    }

    private static FoundryExtension extension(Consumer<ExtensionRegistrar> body) {
        return new FoundryExtension() {
            @Override
            public ApiVersion requiredApiVersion() {
                return FoundryApiV1.API_VERSION;
            }

            @Override
            public void register(ExtensionRegistrar registrar) {
                body.accept(registrar);
            }
        };
    }

    private static Module module(String id, String range, java.util.function.Predicate<String> inRange, Consumer<ExtensionRegistrar> body) {
        return new Module(id, id + "_mod", ActivationPhase.EXTENSION_WINDOW, range, inRange, () -> extension(body));
    }

    @GameTest(template = "empty_3x3x3")
    public static void modulesAreSkippedSwitchedOffOrRunOnTheirOwn(GameTestHelper helper) {
        // a module may register only in Foundry's namespace (it runs as part of Foundry's own extension)
        Identifier fine = Identifier.of("foundry_apparatus", "test_module_word");
        Identifier half = Identifier.of("foundry_apparatus", "test_half_word");
        List<Module> modules = List.of(
                module("absent", "1.x", v -> true, r -> {
                    throw new AssertionError("an absent module is never created");
                }),
                module("broken", "1.x", v -> true, r -> {
                    r.registerCondition(condition(half));
                    throw new NoClassDefFoundError("broken_mod/api/Thing");
                }),
                module("old", "2.x", v -> v.startsWith("2."), r -> r.registerCondition(condition(fine))));
        List<IntegrationModuleDescriptor> outcomes = new ArrayList<>();
        List<ExtensionProvider> providers = new ArrayList<>(List.of(BuiltInFoundryExtension.provider()));
        providers.addAll(OptionalIntegrationBootstrap.providers(modules, Map.of("broken_mod", "1.0", "old_mod", "1.5"), outcomes::add));
        ExtensionRegistry registry = ExtensionRegistry.freeze(providers);

        helper.assertTrue(registry.diagnostics().isEmpty(), "a module failure never fails Foundry's own extension: " + registry.problems());
        helper.assertTrue(registry.resourceTypes().find(Identifier.of("foundry_apparatus", "energy")).isPresent(), "built-in types intact");
        helper.assertTrue(registry.customCondition(half).isEmpty(), "the broken module left nothing behind");
        helper.assertTrue(registry.customCondition(fine).isPresent(), "the out-of-range module still ran");
        Map<String, IntegrationModuleDescriptor> byId = new java.util.HashMap<>();
        outcomes.forEach(d -> byId.put(d.moduleId(), d));
        helper.assertTrue(byId.get("absent").status() == IntegrationModuleStatus.SKIPPED_ABSENT, "absent: " + byId.get("absent"));
        helper.assertTrue(codes(byId.get("absent")).equals(List.of("FA-COMPAT-010")), "absent code: " + codes(byId.get("absent")));
        helper.assertTrue(byId.get("broken").status() == IntegrationModuleStatus.FAILED_INCOMPATIBLE, "broken: " + byId.get("broken"));
        helper.assertTrue(codes(byId.get("broken")).contains("FA-COMPAT-011"), "broken code: " + codes(byId.get("broken")));
        helper.assertTrue(byId.get("old").status() == IntegrationModuleStatus.ACTIVE, "old: " + byId.get("old"));
        helper.assertTrue(codes(byId.get("old")).equals(List.of("FA-COMPAT-012")), "old code: " + codes(byId.get("old")));
        helper.assertTrue(byId.get("old").registeredExtensions().equals(List.of(fine)), "old registered: " + byId.get("old").registeredExtensions());
        helper.succeed();
    }

    /**
     * The registry reads a module's objects again when the buffer is replayed; a module that breaks only then is still
     * dropped whole, and Foundry's own namespace stays available.
     */
    @GameTest(template = "empty_3x3x3")
    public static void aModuleThatBreaksWhileReplayedIsDroppedWhole(GameTestHelper helper) {
        Identifier word = Identifier.of("foundry_apparatus", "test_replay_word");
        Identifier type = Identifier.of("foundry_apparatus", "test_replay_type");
        dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition breaksLate = new dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition() {
            @Override
            public Identifier id() {
                return type;
            }

            @Override
            public dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor descriptor() {
                throw new NoClassDefFoundError("target_mod/api/ChangedClass");
            }

            @Override
            public java.util.Optional<dev.affonso.foundryapparatus.api.v1.ResourceStorageFactory> storageFactory() {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<dev.affonso.foundryapparatus.api.v1.ResourceCodec> codec() {
                return java.util.Optional.empty();
            }
        };
        List<IntegrationModuleDescriptor> outcomes = new ArrayList<>();
        List<ExtensionProvider> providers = new ArrayList<>(List.of(BuiltInFoundryExtension.provider()));
        providers.addAll(OptionalIntegrationBootstrap.providers(List.of(module("late", "1.x", v -> true, r -> {
            r.registerCondition(condition(word));
            r.registerResourceType(breaksLate);
        })), Map.of("late_mod", "1.0"), outcomes::add));
        ExtensionRegistry registry = ExtensionRegistry.freeze(providers);
        helper.assertTrue(!registry.failedOwners().contains("foundry_apparatus"), "Foundry's namespace stays available: " + registry.failedOwners());
        helper.assertTrue(!registry.resourceTypes().unavailableNamespaces().contains("foundry_apparatus"), "built-in types stay usable");
        helper.assertTrue(registry.customCondition(word).isEmpty(), "nothing of the module was kept");
        helper.assertTrue(outcomes.size() == 1 && outcomes.get(0).status() == IntegrationModuleStatus.FAILED_INCOMPATIBLE,
                "recorded as failed: " + outcomes);
        helper.succeed();
    }

    private static dev.affonso.foundryapparatus.api.v1.CustomConditionFactory condition(Identifier id) {
        var descriptor = new dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor(id, List.of());
        return new dev.affonso.foundryapparatus.api.v1.CustomConditionFactory() {
            @Override
            public dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public dev.affonso.foundryapparatus.api.v1.ConditionResult test(dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject params,
                    dev.affonso.foundryapparatus.api.v1.MachineView machine) {
                return dev.affonso.foundryapparatus.api.v1.ConditionResult.TRUE;
            }
        };
    }

    private static List<String> codes(IntegrationModuleDescriptor d) {
        return d.diagnostics().stream().map(x -> x.code()).toList();
    }
}
