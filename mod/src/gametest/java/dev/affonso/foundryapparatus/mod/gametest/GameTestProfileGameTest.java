package dev.affonso.foundryapparatus.mod.gametest;

import java.util.Arrays;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T009a: the GameTest server runs in profiles. The default one has no optional mods and runs every Foundry test
 * (namespace {@code foundry_apparatus}); one started with {@code -Pfoundry.gametest.mods=...} loads those mods and runs
 * only their tests (namespace {@code foundry_apparatus_wave1}). These guard the profile itself: no optional mod sneaks
 * into the default run, and every mod a profile names really loaded, or its tests would pass by not existing.
 */
@GameTestHolder("foundry_apparatus")
@PrefixGameTestTemplate(false)
public final class GameTestProfileGameTest {

    private GameTestProfileGameTest() {
    }

    /** The optional mods this run was started with (empty in the default profile). */
    public static List<String> profileMods() {
        return Arrays.stream(System.getProperty("foundryapparatus.gametest.mods", "").split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /** Whether this run's profile loads {@code modId}: the profile names it and the game has it. */
    public static boolean profileHas(String modId) {
        return profileMods().contains(modId) && ModList.get().isLoaded(modId);
    }

    /** The optional mods a profile may load. */
    static final List<String> OPTIONAL_MODS = List.of("mekanism", "ars_nouveau", "curios", "geckolib", "jei", "emi", "jade", "kubejs", "crafttweaker", "ftbchunks", "ftbteams", "ftblibrary", "architectury", "create", "immersiveengineering");

    @GameTest(template = "empty_3x3x3")
    public static void theDefaultProfileHasNoOptionalMod(GameTestHelper helper) {
        List<String> loaded = OPTIONAL_MODS.stream().filter(m -> ModList.get().isLoaded(m)).toList();
        helper.assertTrue(loaded.isEmpty(), "optional mods loaded in the default profile: " + loaded);
        helper.succeed();
    }

    /** Runs in the profiles with optional mods. */
    @GameTestHolder("foundry_apparatus_wave1")
    @PrefixGameTestTemplate(false)
    public static final class WithMods {

        private WithMods() {
        }

        @GameTest(template = "empty_3x3x3")
        public static void everyModOfTheProfileIsLoaded(GameTestHelper helper) {
            helper.assertTrue(!profileMods().isEmpty(), "a profile with optional mods names them");
            List<String> missing = profileMods().stream().filter(m -> !ModList.get().isLoaded(m)).toList();
            helper.assertTrue(missing.isEmpty(), "the profile names mods that did not load: " + missing);
            // Ars Nouveau brings the mods it requires
            List<String> allowed = new java.util.ArrayList<>(profileMods());
            if (allowed.contains("ars_nouveau")) {
                allowed.addAll(List.of("curios", "geckolib"));
            }
            if (allowed.contains("ftbchunks")) { // FTB Chunks brings its libraries
                allowed.addAll(List.of("ftbteams", "ftblibrary", "architectury"));
            }
            List<String> extra = OPTIONAL_MODS.stream().filter(m -> ModList.get().isLoaded(m) && !allowed.contains(m)).toList();
            helper.assertTrue(extra.isEmpty(), "mods loaded that the profile doesn't name: " + extra);
            helper.succeed();
        }

        /**
         * With Mekanism loaded, the official example's {@code infused_obsidian} (loaded only with Mekanism) uses
         * {@code foundry_apparatus:chemical}, which the Mekanism module registers: the recipe loads with nothing reported.
         */
        @GameTest(template = "empty_3x3x3")
        public static void theChemicalTypeIsNeverUnknownWithMekanism(GameTestHelper helper) {
            if (!profileMods().contains("mekanism")) {
                helper.succeed();
                return;
            }
            var snapshot = dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.active().orElseThrow().snapshot();
            var aboutIt = snapshot.diagnostics().stream().filter(d -> d.location().relativePath().contains("infused_obsidian")).toList();
            helper.assertTrue(aboutIt.stream().noneMatch(d -> d.code().equals("FA-REF-001")), "an unknown type: " + aboutIt);
            // the Mekanism module registered the type, so the recipe loads with nothing reported at all
            helper.assertTrue(aboutIt.isEmpty(), "nothing reported: " + aboutIt);
            helper.succeed();
        }
    }
}
