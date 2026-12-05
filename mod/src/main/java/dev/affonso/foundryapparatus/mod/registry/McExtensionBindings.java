package dev.affonso.foundryapparatus.mod.registry;

import dev.affonso.foundryapparatus.api.v1.RegistrationResult;
import dev.affonso.foundryapparatus.api.v1.mc.ExternalConnectorBridge;
import dev.affonso.foundryapparatus.api.v1.mc.FoundryMcExtension;
import dev.affonso.foundryapparatus.api.v1.mc.McExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.mc.ResourcePresentationAdapter;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.ExtensionBindings;
import dev.affonso.foundryapparatus.core.integration.ExtensionDispatch;
import dev.affonso.foundryapparatus.core.integration.ExtensionRegistry;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The Minecraft-facing bindings of every addon (spec 004 §3), made once right after the extension registry froze. The rules
 * (owner, once per type, nothing late) live in {@link ExtensionBindings}; this class gives each {@link FoundryMcExtension} a
 * registrar for its own mod and keeps the client-only tasks for the physical client.
 */
public final class McExtensionBindings {

    private final ExtensionBindings<ResourcePresentationAdapter> presentations;
    private final ExtensionBindings<ExternalConnectorBridge> connectors;
    private final List<Map.Entry<String, Runnable>> clientTasks = new ArrayList<>();

    public McExtensionBindings(ExtensionRegistry frozen) {
        presentations = new ExtensionBindings<>("presentation", frozen);
        connectors = new ExtensionBindings<>("connector", frozen);
    }

    /**
     * Runs one mod's extension with a registrar for that mod. A throw discards everything it bound in this call and is
     * reported as {@code FA-API-006}, like a declarative extension that throws; the mod's resource types stay registered.
     */
    public void run(String owner, FoundryMcExtension extension) {
        List<Runnable> stagedTasks = new ArrayList<>();
        List<Identifier> boundPresentations = new ArrayList<>();
        List<Identifier> boundConnectors = new ArrayList<>();
        boolean[] open = {true};
        McExtensionRegistrar registrar = new McExtensionRegistrar() {
            @Override
            public RegistrationResult bindPresentation(Identifier resourceTypeId, ResourcePresentationAdapter adapter) {
                if (!open[0]) {
                    return presentations.rejectLate(resourceTypeId);
                }
                RegistrationResult result = presentations.bind(owner, resourceTypeId, adapter);
                if (result.accepted()) {
                    boundPresentations.add(resourceTypeId);
                }
                return result;
            }

            @Override
            public RegistrationResult bindConnector(Identifier resourceTypeId, ExternalConnectorBridge bridge) {
                if (!open[0]) {
                    return connectors.rejectLate(resourceTypeId);
                }
                RegistrationResult result = connectors.bind(owner, resourceTypeId, bridge);
                if (result.accepted()) {
                    boundConnectors.add(resourceTypeId);
                }
                return result;
            }

            @Override
            public void onClient(Runnable clientOnlyRegistration) {
                if (open[0] && clientOnlyRegistration != null) {
                    stagedTasks.add(clientOnlyRegistration);
                }
            }
        };
        try {
            extension.register(registrar);
        } catch (Throwable e) {
            boundPresentations.forEach(presentations::remove); // nothing this extension bound is kept
            boundConnectors.forEach(connectors::remove);
            presentations.reportCrash(owner, e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()));
            return;
        } finally {
            open[0] = false;
        }
        stagedTasks.forEach(task -> clientTasks.add(Map.entry(owner, task)));
    }

    /**
     * Runs every discovered binding extension: an owner-less one is reported and skipped ({@code FA-API-005}), one that could
     * not be created fails ({@code FA-API-006}), and one whose declarative extension failed is skipped (its types are
     * disabled, so there is nothing to bind).
     */
    public void runDiscovered(List<dev.affonso.foundryapparatus.core.integration.ExtensionDiscovery.Found<FoundryMcExtension>> found,
            java.util.Set<String> failedOwners) {
        List<dev.affonso.foundryapparatus.core.integration.ExtensionDiscovery.Found<FoundryMcExtension>> ordered = new ArrayList<>(found);
        ordered.sort(java.util.Comparator.comparing((dev.affonso.foundryapparatus.core.integration.ExtensionDiscovery.Found<FoundryMcExtension> f)
                -> f.owner().orElse("")).thenComparing(f -> f.className()));
        for (var f : ordered) {
            if (f.owner().isEmpty()) {
                presentations.reportOrphan(f.className());
            } else if (failedOwners.contains(f.owner().get())) {
                continue;
            } else if (f.instance().isEmpty()) {
                Throwable cause = f.failure().orElse(null);
                presentations.reportCrash(f.owner().get(), cause == null ? "could not be created"
                        : cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : ": " + cause.getMessage()));
            } else {
                run(f.owner().get(), f.instance().get());
            }
        }
    }

    /** Ends the binding window: later binds are rejected ({@code FA-API-004}). */
    public void close() {
        presentations.close();
        connectors.close();
    }

    public Optional<ResourcePresentationAdapter> presentation(Identifier resourceType) {
        return presentations.get(resourceType);
    }

    /** Every connector bound, by resource type (capabilities are registered from these). */
    public Map<Identifier, ExternalConnectorBridge> connectors() {
        return connectors.all();
    }

    public Optional<ExternalConnectorBridge> connector(Identifier resourceType) {
        return connectors.get(resourceType);
    }

    /** Runs the client-only tasks, each wrapped ({@code FA-API-009} through {@code faults}); call once, on the physical client only. */
    public void runClientTasks(Consumer<ExtensionDispatch.Fault> faults) {
        for (Map.Entry<String, Runnable> task : clientTasks) {
            try {
                task.getValue().run();
            } catch (Throwable e) {
                faults.accept(new ExtensionDispatch.Fault(task.getKey(), Identifier.of(task.getKey(), "client_setup"),
                        e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage())));
            }
        }
        clientTasks.clear();
    }

    /** Binding problems, for the report. */
    public List<ValidationDiagnostic> diagnostics() {
        List<ValidationDiagnostic> all = new ArrayList<>(presentations.diagnostics());
        all.addAll(connectors.diagnostics());
        return all;
    }
}
