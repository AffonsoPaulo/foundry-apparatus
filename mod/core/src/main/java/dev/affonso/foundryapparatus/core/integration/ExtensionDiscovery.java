package dev.affonso.foundryapparatus.core.integration;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Turns {@link ServiceLoader} providers into extensions with an owner (spec 004 T006, research §2). Loader-neutral: the loader
 * passes the providers and how to find the mod that holds a class. One broken addon never hides the others:
 * <ul>
 *   <li>a service entry that can't be loaded becomes an extension without owner ({@code FA-API-005}, naming the error);</li>
 *   <li>an owner that can't be told (no mod, or a file with several mods) gives {@code FA-API-005};</li>
 *   <li>a constructor that throws becomes an extension that fails for its owner ({@code FA-API-006}), so its types are disabled
 *       like those of any failed extension.</li>
 * </ul>
 *
 * @param <T> the service ({@code FoundryExtension}, {@code FoundryMcExtension})
 */
public final class ExtensionDiscovery<T> {

    /** One provider, resolved: its owner and either the instance or why it could not be created. */
    public record Found<T>(Optional<String> owner, String className, Optional<T> instance, Optional<Throwable> failure) {
    }

    /** Most broken entries tolerated in one service file walk before giving up (a loader that keeps failing never loops). */
    static final int MAX_ERRORS = 256;

    private ExtensionDiscovery() {
    }

    /**
     * Walks the providers in the order given (the registry sorts them later).
     *
     * @param providers the service loader's providers
     * @param owner the mod that holds a provider class, empty when it can't be told
     * @param skip providers to leave out (Foundry's own, which runs explicitly)
     */
    public static <T> List<Found<T>> walk(Iterator<ServiceLoader.Provider<T>> providers, Function<Class<?>, Optional<String>> owner,
            Predicate<Class<?>> skip) {
        List<Found<T>> found = new ArrayList<>();
        int errors = 0;
        while (errors < MAX_ERRORS) {
            ServiceLoader.Provider<T> provider;
            try {
                if (!providers.hasNext()) {
                    break;
                }
                provider = providers.next();
            } catch (Throwable e) { // ServiceConfigurationError and anything a broken jar throws while loading the entry
                errors++;
                found.add(new Found<>(Optional.empty(), "a service entry that could not be loaded (" + describe(e) + ")",
                        Optional.empty(), Optional.of(e)));
                continue;
            }
            Class<?> type;
            try {
                type = provider.type();
            } catch (Throwable e) {
                errors++;
                found.add(new Found<>(Optional.empty(), "a provider whose class could not be loaded (" + describe(e) + ")",
                        Optional.empty(), Optional.of(e)));
                continue;
            }
            Optional<String> mod;
            try {
                if (skip.test(type)) {
                    continue;
                }
                mod = owner.apply(type);
            } catch (Throwable e) {
                mod = Optional.empty(); // the owner can't be told: FA-API-005, and the walk goes on
            }
            if (mod.isEmpty()) {
                found.add(new Found<>(Optional.empty(), type.getName(), Optional.empty(), Optional.empty()));
                continue; // FA-API-005: never instantiate an extension nobody owns
            }
            try {
                found.add(new Found<>(mod, type.getName(), Optional.of(provider.get()), Optional.empty()));
            } catch (Throwable e) {
                found.add(new Found<>(mod, type.getName(), Optional.empty(), Optional.of(e)));
            }
        }
        return found;
    }

    static String describe(Throwable e) {
        String message = e.getMessage();
        return e.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
    }
}
