package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Proves that the GameTest pipeline runs and that :core with its bundled catalogs works inside the game. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SmokeGameTests {

    private SmokeGameTests() {
    }

    @GameTest(template = "empty_3x3x3")
    public static void coreCatalogsAreAvailableInGame(GameTestHelper helper) {
        helper.assertTrue(DiagnosticCatalog.bundled().find("FA-SYN-001").isPresent(), "codes.json is not bundled");
        helper.assertTrue(DefensiveLimits.defaults().maxJsonNestingDepth() == 64, "limits.json is not bundled");
        helper.succeed();
    }
}
