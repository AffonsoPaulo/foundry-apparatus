package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor;
import dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor.ActivationPhase;
import dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor.IntegrationModuleStatus;
import dev.affonso.foundryapparatus.mod.compat.OptionalIntegrationBootstrap;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.List;
import java.util.Map;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T027/T027b: with no optional mod the game boots clean and every integration is reported as not installed;
 * {@code /foundry integrations} needs permission 2 and shows each module's status, a failed one included.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IntegrationsCommandGameTests {

    private static final List<String> MODULES = List.of("ars_nouveau", "crafttweaker", "emi", "jade", "jei", "kubejs", "mekanism");

    private IntegrationsCommandGameTests() {
    }

    /** SC-001: zero optional mods, every module skipped, and no integration error in the report. */
    @GameTest(template = "empty_3x3x3")
    public static void zeroOptionalModsBootClean(GameTestHelper helper) {
        List<IntegrationModuleDescriptor> modules = OptionalIntegrationBootstrap.allModules();
        helper.assertTrue(modules.stream().map(IntegrationModuleDescriptor::moduleId).toList().equals(MODULES), "every module, by id: " + modules);
        helper.assertTrue(modules.stream().allMatch(m -> m.status() == IntegrationModuleStatus.SKIPPED_ABSENT
                && m.reason().map(r -> r.code().equals("FA-COMPAT-010")).orElse(false)), "all not installed (FA-COMPAT-010): " + modules);
        helper.assertTrue(RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics().stream()
                .noneMatch(d -> d.code().equals("FA-COMPAT-011")), "no integration failed");
        helper.succeed();
    }

    /** Operators (permission 2) may list integrations; players may not. */
    @GameTest(template = "empty_3x3x3")
    public static void theCommandNeedsPermissionTwo(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        int listed = server.getCommands().getDispatcher().execute("foundry integrations",
                server.createCommandSourceStack().withPermission(2).withSuppressedOutput());
        helper.assertTrue(listed == MODULES.size(), "one line per module: " + listed);
        boolean refused;
        try {
            server.getCommands().getDispatcher().execute("foundry integrations", server.createCommandSourceStack().withPermission(0).withSuppressedOutput());
            refused = false;
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            refused = true;
        }
        helper.assertTrue(refused, "permission 2 required");
        helper.succeed();
    }

    /** A module whose target is installed but failed is listed as failed with FA-COMPAT-011; host mods count as active. */
    @GameTest(template = "empty_3x3x3")
    public static void aFailedModuleShowsItsReason(GameTestHelper helper) {
        IntegrationModuleDescriptor failed = IntegrationModuleDescriptor.failed("mekanism", "mekanism", "10.7.9", "10.7.x", true,
                new NoSuchMethodError("mekanism.api.Thing.gone()"), ActivationPhase.EXTENSION_WINDOW);
        List<IntegrationModuleDescriptor> all = OptionalIntegrationBootstrap.allModules(List.of(failed),
                Map.of("mekanism", "10.7.9", "jei", "19.76.1.484", "jade", "12.0.0"));
        IntegrationModuleDescriptor mekanism = all.stream().filter(m -> m.moduleId().equals("mekanism")).findFirst().orElseThrow();
        helper.assertTrue(mekanism.status() == IntegrationModuleStatus.FAILED_INCOMPATIBLE
                && mekanism.reason().map(r -> r.code().equals("FA-COMPAT-011")).orElse(false), "failed with its reason: " + mekanism);
        IntegrationModuleDescriptor jei = all.stream().filter(m -> m.moduleId().equals("jei")).findFirst().orElseThrow();
        helper.assertTrue(jei.status() == IntegrationModuleStatus.ACTIVE && jei.detectedTargetVersion().orElse("").equals("19.76.1.484"), "jei: " + jei);
        IntegrationModuleDescriptor jade = all.stream().filter(m -> m.moduleId().equals("jade")).findFirst().orElseThrow();
        helper.assertTrue(jade.diagnostics().stream().anyMatch(d -> d.code().equals("FA-COMPAT-012")), "an untested Jade version warns: " + jade);
        helper.assertTrue(all.size() == MODULES.size(), "still one entry per module: " + all.size());
        helper.succeed();
    }

    /** In a profile with optional mods, the modules of those mods are active. */
    @GameTestHolder("foundry_apparatus_wave1")
    @PrefixGameTestTemplate(false)
    public static final class WithMods {

        private WithMods() {
        }

        @GameTest(template = "empty_3x3x3")
        public static void theProfilesModulesAreActive(GameTestHelper helper) {
            List<String> expected = GameTestProfileGameTest.profileMods().stream().filter(MODULES::contains).toList();
            List<String> notActive = OptionalIntegrationBootstrap.allModules().stream()
                    .filter(m -> expected.contains(m.moduleId()) && m.status() != IntegrationModuleStatus.ACTIVE)
                    .map(m -> m.moduleId() + "=" + m.status()).toList();
            helper.assertTrue(notActive.isEmpty(), "modules of this profile that are not active: " + notActive);
            helper.succeed();
        }
    }
}
