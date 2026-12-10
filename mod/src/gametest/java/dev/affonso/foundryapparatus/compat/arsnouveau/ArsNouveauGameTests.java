package dev.affonso.foundryapparatus.compat.arsnouveau;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.compat.OptionalIntegrationBootstrap;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T012: Foundry's Source storages with Ars Nouveau installed (GameTest profile {@code -Pfoundry.gametest.mods=ars_nouveau}).
 * Every Ars type stays inside {@link ArsProbe}, so loading this class never needs Ars Nouveau.
 */
@GameTestHolder("foundry_apparatus_wave1")
@PrefixGameTestTemplate(false)
public final class ArsNouveauGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    private ArsNouveauGameTests() {
    }

    private static boolean skip(GameTestHelper helper) {
        if (net.neoforged.fml.ModList.get().isLoaded("ars_nouveau")) {
            return false;
        }
        helper.succeed();
        return true;
    }

    static ApparatusInstance place(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:source_press")));
        return ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
    }

    static ExtensionResourceStorage source(ApparatusInstance machine) {
        return (ExtensionResourceStorage) machine.storage("source").orElseThrow(() -> new IllegalStateException("no source: " + machine.storages().keySet()));
    }

    /** The module came up and registered Source; the machine and recipe using it loaded with nothing reported. */
    @GameTest(template = "empty_3x3x3")
    public static void theModuleRegistersSource(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        var module = OptionalIntegrationBootstrap.descriptors().stream().filter(d -> d.moduleId().equals("ars_nouveau")).findFirst()
                .orElseThrow(() -> new IllegalStateException("no ars_nouveau module: " + OptionalIntegrationBootstrap.descriptors()));
        helper.assertTrue(module.status().name().equals("ACTIVE"), "the module is active: " + module);
        var snapshot = dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.active().orElseThrow().snapshot();
        var reported = snapshot.diagnostics().stream().filter(d -> d.location().relativePath().contains("source_press")).toList();
        helper.assertTrue(reported.isEmpty(), "nothing reported about the Source machine and recipe: " + reported);
        helper.succeed();
    }

    /** Ars's Source capability fills and drains the storage; direct sets are ignored. */
    @GameTest(template = "empty_3x3x3")
    public static void arsCapabilityFillsAndDrainsTheStorage(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        ExtensionResourceStorage source = source(place(helper));
        String problem = ArsProbe.fillAndDrain(helper, helper.absolutePos(POS), Direction.UP, source);
        helper.assertTrue(problem.isEmpty(), problem);
        helper.succeed();
    }

    /** A Source jar nearby feeds the machine on the configured cadence, and loses what the machine gained. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void aNearbyJarFeedsTheMachine(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        ExtensionResourceStorage source = source(place(helper));
        BlockPos jar = POS.east();
        ArsProbe.placeJar(helper, jar, 3000);
        helper.runAfterDelay(40, () -> {
            long inJar = ArsProbe.jarSource(helper, jar);
            helper.assertTrue(source.amount() > 0, "the machine took Source from the jar: " + source.amount());
            helper.assertTrue(source.amount() + inJar == 3000, "nothing created or lost: machine " + source.amount() + ", jar " + inJar);
            helper.succeed();
        });
    }

    /** Jars fill only what fits, and never create or lose Source. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void aJarFillsOnlyWhatFits(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        ExtensionResourceStorage source = source(place(helper));
        source.insert(Optional.empty(), 4950, false);
        BlockPos jar = POS.east();
        ArsProbe.placeJar(helper, jar, 3000);
        helper.runAfterDelay(40, () -> {
            helper.assertTrue(source.amount() == 5000, "filled to the capacity: " + source.amount());
            helper.assertTrue(ArsProbe.jarSource(helper, jar) == 2950, "the jar gave only 50: " + ArsProbe.jarSource(helper, jar));
            helper.succeed();
        });
    }

    /** Jars feed only exposed input storages, within the storage's per-tick input limit. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void jarsFollowTheStorageRules(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:source_limited")));
        ApparatusInstance machine = ((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow();
        BlockPos jar = POS.east();
        ArsProbe.placeJar(helper, jar, 3000);
        helper.runAfterDelay(45, () -> {
            long fed = ((ExtensionResourceStorage) machine.storage("fed").orElseThrow()).amount();
            long outbox = ((ExtensionResourceStorage) machine.storage("outbox").orElseThrow()).amount();
            long sealed = ((ExtensionResourceStorage) machine.storage("sealed").orElseThrow()).amount();
            helper.assertTrue(fed > 0 && fed % 20 == 0 && fed <= 100, "20 per transfer into the limited input: " + fed);
            helper.assertTrue(outbox == 0, "an output storage is never fed: " + outbox);
            helper.assertTrue(sealed == 0, "an internal storage is never fed: " + sealed);
            helper.assertTrue(fed + ArsProbe.jarSource(helper, jar) == 3000, "nothing created or lost");
            helper.succeed();
        });
    }

    /** A recipe consumes Source from the storage. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void aRecipeConsumesSource(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        ApparatusInstance machine = place(helper);
        source(machine).insert(Optional.empty(), 250, false);
        ((ItemResourceStorage) machine.storage("input").orElseThrow())
                .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), 1, false);
        machine.wake();
        helper.runAfterDelay(25, () -> {
            helper.assertTrue(source(machine).amount() == 150, "the recipe used 100 Source: " + source(machine).amount());
            helper.succeed();
        });
    }

    /** A filled Source storage comes back from the block entity's real save. */
    @GameTest(template = "empty_3x3x3")
    public static void sourceSurvivesSaveAndLoad(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        var registries = helper.getLevel().registryAccess();
        source(place(helper)).insert(Optional.empty(), 700, false);
        var tag = helper.getBlockEntity(POS).saveWithFullMetadata(registries);
        helper.setBlock(POS, net.minecraft.world.level.block.Blocks.AIR);
        place(helper);
        helper.getBlockEntity(POS).loadWithComponents(tag, registries);
        long back = source(((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow()).amount();
        helper.assertTrue(back == 700, "700 Source back: " + back);
        helper.succeed();
    }

    /**
     * Spec 004 T012: jars feed on the configured cadence exactly, each transfer on a tick where (game time + position) is a
     * multiple of {@code source_transfer_interval_ticks}, so machines spread their lookups over the interval.
     */
    /**
     * A Source storage with {@code "source": {"radius": 0}} takes only from a jar touching the machine: a jar one block
     * away diagonally (inside the server's radius) gives nothing, a jar next to it feeds it.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void aStorageRadiusOfZeroTakesOnlyFromTouchingJars(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:source_touching")));
        ExtensionResourceStorage source = source(((SingleApparatusBlockEntity) helper.getBlockEntity(POS)).instance().orElseThrow());
        ArsProbe.placeJar(helper, POS.east().north(), 3000);
        int wait = Math.max(1, ArsSourceBridge.setting("integrations.ars_nouveau.source_transfer_interval_ticks")) * 2 + 2;
        helper.runAfterDelay(wait, () -> {
            helper.assertTrue(source.amount() == 0, "a jar that does not touch the machine gives nothing: " + source.amount());
            ArsProbe.placeJar(helper, POS.west(), 3000);
            helper.runAfterDelay(wait, () -> {
                helper.assertTrue(source.amount() > 0, "the jar next to it feeds it: " + source.amount());
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void jarsFeedOnTheConfiguredCadence(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        int interval = Math.max(1, ArsSourceBridge.setting("integrations.ars_nouveau.source_transfer_interval_ticks"));
        ExtensionResourceStorage source = source(place(helper));
        ArsProbe.placeJar(helper, POS.east(), 3000);
        long anchor = helper.absolutePos(POS).asLong();
        long[] last = {source.amount()};
        java.util.List<Long> transfers = new java.util.ArrayList<>();
        int window = interval * 2;
        for (int t = 1; t <= window; t++) {
            helper.runAfterDelay(t, () -> {
                if (source.amount() != last[0]) {
                    last[0] = source.amount();
                    transfers.add(helper.getLevel().getGameTime());
                }
            });
        }
        helper.runAfterDelay(window + 1, () -> {
            helper.assertTrue(transfers.size() == 2, interval + "-tick cadence: 2 transfers in " + window + " ticks, saw " + transfers);
            for (long at : transfers) {
                helper.assertTrue(Math.floorMod(at + anchor, interval) == 0 || Math.floorMod(at - 1 + anchor, interval) == 0,
                        "each on its tick of the cycle: " + at);
            }
            helper.succeed();
        });
    }

    /** Spec 004 T012: a multiblock's controller takes Source from a nearby jar, like a single block. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void aMultiblockTakesSourceFromAJar(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        BlockPos controller = POS;
        helper.setBlock(controller.west(), net.minecraft.world.level.block.Blocks.STONE_BRICKS);
        helper.setBlock(controller, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:ars_altar")));
        ArsProbe.placeJar(helper, controller.east(), 2000);
        helper.runAfterDelay(45, () -> {
            var host = (dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity) helper.getBlockEntity(controller);
            helper.assertTrue(host.isFormed(), "formed");
            ExtensionResourceStorage s = source(host.instance().orElseThrow());
            long inJar = ArsProbe.jarSource(helper, controller.east());
            helper.assertTrue(s.amount() > 0 && s.amount() + inJar == 2000, "fed and conserved: machine " + s.amount() + ", jar " + inJar);
            helper.succeed();
        });
    }

    /** Spec 004 T048: Source fills gauges with the texture Ars fills its blocks with. */
    @GameTest(template = "empty_3x3x3")
    public static void sourceLooksLikeSource(GameTestHelper helper) {
        if (skip(helper)) {
            return;
        }
        var presentation = dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.bindings().presentation(ArsSourceType.ID)
                .orElseThrow(() -> new IllegalStateException("no presentation bound for foundry_apparatus:source"));
        var texture = presentation.texture(java.util.Optional.empty());
        helper.assertTrue(texture.isPresent() && texture.get().namespace().equals("ars_nouveau"), "Ars's texture: " + texture);
        helper.succeed();
    }
}
