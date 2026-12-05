package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Spec 004 T006: discovered providers become owned extensions, and one broken addon never hides another. */
class ExtensionDiscoveryTest {

    /** Stand-in classes, one per fake mod (the owner lookup maps each class to its mod). */
    static final class ManaExtension {
    }

    static final class OrphanExtension {
    }

    static final class BrokenExtension {
    }

    static final class FoundryOwn {
    }

    private static final Map<Class<?>, String> OWNERS = Map.of(ManaExtension.class, "manamod", BrokenExtension.class, "brokenmod",
            FoundryOwn.class, "foundry_apparatus");

    private static ServiceLoader.Provider<FoundryExtension> provider(Class<?> type, Supplier<FoundryExtension> create, AtomicInteger created) {
        return new ServiceLoader.Provider<>() {
            @Override
            public Class<? extends FoundryExtension> type() {
                @SuppressWarnings("unchecked")
                Class<? extends FoundryExtension> t = (Class<? extends FoundryExtension>) (Class<?>) type;
                return t;
            }

            @Override
            public FoundryExtension get() {
                created.incrementAndGet();
                return create.get();
            }
        };
    }

    /** Iterates the given steps; a step that is a Throwable is thrown from next(). */
    private static Iterator<ServiceLoader.Provider<FoundryExtension>> steps(List<Object> steps) {
        Iterator<Object> it = steps.iterator();
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return it.hasNext();
            }

