package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.CustomActionFactory;
import dev.affonso.foundryapparatus.api.v1.CustomConditionFactory;
import dev.affonso.foundryapparatus.api.v1.CustomGuiWidgetFactory;
import dev.affonso.foundryapparatus.api.v1.CustomTriggerFactory;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.RegistrationResult;
import dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.api.ResourceTypeRegistry;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.VocabularyDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyRegistry;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Resource types and vocabulary contributed by extensions, built-in content included (spec 004 FR-001–FR-005). The
 * registration window opens once, before validation pass 1 of the startup load: extensions run in
 * {@code (ownerModId, providerClassName)} order, each into its own staging area that is kept only if {@code register}
 * returns normally; then the registry is frozen and only read-only views remain. Every refusal is an {@code FA-API-*}
 * diagnostic. Pure {@code :core}, deterministic on every OS.
 */
public final class ExtensionRegistry {

    /** Where extension diagnostics point: they come from mods, not from a pack file. */
    public static final SourceSpan LOCATION = SourceSpan.file("<extensions>");

    /** Foundry's own extension first, then by owner and class name: the same order on every machine, whatever discovery returns. */
    private static final Comparator<ExtensionProvider> ORDER = Comparator
            .comparing((ExtensionProvider p) -> !isBuiltIn(p.providerClassName()))
            .thenComparing((ExtensionProvider p) -> p.ownerModId().orElse(""))
            .thenComparing(ExtensionProvider::providerClassName);

    private final java.util.Set<String> failedOwners;
    private final List<ExtensionSummary> summaries;

    /**
     * What one mod's extensions did in the window (spec 004 T027a, for {@code /foundry integrations}).
     *
     * @param ownerModId the mod
     * @param requiredApiVersion the API version it asked for, or {@code ?} when it couldn't even say
     * @param accepted registrations that joined the registry
     * @param rejected registrations refused one by one inside the window (wrong namespace, duplicate, malformed); calls made
     *        after the window closed are reported as {@code FA-API-004} but not counted here
     * @param failed whether the whole extension was switched off (it threw, or needs a newer API)
     */
    public record ExtensionSummary(String ownerModId, String requiredApiVersion, int accepted, int rejected, boolean failed) {
    }
    private final ResourceTypeRegistry resourceTypes;
    private final VocabularyRegistry vocabulary;
    private final Map<Identifier, String> owners;
    private final Map<Identifier, ResourceTypeDefinition> typeDefinitions;
    private final Map<Identifier, CustomConditionFactory> conditions;
    private final Map<Identifier, CustomActionFactory> actions;
    private final List<ValidationDiagnostic> diagnostics;
    private final AtomicBoolean frozen;
    private final DiagnosticCatalog catalog;

    private ExtensionRegistry(Window window) {
        this.failedOwners = java.util.Set.copyOf(window.failedOwners);
        this.summaries = window.summaries.values().stream().map(s -> new ExtensionSummary(s.owner, s.required, s.accepted, s.rejected,
                s.failed)).toList();
        this.resourceTypes = ResourceTypeRegistry.of(window.types.values().stream().map(t -> t.descriptor).toList())
                .withUnavailableNamespaces(failedOwners);
        List<VocabularyDescriptor> words = new ArrayList<>();
        window.words.values().forEach(w -> words.add(w.descriptor));
        this.vocabulary = VocabularyRegistry.of(words).withUnavailableNamespaces(failedOwners);
        Map<Identifier, String> o = new TreeMap<>();
        Map<Identifier, ResourceTypeDefinition> defs = new TreeMap<>();
        window.types.forEach((id, t) -> {
            o.put(id, t.owner);
            defs.put(id, t.definition);
        });
        Map<Identifier, CustomConditionFactory> c = new TreeMap<>();
        Map<Identifier, CustomActionFactory> a = new TreeMap<>();
        window.words.forEach((key, w) -> {
            o.putIfAbsent(w.descriptor.id(), w.owner);
            if (w.builtIn) {
                return; // run by the core itself, not dispatched as addon code
            }
            if (w.factory instanceof CustomConditionFactory f) {
                c.put(w.descriptor.id(), f);
            } else if (w.factory instanceof CustomActionFactory f) {
                a.put(w.descriptor.id(), f);
            }
        });
        this.owners = Collections.unmodifiableMap(o);
        this.typeDefinitions = Collections.unmodifiableMap(defs);
        this.conditions = Collections.unmodifiableMap(c);
        this.actions = Collections.unmodifiableMap(a);
        this.diagnostics = window.diagnostics;
        this.frozen = window.frozen;
        this.catalog = window.catalog;
    }

