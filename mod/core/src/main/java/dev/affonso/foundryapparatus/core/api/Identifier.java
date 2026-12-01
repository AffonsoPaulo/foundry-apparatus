package dev.affonso.foundryapparatus.core.api;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Canonical {@code namespace:path} identifier.
 *
 * <p>Namespace: {@code ^[a-z0-9_.-]+$}. Path: {@code ^[a-z0-9_./-]+$} without {@code ..}, {@code //}, or a
 * leading/trailing {@code /}. Ordering is ordinal over {@link #toString()}, which is deterministic across
 * platforms.
 */
public record Identifier(String namespace, String path) implements Comparable<Identifier> {

    /** Namespaces that pack definitions cannot declare (referencing them is allowed). */
    public static final Set<String> RESERVED_NAMESPACES = Set.of("minecraft", "foundry_apparatus", "c", "neoforge", "fabric");

    /** Namespace applied to bare names in open-vocabulary {@code type} fields. */
    public static final String DEFAULT_VOCABULARY_NAMESPACE = "foundry_apparatus";

    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern PATH = Pattern.compile("[a-z0-9_./-]+");
    private static final Pattern BARE_NAME = Pattern.compile("[a-z0-9_]+");

    public Identifier {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (!isValidNamespace(namespace) || !isValidPath(path)) {
            throw new IllegalArgumentException("Invalid identifier: " + namespace + ":" + path);
        }
    }

    public static boolean isValidNamespace(String namespace) {
        return NAMESPACE.matcher(namespace).matches();
    }

    public static boolean isValidPath(String path) {
        return PATH.matcher(path).matches()
                && !path.contains("..")
                && !path.contains("//")
                && !path.startsWith("/")
                && !path.endsWith("/");
    }

    /** Parses {@code namespace:path}; returns empty when the text is not a valid identifier. */
    public static Optional<Identifier> tryParse(String text) {
        int colon = text.indexOf(':');
        if (colon <= 0 || colon != text.lastIndexOf(':')) {
            return Optional.empty();
        }
        String namespace = text.substring(0, colon);
        String path = text.substring(colon + 1);
        if (!isValidNamespace(namespace) || !isValidPath(path)) {
            return Optional.empty();
        }
        return Optional.of(new Identifier(namespace, path));
    }

    /**
     * Parses an open-vocabulary {@code type}: a full identifier, or a bare {@code [a-z0-9_]+} name resolved to
     * the {@value #DEFAULT_VOCABULARY_NAMESPACE} namespace.
     */
    public static Optional<Identifier> tryParseVocabularyType(String text) {
        if (BARE_NAME.matcher(text).matches()) {
            return Optional.of(new Identifier(DEFAULT_VOCABULARY_NAMESPACE, text));
        }
        return tryParse(text);
    }

    /** Parses {@code namespace:path} or throws {@link IllegalArgumentException}. */
    public static Identifier parse(String text) {
        return tryParse(text).orElseThrow(() -> new IllegalArgumentException("Invalid identifier: " + text));
    }

    public static Identifier of(String namespace, String path) {
        return new Identifier(namespace, path);
    }

    public boolean isReservedNamespace() {
        return RESERVED_NAMESPACES.contains(namespace);
    }

    /** Last segment of the path ({@code mypack:machines/furnace} → {@code furnace}). */
    public String lastPathSegment() {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    @Override
    public int compareTo(Identifier other) {
        return toString().compareTo(other.toString());
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}