            @Override
            @SuppressWarnings("unchecked")
            public ServiceLoader.Provider<FoundryExtension> next() {
                Object step = it.next();
                if (step instanceof Error e) {
                    throw e;
                }
                return (ServiceLoader.Provider<FoundryExtension>) step;
            }
        };
    }

    private static List<ExtensionDiscovery.Found<FoundryExtension>> walk(List<Object> steps) {
        return ExtensionDiscovery.walk(steps(steps), c -> Optional.ofNullable(OWNERS.get(c)), c -> c == FoundryOwn.class);
    }

    private static List<String> codes(ExtensionRegistry registry) {
        return registry.diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    @Test
    void aWorkingAddonIsFoundWithItsOwnerAndRuns() {
        AtomicInteger created = new AtomicInteger();
        var found = walk(List.of(provider(ManaExtension.class, () -> ExtensionRegistryGovernanceTest.addon("manamod",
                r -> r.registerResourceType(ExtensionRegistryGovernanceTest.type("manamod:mana"))).extension(), created)));
        assertEquals(1, found.size());
        assertEquals(Optional.of("manamod"), found.get(0).owner());
        ExtensionRegistry registry = ExtensionRegistry.freeze(withBuiltIn(found));
        assertEquals(List.of(), codes(registry));
        assertEquals(Optional.of("manamod"), registry.owner(Identifier.parse("manamod:mana")));
    }

    @Test
    void aBrokenEntryIsReportedAndTheNextAddonStillLoads() {
        AtomicInteger created = new AtomicInteger();
        var found = walk(List.of(new ServiceConfigurationError("Provider com.example.Missing not found"),
                provider(ManaExtension.class, () -> ExtensionRegistryGovernanceTest.addon("manamod", r -> {
                }).extension(), created)));
        assertEquals(2, found.size());
        ExtensionRegistry registry = ExtensionRegistry.freeze(withBuiltIn(found));
        assertEquals(List.of("FA-API-005"), codes(registry));
        assertTrue(registry.diagnostics().get(0).message().contains("com.example.Missing"), registry.diagnostics().get(0).message());
        assertEquals(1, created.get(), "the healthy addon after the broken entry was created");
    }

    @Test
    void anExtensionWithoutAnOwnerIsNeverCreated() {
        AtomicInteger created = new AtomicInteger();
        var found = walk(List.of(provider(OrphanExtension.class, () -> {
            throw new AssertionError("must not be created");
        }, created)));
        assertEquals(0, created.get());
        ExtensionRegistry registry = ExtensionRegistry.freeze(withBuiltIn(found));
        assertEquals(List.of("FA-API-005"), codes(registry));
        assertTrue(registry.diagnostics().get(0).message().contains(OrphanExtension.class.getName()));
    }

    @Test
    void aConstructorThatThrowsFailsItsOwner() {
        AtomicInteger created = new AtomicInteger();
        var found = walk(List.of(provider(BrokenExtension.class, () -> {
            throw new NoClassDefFoundError("mekanism/api/chemical/Chemical");
        }, created)));
        ExtensionRegistry registry = ExtensionRegistry.freeze(withBuiltIn(found));
        assertEquals(List.of("FA-API-006"), codes(registry));
        assertTrue(registry.diagnostics().get(0).message().contains("NoClassDefFoundError: mekanism/api/chemical/Chemical"),
                registry.diagnostics().get(0).message());
        assertTrue(registry.failedOwners().contains("brokenmod"), "its types are disabled like any failed extension");
    }

    @Test
    void foundrysOwnProviderIsSkippedAndAFailingLoaderNeverLoops() {
        AtomicInteger created = new AtomicInteger();
        assertEquals(List.of(), walk(List.of(provider(FoundryOwn.class, () -> null, created))));
        Iterator<ServiceLoader.Provider<FoundryExtension>> forever = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public ServiceLoader.Provider<FoundryExtension> next() {
                throw new ServiceConfigurationError("broken jar");
            }
        };
        var found = ExtensionDiscovery.walk(forever, c -> Optional.empty(), c -> false);
        assertEquals(ExtensionDiscovery.MAX_ERRORS, found.size());
    }

    @Test
    void foundryRunsFirstWhateverTheDiscoveryOrder() {
        List<String> ran = new ArrayList<>();
        ExtensionProvider early = ExtensionRegistryGovernanceTest.addon("aaa_mod", r -> ran.add("aaa_mod"));
        ExtensionProvider builtIn = new ExtensionProvider(new FoundryExtension() {
            @Override
            public dev.affonso.foundryapparatus.api.v1.ApiVersion requiredApiVersion() {
                return dev.affonso.foundryapparatus.api.v1.FoundryApiV1.API_VERSION;
            }

            @Override
            public void register(dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar registrar) {
                ran.add("foundry_apparatus");
            }
        }, Optional.of("foundry_apparatus"), BuiltInFoundryExtension.class.getName());
        ExtensionRegistry.freeze(List.of(early, builtIn));
        assertEquals(List.of("foundry_apparatus", "aaa_mod"), ran);
    }

    /** The JDK's own ServiceLoader keeps going after an entry naming a missing class (not just the fake iterator above). */
    @Test
    void aRealServiceLoaderGoesOnAfterABrokenEntry(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path services = dir.resolve("META-INF/services");
        java.nio.file.Files.createDirectories(services);
        java.nio.file.Files.writeString(services.resolve(FoundryExtension.class.getName()),
                "com.example.MissingExtension" + System.lineSeparator() + RealServiceLoaderTestExtension.class.getName() + System.lineSeparator());
        try (java.net.URLClassLoader loader = new java.net.URLClassLoader(new java.net.URL[] {dir.toUri().toURL()},
                getClass().getClassLoader())) {
            var found = ExtensionDiscovery.walk(ServiceLoader.load(FoundryExtension.class, loader).stream().iterator(),
                    c -> Optional.of("realmod"), c -> false);
            assertEquals(2, found.size(), found::toString);
            assertTrue(found.get(0).owner().isEmpty() && found.get(0).className().contains("MissingExtension"), found::toString);
            assertEquals(Optional.of("realmod"), found.get(1).owner());
            assertTrue(found.get(1).instance().orElseThrow() instanceof RealServiceLoaderTestExtension);
        }
    }

    @Test
    void anOwnerLookupThatThrowsMeansNoOwner() {
        AtomicInteger created = new AtomicInteger();
        var found = ExtensionDiscovery.walk(steps(List.of(provider(ManaExtension.class, () -> null, created))), c -> {
            throw new IllegalStateException("mod list not ready");
        }, c -> false);
        assertEquals(Optional.empty(), found.get(0).owner());
        assertEquals(0, created.get(), "never created without an owner");
    }

    private static List<ExtensionProvider> withBuiltIn(List<ExtensionDiscovery.Found<FoundryExtension>> found) {
        List<ExtensionProvider> all = new ArrayList<>(List.of(BuiltInFoundryExtension.provider()));
        found.forEach(f -> all.add(ExtensionProvider.from(f)));
        return all;
    }
}