    /**
     * Opens the window, runs every extension (the built-in one included by the caller) and freezes the result.
     *
     * @param providers the discovered extensions, in any order
     * @return the frozen registry
     */
    public static ExtensionRegistry freeze(List<ExtensionProvider> providers) {
        Window window = new Window(DiagnosticCatalog.bundled());
        List<ExtensionProvider> ordered = new ArrayList<>(providers);
        ordered.sort(ORDER);
        for (ExtensionProvider provider : ordered) {
            window.run(provider);
        }
        window.frozen.set(true);
        return new ExtensionRegistry(window);
    }

    /** The built-in extension only (the base resource types and the built-in vocabulary). */
    public static ExtensionRegistry builtIn() {
        return freeze(List.of(BuiltInFoundryExtension.provider()));
    }

    public ResourceTypeRegistry resourceTypes() {
        return resourceTypes;
    }

    public VocabularyRegistry vocabulary() {
        return vocabulary;
    }

    /** The mod that registered a resource type or vocabulary id. */
    public Optional<String> owner(Identifier id) {
        return Optional.ofNullable(owners.get(id));
    }

    /** The definition behind a resource type, for its storage factory and codec. */
    public Optional<ResourceTypeDefinition> resourceTypeDefinition(Identifier id) {
        return Optional.ofNullable(typeDefinitions.get(id));
    }

    /** A condition run as extension code: an addon's, or one of Foundry's optional integration modules (the built-in ones are evaluated by the core and not listed). */
    public Optional<CustomConditionFactory> customCondition(Identifier id) {
        return Optional.ofNullable(conditions.get(id));
    }

    /** An action run as extension code: an addon's, or one of Foundry's optional integration modules (the built-in ones are run by the core and not listed). */
    public Optional<CustomActionFactory> customAction(Identifier id) {
        return Optional.ofNullable(actions.get(id));
    }

    /** Every refusal so far, in order; registrations attempted after the freeze are appended ({@code FA-API-004}). */
    public List<ValidationDiagnostic> diagnostics() {
        return List.copyOf(diagnostics);
    }

    /** The diagnostics as one-line messages, for the log. */
    public List<String> problems() {
        return diagnostics().stream().map(d -> d.code() + " " + d.message()).toList();
    }

    /** Mods whose extension was rejected whole ({@code FA-API-001}, {@code FA-API-006}). */
    /** What each mod other than Foundry registered, by mod id. */
    public List<ExtensionSummary> extensionSummaries() {
        return summaries;
    }

    public java.util.Set<String> failedOwners() {
        return failedOwners;
    }

    /** Whether the window is closed. Always {@code true} once {@link #freeze} returned. */
    public boolean frozen() {
        return frozen.get();
    }

    DiagnosticCatalog catalog() {
        return catalog;
    }

    // ------------------------------------------------------------------------------------------ registration window

    private record Type(String owner, ResourceTypeDefinition definition, ResourceTypeDescriptor descriptor) {
    }

    /** Words the core runs itself: only Foundry's built-in extension, never its optional integration modules. */
    private static boolean isBuiltIn(String providerName) {
        return BuiltInFoundryExtension.class.getName().equals(providerName);
    }

    private record Word(String owner, VocabularyDescriptor descriptor, Object factory, boolean builtIn) {
    }

    private static final class Window {
        final DiagnosticCatalog catalog;
        final Map<Identifier, Type> types = new LinkedHashMap<>();
        /** Keyed by kind and id: a condition and an action may share an id. */
        final Map<String, Word> words = new LinkedHashMap<>();
        final List<ValidationDiagnostic> diagnostics = new CopyOnWriteArrayList<>();
        /** Identical findings are kept once: an addon retrying a late call every tick must not grow the list. */
        final java.util.Set<ValidationDiagnostic> seen = java.util.concurrent.ConcurrentHashMap.newKeySet();
        final AtomicBoolean frozen = new AtomicBoolean();
        /** Who registered each key first, for FA-API-003. */
        final Map<String, String> providerOf = new LinkedHashMap<>();
        /** Owners already told they use a deprecated element: {@code FA-API-008} is reported once per owner. */
        final java.util.Set<String> deprecationReported = new java.util.HashSet<>();
        final java.util.Set<String> failedOwners = new java.util.TreeSet<>();
        /** Per third-party owner, for {@link #extensionSummaries()}. */
        final Map<String, Tally> summaries = new TreeMap<>();

