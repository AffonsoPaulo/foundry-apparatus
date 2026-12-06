package dev.affonso.foundryapparatus.mod.compat;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.CustomActionFactory;
import dev.affonso.foundryapparatus.api.v1.CustomConditionFactory;
import dev.affonso.foundryapparatus.api.v1.CustomGuiWidgetFactory;
import dev.affonso.foundryapparatus.api.v1.CustomTriggerFactory;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.RegistrationResult;
import dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.BuiltInFoundryExtension;
import dev.affonso.foundryapparatus.core.integration.ExtensionProvider;
import dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor;
import dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor.ActivationPhase;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Activates Foundry's optional integration modules (spec 004 contract viewer-hud-script-bridges §5.1). A module whose target
 * mod is absent is skipped quietly ({@code FA-COMPAT-010}); one that fails to start is switched off alone
 * ({@code FA-COMPAT-011}); a target version outside the tested range warns ({@code FA-COMPAT-012}) and the module is tried
 * anyway.
 *
 * <p>Modules that add resource types or logic run inside the extension window as part of Foundry's own extension (owner
 * {@code foundry_apparatus}). Each registers into a buffer first and only a module that finished cleanly is passed on, so a
 * broken module never leaves half its content behind and never takes Foundry's own types down with it.
 */
public final class OptionalIntegrationBootstrap {

    /**
     * One optional module.
     *
     * @param moduleId e.g. {@code mekanism}
     * @param targetModId the mod it integrates with
     * @param phase when it activates
     * @param testedRange the target versions it was checked against, for messages
     * @param inTestedRange whether a detected version falls in {@code testedRange}
     * @param extension creates the module's extension (only called when the target is installed, so its classes load only then)
     */
    public record Module(String moduleId, String targetModId, ActivationPhase phase, String testedRange, Predicate<String> inTestedRange,
            Supplier<FoundryExtension> extension, Supplier<dev.affonso.foundryapparatus.api.v1.mc.FoundryMcExtension> bindings) {

        /** A module with no Minecraft-side bindings. */
        public Module(String moduleId, String targetModId, ActivationPhase phase, String testedRange, Predicate<String> inTestedRange,
                Supplier<FoundryExtension> extension) {
            this(moduleId, targetModId, phase, testedRange, inTestedRange, extension, null);
        }
    }

    /**
     * The modules that run inside the extension window. Each supplier names its classes only inside the lambda, so a
     * module's classes (and its target mod's) load only when the target is installed.
     */
    static final List<Module> EXTENSION_WINDOW_MODULES = List.of(
            new Module("mekanism", "mekanism", ActivationPhase.EXTENSION_WINDOW, "10.7.x", v -> v.startsWith("10.7."),
                    () -> new dev.affonso.foundryapparatus.compat.mekanism.MekanismChemicalType(),
                    () -> new dev.affonso.foundryapparatus.compat.mekanism.MekanismConnector()),
            new Module("ars_nouveau", "ars_nouveau", ActivationPhase.EXTENSION_WINDOW, "5.x", v -> v.startsWith("5."),
                    () -> new dev.affonso.foundryapparatus.compat.arsnouveau.ArsSourceType(),
                    () -> new dev.affonso.foundryapparatus.compat.arsnouveau.ArsSourceBridge()),
            // Create (spec 004 T046): recipe_import reads its processing recipes; no content of its own
            new Module("create", "create", ActivationPhase.EXTENSION_WINDOW, "6.0.x", v -> v.startsWith("6.0."),
                    () -> dev.affonso.foundryapparatus.compat.create.CreateRecipeImports.extension(),
                    () -> new dev.affonso.foundryapparatus.compat.create.CreateRecipeImports()),
            // Immersive Engineering (spec 004 T046): recipe_import reads its crusher; no content of its own
            new Module("immersiveengineering", "immersiveengineering", ActivationPhase.EXTENSION_WINDOW, "12.x", v -> v.startsWith("12."),
                    () -> dev.affonso.foundryapparatus.compat.immersiveengineering.ImmersiveRecipeImports.extension(),
                    () -> new dev.affonso.foundryapparatus.compat.immersiveengineering.ImmersiveRecipeImports()),
            // KubeJS hooks (spec 004 T022a): the startup scripts declare them; KubeJS ran them in its constructor already
            new Module("kubejs", "kubejs", ActivationPhase.EXTENSION_WINDOW, "2101.x", v -> v.startsWith("2101."),
                    () -> dev.affonso.foundryapparatus.compat.kubejs.KubeJSLogicHooks.extension()));

