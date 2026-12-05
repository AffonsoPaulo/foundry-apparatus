package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.RegistrationResult;
import dev.affonso.foundryapparatus.api.v1.ResourceCodec;
import dev.affonso.foundryapparatus.api.v1.ResourceStorageFactory;
import dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition;
import dev.affonso.foundryapparatus.api.v1.mc.McExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.mc.ResourcePresentationAdapter;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.integration.BuiltInFoundryExtension;
import dev.affonso.foundryapparatus.core.integration.ExtensionDispatch;
import dev.affonso.foundryapparatus.core.integration.ExtensionProvider;
import dev.affonso.foundryapparatus.core.integration.ExtensionRegistry;
import dev.affonso.foundryapparatus.mod.registry.McExtensionBindings;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Spec 004 T003a: the Minecraft-facing registrar keeps the owner rule, drops a failed extension's bindings, refuses late ones. */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class McExtensionBindingsGameTests {

    private static final Identifier MANA = Identifier.of("manamod", "mana");
    private static final Identifier SPIRIT = Identifier.of("manamod", "spirit");

    private McExtensionBindingsGameTests() {
    }

    private static ResourceTypeDefinition type(Identifier id) {
        ResourceTypeDescriptor descriptor = new ResourceTypeDescriptor(id, "points", false, true, List.of(), false, "manamod");
        return new ResourceTypeDefinition() {
            @Override
            public Identifier id() {
                return id;
            }

            @Override
            public ResourceTypeDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public Optional<ResourceStorageFactory> storageFactory() {
                return Optional.of(request -> null);
            }

            @Override
            public Optional<ResourceCodec> codec() {
                return Optional.of(new ResourceCodec() {
                    @Override
                    public int version() {
                        return 1;
                    }

                    @Override
                    public java.util.Map<String, Object> encode(dev.affonso.foundryapparatus.api.v1.ExtensionStorage storage) {
                        return java.util.Map.of();
                    }

                    @Override
                    public boolean decode(dev.affonso.foundryapparatus.api.v1.ExtensionStorage target, java.util.Map<String, Object> contents, int version) {
                        return true;
                    }
                });
            }
        };
    }

    private static ExtensionRegistry registry() {
        FoundryExtension mana = new FoundryExtension() {
            @Override
            public ApiVersion requiredApiVersion() {
                return FoundryApiV1.API_VERSION;
            }

            @Override
            public void register(ExtensionRegistrar registrar) {
                registrar.registerResourceType(type(MANA));
                registrar.registerResourceType(type(SPIRIT));
            }
        };
        ExtensionRegistry registry = ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(),
                new ExtensionProvider(mana, Optional.of("manamod"), "test.manamod.Extension")));
        if (!registry.diagnostics().isEmpty()) {
            throw new IllegalStateException("test addon did not register cleanly: " + registry.diagnostics());
        }
        return registry;
    }

    private static final ResourcePresentationAdapter BLUE = substance -> Component.literal("Mana");

    @GameTest(template = "empty_3x3x3")
    public static void theOwnerBindsAndOthersAreRefused(GameTestHelper helper) {
        McExtensionBindings bindings = new McExtensionBindings(registry());
        List<RegistrationResult> results = new ArrayList<>();
        List<ExtensionDispatch.Fault> faults = new ArrayList<>();
        bindings.run("manamod", r -> results.add(r.bindPresentation(MANA, BLUE)));
        bindings.run("othermod", r -> results.add(r.bindPresentation(SPIRIT, BLUE)));
        helper.assertTrue(results.get(0).accepted(), "the owner binds its own type");
        helper.assertTrue(results.get(1).code().equals(Optional.of("FA-API-010")), "another mod is refused: " + results.get(1));
        helper.assertTrue(bindings.presentation(MANA).isPresent() && bindings.presentation(SPIRIT).isEmpty(), "only the owner's binding is kept");
        helper.assertTrue(bindings.diagnostics().stream().anyMatch(d -> d.code().equals("FA-API-010")), "the refusal reaches the report");
        helper.assertTrue(faults.isEmpty(), "no faults: " + faults);
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void anExtensionThatThrowsKeepsNothing(GameTestHelper helper) {
        McExtensionBindings bindings = new McExtensionBindings(registry());
        List<ExtensionDispatch.Fault> faults = new ArrayList<>();
        boolean[] ran = {false};
        bindings.run("manamod", r -> {
            r.bindPresentation(MANA, BLUE);
            r.onClient(() -> ran[0] = true);
            throw new IllegalStateException("boom");
        });
        helper.assertTrue(bindings.presentation(MANA).isEmpty(), "the binding made before the throw is dropped");
        helper.assertTrue(bindings.diagnostics().stream().anyMatch(d -> d.code().equals("FA-API-006") && d.message().contains("boom")),
                "the throw is FA-API-006 in the report: " + bindings.diagnostics());
        bindings.runClientTasks(faults::add);
        helper.assertTrue(!ran[0], "its client task is dropped too");
        bindings.run("manamod", r -> r.bindPresentation(MANA, BLUE));
        helper.assertTrue(bindings.presentation(MANA).isPresent(), "a later, healthy call may bind the type");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void aKeptRegistrarCannotBindLater(GameTestHelper helper) {
        McExtensionBindings bindings = new McExtensionBindings(registry());
        AtomicReference<McExtensionRegistrar> kept = new AtomicReference<>();
        List<ExtensionDispatch.Fault> faults = new ArrayList<>();
        boolean[] ran = {false};
        bindings.run("manamod", r -> {
            kept.set(r);
            r.onClient(() -> ran[0] = true);
        });
        RegistrationResult late = kept.get().bindPresentation(MANA, BLUE);
        helper.assertTrue(late.code().equals(Optional.of("FA-API-004")), "a bind after the call returned is late: " + late);
        helper.assertTrue(bindings.presentation(MANA).isEmpty(), "the late binding is ignored");
        bindings.runClientTasks(faults::add);
        helper.assertTrue(ran[0], "the client task registered during the call runs");
        bindings.close();
        bindings.run("manamod", r -> r.bindConnector(SPIRIT, connections -> null));
        helper.assertTrue(bindings.connector(SPIRIT).isEmpty(), "nothing binds after the window closes");
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void compactAmountsCarryIntoTheNextUnit(GameTestHelper helper) {
        java.util.Map<Long, String> expected = new java.util.LinkedHashMap<>();
        expected.put(999L, "999");
        expected.put(1_500L, "1.5k");
        expected.put(9_950L, "10k");
        expected.put(12_345L, "12k");
        expected.put(999_499L, "999k");
        expected.put(999_950L, "1.0M");
        expected.put(Long.MAX_VALUE, "9.2E");
        expected.forEach((amount, text) -> {
            String shown = BLUE.compactAmount(amount).getString();
            helper.assertTrue(shown.equals(text), amount + " shows as " + shown + ", expected " + text);
        });
        helper.assertTrue(BLUE.exactAmount(1_500).getString().equals("1,500"), "exact amounts are grouped");
        helper.succeed();
    }
}