        static final class Tally {
            final String owner;
            String required = "?";
            int accepted;
            int rejected;
            boolean failed;

            Tally(String owner) {
                this.owner = owner;
            }
        }

        Tally tally(String owner, String providerName) {
            return isBuiltIn(providerName) || BuiltInFoundryExtension.OWNER.equals(owner) ? new Tally(owner)
                    : summaries.computeIfAbsent(owner, Tally::new);
        }

        Window(DiagnosticCatalog catalog) {
            this.catalog = catalog;
        }

        void report(String code, Map<String, ?> args) {
            ValidationDiagnostic d = catalog.create(code, LOCATION, args);
            if (seen.add(d)) {
                diagnostics.add(d);
            }
        }

        void run(ExtensionProvider provider) {
            String name = provider.providerClassName();
            if (provider.ownerModId().isEmpty() || provider.ownerModId().get().isBlank()) {
                report(DiagnosticCodes.FA_API_005, Map.of("provider", name));
                return;
            }
            String owner = provider.ownerModId().get();
            Tally tally = tally(owner, name);
            ApiVersion required;
            try {
                required = provider.extension().requiredApiVersion();
            } catch (Throwable e) { // an addon's StackOverflowError or AssertionError must not stop the game either
                tally.failed = true;
                fail(owner, name);
                report(DiagnosticCodes.FA_API_006, Map.of("mod", owner, "detail", describe(e)));
                return;
            }
            tally.required = String.valueOf(required);
            if (required == null || !required.runsOn(FoundryApiV1.API_VERSION)) {
                tally.failed = true;
                fail(owner, name);
                report(DiagnosticCodes.FA_API_001, Map.of("mod", owner, "required", String.valueOf(required),
                        "provided", FoundryApiV1.API_VERSION.toString()));
                return;
            }
            Staging staging = new Staging(this, owner, name);
            try {
                provider.extension().register(staging);
            } catch (Throwable e) {
                // the extension's own refusals stay in the report; what it staged is dropped
                staging.closed = true;
                tally.failed = true;
                tally.rejected += staging.rejected;
                fail(owner, name);
                report(DiagnosticCodes.FA_API_006, Map.of("mod", owner, "detail", describe(e)));
                return;
            }
            staging.closed = true;
            tally.accepted += staging.types.size() + staging.words.size();
            tally.rejected += staging.rejected;
            staging.types.forEach(types::put);
            staging.words.forEach(words::put);
            staging.claims.forEach(providerOf::put);
        }

        /**
         * Marks an owner's types and words unavailable. Never Foundry's own namespace because of one of its optional
         * integration modules: a broken module loses only what it registered, never the built-in types.
         */
        private void fail(String owner, String providerName) {
            if (!BuiltInFoundryExtension.OWNER.equals(owner) || isBuiltIn(providerName)) {
                failedOwners.add(owner);
            }
        }

        private static String describe(Throwable e) {
            String message = e.getMessage();
            return e.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
        }
    }

    /**
     * Reports that {@code registrar}'s owner used a deprecated API element ({@code FA-API-008}, once per owner). Every
     * deprecated {@link ExtensionRegistrar} method calls this before doing its work; nothing in API v1 is deprecated yet.
     */
    static void reportDeprecatedUse(ExtensionRegistrar registrar, String element, String replacement) {
        if (registrar instanceof Staging staging) {
            staging.deprecated(element, replacement);
        }
    }

    /** One extension's registrar: it stages, and its content joins the registry only if {@code register} returns. */
    private static final class Staging implements ExtensionRegistrar {
        final Window window;
        final String owner;
        final String providerName;
        final Map<Identifier, Type> types = new LinkedHashMap<>();
        final Map<String, Word> words = new LinkedHashMap<>();
        final Map<String, String> claims = new LinkedHashMap<>();
        volatile boolean closed;
        int rejected;

        Staging(Window window, String owner, String providerName) {
            this.window = window;
            this.owner = owner;
            this.providerName = providerName;
        }

        @Override
        public String ownerModId() {
            return owner;
        }