    private static volatile List<IntegrationModuleDescriptor> descriptors = List.of();

    private OptionalIntegrationBootstrap() {
    }

    /** The extension-window modules as extensions owned by Foundry, for the window to run after Foundry's own. */
    public static List<ExtensionProvider> extensionWindowProviders() {
        List<IntegrationModuleDescriptor> outcomes = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<ExtensionProvider> providers = providers(EXTENSION_WINDOW_MODULES, PlatformServices.get().loadedMods(), outcomes::add);
        descriptors = outcomes;
        return providers;
    }

    /**
     * Runs the Minecraft-side bindings of every extension-window module that came up active, as Foundry's own. A binding
     * that can't even be created (a missing class of a mismatched target version) switches only that binding off, reported
     * as {@code FA-API-006} like any binding extension that fails.
     */
    public static void runBindings(dev.affonso.foundryapparatus.mod.registry.McExtensionBindings bindings) {
        runBindings(EXTENSION_WINDOW_MODULES, descriptors, bindings);
    }

    static void runBindings(List<Module> modules, List<IntegrationModuleDescriptor> outcomes,
            dev.affonso.foundryapparatus.mod.registry.McExtensionBindings bindings) {
        for (Module module : modules) {
            boolean active = outcomes.stream().anyMatch(d -> d.moduleId().equals(module.moduleId())
                    && d.status() == dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor.IntegrationModuleStatus.ACTIVE);
            if (!active || module.bindings() == null) {
                continue;
            }
            dev.affonso.foundryapparatus.api.v1.mc.FoundryMcExtension made;
            try {
                made = module.bindings().get();
            } catch (Exception | LinkageError e) {
                made = registrar -> {
                    throw new IllegalStateException("integration " + module.moduleId() + " bindings could not be created: " + e);
                };
            }
            bindings.run(BuiltInFoundryExtension.OWNER, made);
        }
    }

    /**
     * Modules that start when their host mod calls Foundry (recipe viewers, the inspection HUD, script mods): they are
     * active whenever the host is installed.
     */
    record HostModule(String moduleId, String testedRange, Predicate<String> inTestedRange) {
    }

    static final List<HostModule> HOST_CALLBACK_MODULES = List.of(
            new HostModule("crafttweaker", "21.x", v -> v.startsWith("21.")),
            new HostModule("emi", "1.1.x", v -> v.startsWith("1.1.")),
            new HostModule("jade", "15.x", v -> v.startsWith("15.")),
            new HostModule("jei", "19.x", v -> v.startsWith("19.")));

    /** Every known module, extension-window and host-callback alike, by module id (for {@code /foundry integrations}). */
    public static List<IntegrationModuleDescriptor> allModules() {
        return allModules(descriptors(), PlatformServices.get().loadedMods());
    }

    public static List<IntegrationModuleDescriptor> allModules(List<IntegrationModuleDescriptor> window, Map<String, String> loadedMods) {
        List<IntegrationModuleDescriptor> all = new ArrayList<>(window);
        for (Module m : EXTENSION_WINDOW_MODULES) {
            if (window.stream().noneMatch(d -> d.moduleId().equals(m.moduleId())) && !loadedMods.containsKey(m.targetModId())) {
                all.add(IntegrationModuleDescriptor.absent(m.moduleId(), m.targetModId(), m.phase()));
            }
        }
        for (HostModule h : HOST_CALLBACK_MODULES) {
            String version = loadedMods.get(h.moduleId());
            all.add(version == null ? IntegrationModuleDescriptor.absent(h.moduleId(), h.moduleId(), ActivationPhase.HOST_CALLBACK)
                    : IntegrationModuleDescriptor.active(h.moduleId(), h.moduleId(), version, h.testedRange(), h.inTestedRange().test(version),
                            List.of(), List.of(), ActivationPhase.HOST_CALLBACK));
        }
        return all.stream().sorted(IntegrationModuleDescriptor.BY_MODULE).toList();
    }

