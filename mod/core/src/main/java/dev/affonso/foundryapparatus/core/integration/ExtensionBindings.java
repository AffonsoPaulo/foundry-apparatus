package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.api.v1.RegistrationResult;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Bindings an addon attaches to the resource types it registered (spec 004 §3: how a type looks, how it connects to other
 * mods). Loader-neutral: the Minecraft-facing registrar stores its adapters here, so the rules are the same everywhere and
 * testable in {@code :core}.
 *
 * <p>Rules: only the mod that registered a type may bind it ({@code FA-API-010}, also for unknown types and for mods whose
 * extension failed); one binding per type and kind ({@code FA-API-003}); nothing after {@link #close()}
 * ({@code FA-API-004}). Rejected bindings are ignored; the diagnostics join the extension findings in the report.
 *
 * @param <T> what is bound (a presentation adapter, a connector bridge)
 */
public final class ExtensionBindings<T> {

    private final String kind;
    private final ExtensionRegistry registry;
    private final Map<Identifier, T> bound = new LinkedHashMap<>();
    private final Map<Identifier, String> boundBy = new LinkedHashMap<>();
    private final Set<ValidationDiagnostic> diagnostics = Collections.synchronizedSet(new LinkedHashSet<>());
    private volatile boolean closed;

    /**
     * @param kind what is bound, for messages ({@code presentation}, {@code connector})
     * @param registry the frozen registry that knows which mod registered each type
     */
    public ExtensionBindings(String kind, ExtensionRegistry registry) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    /**
     * Binds {@code value} to {@code type} for {@code owner}.
     *
     * @return {@link RegistrationResult#ACCEPTED}, or the rejection
     */
    public synchronized RegistrationResult bind(String owner, Identifier type, T value) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(type, "type");
        if (closed) {
            return reject(DiagnosticCodes.FA_API_004, Map.of("id", kind + " binding for " + type));
        }
        if (value == null) {
            return reject(DiagnosticCodes.FA_API_010, args(type, owner, "the binding is empty"));
        }
        if (registry.failedOwners().contains(owner)) {
            return reject(DiagnosticCodes.FA_API_010, args(type, owner, "its extension failed to register"));
        }
        Optional<String> typeOwner = registry.resourceTypeDefinition(type).isPresent() ? registry.owner(type) : Optional.empty();
        if (typeOwner.isEmpty()) {
            return reject(DiagnosticCodes.FA_API_010, args(type, owner, "no mod registered that resource type"));
        }
        if (!typeOwner.get().equals(owner)) {
            return reject(DiagnosticCodes.FA_API_010, args(type, owner, "it belongs to '" + typeOwner.get() + "'"));
        }
        if (bound.containsKey(type)) {
            return reject(DiagnosticCodes.FA_API_003,
                    Map.of("kind", kind + " binding", "id", type.toString(), "provider", owner, "previous", boundBy.get(type)));
        }
        bound.put(type, value);
        boundBy.put(type, owner);
        return RegistrationResult.ACCEPTED;
    }

    /**
     * Reports that {@code owner}'s binding extension threw ({@code FA-API-006}, as for a declarative extension); the caller
     * drops what that call bound.
     */
    public void reportCrash(String owner, String detail) {
        diagnostics.add(DiagnosticCatalog.bundled().create(DiagnosticCodes.FA_API_006, ExtensionRegistry.LOCATION,
                Map.of("mod", owner, "detail", detail)));
    }

    /** Reports a binding extension whose owner could not be told ({@code FA-API-005}); it is never run. */
    public void reportOrphan(String providerClassName) {
        diagnostics.add(DiagnosticCatalog.bundled().create(DiagnosticCodes.FA_API_005, ExtensionRegistry.LOCATION,
                Map.of("provider", providerClassName)));
    }

    /** Rejects a bind made after its registrar's call returned ({@code FA-API-004}). */
    public RegistrationResult rejectLate(Identifier type) {
        return reject(DiagnosticCodes.FA_API_004, Map.of("id", kind + " binding for " + type));
    }

    private static Map<String, String> args(Identifier type, String owner, String reason) {
        return Map.of("resourceType", type.toString(), "mod", owner, "reason", reason);
    }

    private RegistrationResult reject(String code, Map<String, ?> args) {
        diagnostics.add(DiagnosticCatalog.bundled().create(code, ExtensionRegistry.LOCATION, args));
        return RegistrationResult.rejected(code);
    }

    /** Drops a binding again (an extension that threw after binding keeps nothing). */
    public synchronized void remove(Identifier type) {
        bound.remove(type);
        boundBy.remove(type);
    }

    /** Ends the binding window; later binds are rejected with {@code FA-API-004}. */
    public void close() {
        closed = true;
    }

    /** Every binding, by resource type, in binding order. */
    public synchronized java.util.Map<Identifier, T> all() {
        return java.util.Collections.unmodifiableMap(new LinkedHashMap<>(bound));
    }

    /** The binding for a type, if its owner made one. */
    public synchronized Optional<T> get(Identifier type) {
        return Optional.ofNullable(bound.get(type));
    }

    /** Problems found while binding, each once. */
    public List<ValidationDiagnostic> diagnostics() {
        synchronized (diagnostics) {
            return List.copyOf(new ArrayList<>(diagnostics));
        }
    }
}
