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
}
