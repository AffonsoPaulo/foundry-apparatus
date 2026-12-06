package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.RenderShape;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 003 T024/T037: a machine with {@code visual.skeletal} on a side without GeckoLib (the GameTest server has none)
 * loads, is reported with {@code FA-COMPAT-001}, keeps its block model, and works.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SkeletalVisualGameTests {

    private SkeletalVisualGameTests() {
    }

    @GameTest(template = "empty_3x3x3")
    public static void withoutGeckoLibTheMachineLoadsWithItsFallback(GameTestHelper helper) {
        helper.assertTrue(!net.neoforged.fml.ModList.get().isLoaded("geckolib"), "the GameTest server runs without GeckoLib");
        var definition = RuntimeSnapshotHolder.active().orElseThrow().machine(dev.affonso.foundryapparatus.core.api.Identifier.of("fatest", "skeletal_press"));
        helper.assertTrue(definition.isPresent(), "the machine is registered");
        var skeletal = definition.get().visual().skeletal().orElseThrow();
        helper.assertTrue(skeletal.texture().toString().equals("minecraft:block/iron_block") && !skeletal.fallbackToParts()
                && skeletal.events().get("slam").equals("animation.press.slam"), "the declaration is read: " + skeletal);
        helper.assertTrue(RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics().stream()
                .anyMatch(d -> d.code().equals("FA-COMPAT-001") && d.location().relativePath().endsWith("skeletal_press.json")),
                "reported: the provider mod is not installed");
        helper.assertTrue(RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics().stream()
                .noneMatch(d -> d.code().equals("FA-COMPAT-002") && d.location().relativePath().endsWith("skeletal_press.json")),
                "the model and animation files in the pack are found");
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:skeletal_press")));
        helper.assertTrue(helper.getBlockState(pos).getRenderShape() == RenderShape.MODEL, "the block model stays");
        helper.assertTrue(!dev.affonso.foundryapparatus.mod.visual.SkeletalSupport.active(), "nothing draws skeletal models here");
        helper.succeed();
    }

    /**
     * Spec 003 T046: unknown particles and particles that need data (in emitters and state-change bursts) are reported when
     * the pack loads, not skipped silently. Dust is drawn with its colour, in emitters (T023) and bursts (T023b).
     */
    @GameTest(template = "empty_3x3x3")
    public static void particlesThatCannotBeShownAreReported(GameTestHelper helper) {
        var found = RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics().stream()
                .filter(d -> d.code().equals("FA-RT-062") && d.location().relativePath().endsWith("particle_press.json")).toList();
        helper.assertTrue(found.size() == 3, "three problems: " + found);
        helper.assertTrue(found.stream().anyMatch(d -> d.message().contains("minecraft:block")
                && d.location().fieldPath().equals("/visual/transitions/0/particle")), "a state-change burst is checked too: " + found);
        helper.assertTrue(found.stream().noneMatch(d -> d.location().fieldPath().equals("/visual/transitions/1/particle")),
                "a burst draws coloured dust too (T023b): " + found);
        helper.assertTrue(found.stream().anyMatch(d -> d.message().contains("minecraft:block") && d.message().contains("extra data")
                && d.location().fieldPath().equals("/visual/particles/1/particle") && d.location().line() == 11), "block particles need a block, at their own line: " + found);
        helper.assertTrue(found.stream().noneMatch(d -> d.location().fieldPath().equals("/visual/particles/3/particle")),
                "an emitter draws dust with its colour (spec 003 T023): " + found);
        helper.assertTrue(found.stream().anyMatch(d -> d.message().contains("minecraft:no_such_particle") && d.message().contains("not a particle")),
                "unknown particle: " + found);
        helper.assertTrue(RuntimeSnapshotHolder.active().orElseThrow().machine(dev.affonso.foundryapparatus.core.api.Identifier.of("fatest", "particle_press"))
                .isPresent(), "the machine stays: particles are cosmetic");
        helper.succeed();
    }
}
