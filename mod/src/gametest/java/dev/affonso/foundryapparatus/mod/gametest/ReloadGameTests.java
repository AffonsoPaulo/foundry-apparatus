package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * {@code /reload}: a recipe added to the pack folder reaches running machines, and removing it cancels the machine's
 * active recipe ({@code FA-RT-006}) while the machine keeps running on the new generation. Runs in its own batch because
 * a reload changes the data of every test.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ReloadGameTests {

    private static final Identifier PROBE = Identifier.parse("example:reload_probe");
    private static final BlockPos FURNACE = new BlockPos(1, 1, 1);

    private ReloadGameTests() {
    }

    private static Path probeFile() {
        return RuntimeSnapshotHolder.packRoot().resolve("recipes/reload_probe.json");
    }

    private static long generation() {
        return RuntimeSnapshotHolder.active().orElseThrow().generation();
    }

    private static ApparatusInstance furnace(GameTestHelper helper) {
        return ((SingleApparatusBlockEntity) helper.getBlockEntity(FURNACE)).instance().orElseThrow();
    }

    @GameTest(template = "empty_3x3x3", batch = "reload", timeoutTicks = 2400)
    public static void reloadAddsRecipesAndCancelsRemovedOnes(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        @SuppressWarnings("unchecked")
        CompletableFuture<Void>[] reload = new CompletableFuture[1];
        long[] before = {0};
        Runnable reloadNow = () -> {
            before[0] = generation();
            reload[0] = server.reloadResources(server.getPackRepository().getSelectedIds());
        };
        helper.startSequence()
                .thenExecute(() -> {
                    try {
                        Files.writeString(probeFile(), """
                                {"schema_version": 1, "id": "example:reload_probe", "type": "foundry_apparatus:machine_recipe",
                                 "machines": ["example:electric_furnace"], "duration": 2000,
                                 "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:cobblestone", "amount": 1}],
                                 "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:stone", "amount": 1}]}
                                """);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    reloadNow.run();
                })
                .thenWaitUntil(() -> {
                    helper.assertTrue(reload[0].isDone() && generation() > before[0], "waiting for the reload commit");
                    helper.assertTrue(RuntimeSnapshotHolder.active().orElseThrow().index().find(PROBE).isPresent(),
                            "a recipe added to the pack folder must be indexed after /reload");
                })
                .thenExecute(() -> {
                    helper.setBlock(FURNACE, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:electric_furnace")));
                    ApparatusInstance furnace = furnace(helper);
                    ((ItemResourceStorage) furnace.storage("input").orElseThrow())
                            .insert(MinecraftVariants.toVariant(new ItemStack(Items.COBBLESTONE), helper.getLevel().registryAccess()), 1, false);
                    ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(1000, false);
                })
                .thenWaitUntil(() -> helper.assertTrue(furnace(helper).activeRecipe().map(r -> r.recipeId().equals(PROBE)).orElse(false),
                        "the furnace must be running the new recipe"))
                .thenExecute(() -> {
                    try {
                        Files.deleteIfExists(probeFile());
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    reloadNow.run();
                })
                .thenWaitUntil(() -> {
                    helper.assertTrue(reload[0].isDone() && generation() > before[0], "waiting for the second reload commit");
                    helper.assertTrue(RuntimeSnapshotHolder.active().orElseThrow().index().find(PROBE).isEmpty(),
                            "a recipe removed from the pack folder must leave the index");
                    ApparatusInstance furnace = furnace(helper);
                    helper.assertTrue(furnace.activeRecipe().isEmpty(), "the removed active recipe must be cancelled");
                    helper.assertTrue(furnace.snapshotGeneration() == generation(), "the machine must follow the new generation");
                })
                .thenExecute(() -> helper.assertTrue(RuntimeSnapshotHolder.runtimeDiagnostics().snapshotForReport().stream()
                        .anyMatch(d -> d.code().equals("FA-RT-006")), "FA-RT-006 must be recorded"))
                .thenSucceed();
    }

    /** A startup definition changed on disk: the reload keeps the registered one and asks for a restart (FA-COMPAT-003). */
    @GameTest(template = "empty_3x3x3", batch = "reload-startup", timeoutTicks = 2400)
    public static void startupChangesWaitForARestart(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Path machine = RuntimeSnapshotHolder.packRoot().resolve("machines/electric_furnace.json");
        String[] original = new String[1];
        @SuppressWarnings("unchecked")
        CompletableFuture<Void>[] reload = new CompletableFuture[1];
        long[] before = {0};
        helper.startSequence()
                .thenExecute(() -> {
                    try {
                        original[0] = Files.readString(machine);
                        Files.writeString(machine, original[0].replace("\"Electric Furnace\"", "\"Renamed Furnace\""));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    before[0] = generation();
                    reload[0] = server.reloadResources(server.getPackRepository().getSelectedIds());
                })
                .thenWaitUntil(() -> {
                    helper.assertTrue(reload[0].isDone() && generation() > before[0], "waiting for the reload commit");
                    var active = RuntimeSnapshotHolder.active().orElseThrow();
                    helper.assertTrue(active.snapshot().diagnostics().stream().anyMatch(d -> d.code().equals("FA-COMPAT-003")),
                            "a changed startup definition must be reported");
                    helper.assertTrue(active.machine(Identifier.parse("example:electric_furnace")).orElseThrow().displayName()
                            .equals("Electric Furnace"), "the registered definition stays until a restart");
                })
                .thenExecute(() -> {
                    try {
                        Files.writeString(machine, original[0]);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    before[0] = generation();
                    reload[0] = server.reloadResources(server.getPackRepository().getSelectedIds());
                })
                .thenWaitUntil(() -> helper.assertTrue(reload[0].isDone() && generation() > before[0]
                        && RuntimeSnapshotHolder.active().orElseThrow().snapshot().diagnostics().stream()
                                .noneMatch(d -> d.code().equals("FA-COMPAT-003")), "restoring the file clears the warning"))
                .thenSucceed();
    }
}