    /** What happened to each module so far, in module order (for {@code /foundry integrations} and the report). */
    public static List<IntegrationModuleDescriptor> descriptors() {
        return descriptors.stream().sorted(IntegrationModuleDescriptor.BY_MODULE).toList();
    }

    /**
     * The providers for {@code modules}, given the loaded mods (id to version). Absent targets are recorded right away; the
     * others are recorded when the window runs them.
     */
    public static List<ExtensionProvider> providers(List<Module> modules, Map<String, String> loadedMods,
            Consumer<IntegrationModuleDescriptor> outcome) {
        List<ExtensionProvider> providers = new ArrayList<>();
        for (Module module : modules) {
            String version = loadedMods.get(module.targetModId());
            if (version == null) {
                outcome.accept(IntegrationModuleDescriptor.absent(module.moduleId(), module.targetModId(), module.phase()));
                continue;
            }
            providers.add(new ExtensionProvider(new Guarded(module, version, outcome), Optional.of(BuiltInFoundryExtension.OWNER),
                    OptionalIntegrationBootstrap.class.getName() + "$" + module.moduleId()));
        }
        return providers;
    }

    /** Runs one module into a buffer and replays it only if the module finished. */
    private record Guarded(Module module, String version, Consumer<IntegrationModuleDescriptor> outcome) implements FoundryExtension {

        @Override
        public ApiVersion requiredApiVersion() {
            return FoundryApiV1.API_VERSION;
        }

        @Override
        public void register(ExtensionRegistrar registrar) {
            boolean inRange;
            try {
                inRange = module.inTestedRange().test(version);
            } catch (Throwable e) {
                inRange = false;
            }
            Buffer buffer = new Buffer();
            try {
                module.extension().get().register(buffer);
            } catch (Throwable e) { // LinkageError from a changed target version included
                outcome.accept(IntegrationModuleDescriptor.failed(module.moduleId(), module.targetModId(), version, module.testedRange(),
                        inRange, e, module.phase()));
                return;
            }
            try {
                buffer.steps.forEach(step -> step.accept(registrar));
            } catch (Throwable e) {
                // the registry reads the module's objects again while replaying; rethrown so the registry drops the whole
                // module (it never marks Foundry's own namespace failed because of a module)
                outcome.accept(IntegrationModuleDescriptor.failed(module.moduleId(), module.targetModId(), version, module.testedRange(),
                        inRange, e, module.phase()));
                throw e;
            }
            outcome.accept(IntegrationModuleDescriptor.active(module.moduleId(), module.targetModId(), version, module.testedRange(), inRange,
                    buffer.types, buffer.words, module.phase()));
        }
    }

    /**
     * Collects a module's registrations to replay later. Its results are provisional ({@code ACCEPTED}); a registration the
     * registry then refuses is reported in the startup report like any other.
     */
    private static final class Buffer implements ExtensionRegistrar {

        final List<Consumer<ExtensionRegistrar>> steps = new ArrayList<>();
        final List<Identifier> types = new ArrayList<>();
        final List<Identifier> words = new ArrayList<>();

        @Override
        public String ownerModId() {
            return BuiltInFoundryExtension.OWNER;
        }

        @Override
        public RegistrationResult registerResourceType(ResourceTypeDefinition definition) {
            types.add(definition.id());
            steps.add(r -> r.registerResourceType(definition));
            return RegistrationResult.ACCEPTED;
        }

        @Override
        public RegistrationResult registerCondition(CustomConditionFactory factory) {
            words.add(factory.descriptor().id());
            steps.add(r -> r.registerCondition(factory));
            return RegistrationResult.ACCEPTED;
        }

        @Override
        public RegistrationResult registerTrigger(CustomTriggerFactory factory) {
            words.add(factory.descriptor().id());
            steps.add(r -> r.registerTrigger(factory));
            return RegistrationResult.ACCEPTED;
        }

        @Override
        public RegistrationResult registerAction(CustomActionFactory factory) {
            words.add(factory.descriptor().id());
            steps.add(r -> r.registerAction(factory));
            return RegistrationResult.ACCEPTED;
        }

        @Override
        public RegistrationResult registerGuiWidget(CustomGuiWidgetFactory factory) {
            words.add(factory.descriptor().id());
            steps.add(r -> r.registerGuiWidget(factory));
            return RegistrationResult.ACCEPTED;
        }
    }
}