        /** The first use of a deprecated element by this registrar's owner reports {@code FA-API-008}; later uses don't. */
        void deprecated(String element, String replacement) {
            synchronized (window) {
                if (window.deprecationReported.add(owner)) {
                    // the message has no owner field: name the mod with the element, so two mods are two findings
                    window.report(DiagnosticCodes.FA_API_008, Map.of("element", element + " (used by " + owner + ")", "replacement", replacement));
                }
            }
        }

        @Override
        public RegistrationResult registerResourceType(ResourceTypeDefinition definition) {
            Identifier id = definition == null ? null : definition.id();
            Optional<RegistrationResult> refused = check("resource type", id);
            if (refused.isPresent()) {
                return refused.get();
            }
            ResourceTypeDescriptor d = definition.descriptor();
            if (d == null || !id.equals(d.id())) {
                return malformed(id, "its descriptor must carry the same id");
            }
            if (definition.storageFactory() == null || definition.codec() == null
                    || definition.storageFactory().isPresent() != definition.codec().isPresent()) {
                return malformed(id, "a storage factory and a codec go together");
            }
            if (definition.storageFactory().isEmpty() && !isBuiltIn(providerName)) {
                return malformed(id, "an addon resource type needs a storage factory and a codec");
            }
            ResourceTypeDescriptor stamped = new ResourceTypeDescriptor(d.id(), d.authoringUnit(), d.supportsTags(),
                    d.supportsProbability(), d.parameterSchema(), d.optionalExternal(), owner);
            types.put(id, new Type(owner, definition, stamped));
            claims.put("resource type " + id, providerName);
            return RegistrationResult.ACCEPTED;
        }

        @Override
        public RegistrationResult registerCondition(CustomConditionFactory factory) {
            return word(factory == null ? null : factory.descriptor(), factory);
        }

        @Override
        public RegistrationResult registerTrigger(CustomTriggerFactory factory) {
            return word(factory == null ? null : factory.descriptor(), factory);
        }

        @Override
        public RegistrationResult registerAction(CustomActionFactory factory) {
            return word(factory == null ? null : factory.descriptor(), factory);
        }

        @Override
        public RegistrationResult registerGuiWidget(CustomGuiWidgetFactory factory) {
            return word(factory == null ? null : factory.descriptor(), factory);
        }

        private RegistrationResult word(VocabularyDescriptor descriptor, Object factory) {
            if (factory != null && descriptor == null) {
                return malformed(null, "the factory has no descriptor");
            }
            String kind = descriptor == null ? "vocabulary" : descriptor.kindName();
            Identifier id = descriptor == null ? null : descriptor.id();
            Optional<RegistrationResult> refused = check(kind, id);
            if (refused.isPresent()) {
                return refused.get();
            }
            words.put(kind + " " + id, new Word(owner, descriptor, factory, isBuiltIn(providerName)));
            claims.put(kind + " " + id, providerName);
            return RegistrationResult.ACCEPTED;
        }

        /** The checks every registration goes through: window open, well-formed id, owner's namespace, no duplicate. */
        private Optional<RegistrationResult> check(String kind, Identifier id) {
            if (closed || window.frozen.get()) {
                rejected++;
                window.report(DiagnosticCodes.FA_API_004, Map.of("id", id == null ? "?" : id.toString()));
                return Optional.of(RegistrationResult.rejected(DiagnosticCodes.FA_API_004));
            }
            if (id == null) {
                return Optional.of(malformed(null, "it has no id"));
            }
            if (!id.namespace().equals(owner)) {
                rejected++;
                window.report(DiagnosticCodes.FA_API_002, Map.of("id", id.toString(), "mod", owner));
                return Optional.of(RegistrationResult.rejected(DiagnosticCodes.FA_API_002));
            }
            String key = kind + " " + id;
            String previous = claims.containsKey(key) ? providerName : window.providerOf.get(key);
            if (previous != null) {
                rejected++;
                window.report(DiagnosticCodes.FA_API_003, Map.of("kind", kind, "id", id.toString(), "provider", providerName,
                        "previous", previous));
                return Optional.of(RegistrationResult.rejected(DiagnosticCodes.FA_API_003));
            }
            return Optional.empty();
        }

        private RegistrationResult malformed(Identifier id, String detail) {
            rejected++;
            window.report(DiagnosticCodes.FA_API_007, Map.of("id", id == null ? "?" : id.toString(), "detail", detail));
            return RegistrationResult.rejected(DiagnosticCodes.FA_API_007);
        }
    }
}
