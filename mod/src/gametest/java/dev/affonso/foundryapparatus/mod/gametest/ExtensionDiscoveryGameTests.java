package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.List;
import java.util.ServiceLoader;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforgespi.language.IModInfo;

/**
 * Spec 004 T001a (spike S4): an addon's {@code META-INF/services} extension is found through the module layer Foundry lives
 * in, and its class's module names the mod file that owns it (the test addon {@code fa_test_addon} stands in for an addon).
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ExtensionDiscoveryGameTests {

    private static final String TEST_EXTENSION = "dev.affonso.foundryapparatus.testaddon.TestAddonExtension";

    private ExtensionDiscoveryGameTests() {
    }

    @GameTest(template = "empty_3x3x3")
    public static void anAddonExtensionIsFoundAndAttributedToItsMod(GameTestHelper helper) {
        ModuleLayer layer = FoundryExtension.class.getModule().getLayer();
        helper.assertTrue(layer != null, "Foundry runs in a named module layer");
        List<ServiceLoader.Provider<FoundryExtension>> providers = ServiceLoader.load(layer, FoundryExtension.class).stream().toList();
        ServiceLoader.Provider<FoundryExtension> addon = providers.stream().filter(p -> p.type().getName().equals(TEST_EXTENSION))
                .findFirst().orElse(null);
        helper.assertTrue(addon != null, "the test addon's extension is found: " + providers.stream().map(p -> p.type().getName()).toList());
        String module = addon.type().getModule().getName();
        List<String> owners = ModList.get().getModFiles().stream().filter(f -> f.getFile().getSecureJar().name().equals(module))
                .flatMap(f -> f.getMods().stream()).map(IModInfo::getModId).toList();
        helper.assertTrue(owners.equals(List.of("fa_test_addon")), "its module '" + module + "' belongs to exactly the test addon: " + owners);
        helper.assertTrue(addon.get().requiredApiVersion() != null, "the provider can be instantiated");
        helper.succeed();
    }

    /**
     * Spec 004 T006: the extension window found the test addon on its own, ran it after Foundry's built-in extension, and
     * attributed what it registered to it; its Minecraft-facing binding was made too, and nothing was reported.
     */
    @GameTest(template = "empty_3x3x3")
    public static void theWindowRunsDiscoveredAddonsAndMakesTheirBindings(GameTestHelper helper) {
        var registry = dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.extensions();
        var mana = dev.affonso.foundryapparatus.core.api.Identifier.of("fa_test_addon", "mana");
        var gate = dev.affonso.foundryapparatus.core.api.Identifier.of("fa_test_addon", "gate");
        helper.assertTrue(registry.diagnostics().isEmpty(), "no extension findings: " + registry.problems());
        helper.assertTrue(registry.resourceTypes().find(mana).isPresent(), "the addon's resource type is registered");
        helper.assertTrue(registry.owner(mana).equals(java.util.Optional.of("fa_test_addon")), "owned by the addon: " + registry.owner(mana));
        helper.assertTrue(registry.customCondition(gate).isPresent(), "the addon's condition is registered");
        helper.assertTrue(registry.owner(dev.affonso.foundryapparatus.core.api.Identifier.of("foundry_apparatus", "energy"))
                .equals(java.util.Optional.of("foundry_apparatus")), "the built-in types stay Foundry's");
        var bindings = dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.bindings();
        helper.assertTrue(bindings.diagnostics().isEmpty(), "no binding findings: " + bindings.diagnostics());
        helper.assertTrue(bindings.presentation(mana).map(p -> p.name(java.util.Optional.empty()).getString()).equals(java.util.Optional.of("Mana")),
                "the addon's presentation binding was made");
        helper.succeed();
    }
}
