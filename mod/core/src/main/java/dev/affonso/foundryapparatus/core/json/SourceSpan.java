package dev.affonso.foundryapparatus.core.json;

import java.util.Objects;

/**
 * Exact location of a node or field inside a source file.
 *
 * @param relativePath path relative to the pack root, always using {@code /} as separator
 * @param line 1-based line, or {@code 0} when the location has no textual position
 * @param column 1-based column counted in UTF-16 code units (a tab counts as 1), or {@code 0} when unknown
 * @param fieldPath JSON Pointer (RFC 6901) of the node, {@code ""} for the document root
 */
public record SourceSpan(String relativePath, int line, int column, String fieldPath) {

    public SourceSpan {
        Objects.requireNonNull(relativePath, "relativePath");
        Objects.requireNonNull(fieldPath, "fieldPath");
        if (line < 0 || column < 0) {
            throw new IllegalArgumentException("line and column must be >= 0");
        }
        relativePath = relativePath.replace('\\', '/');
    }

    /** A span that only identifies a file and a field, without a textual position. */
    public static SourceSpan of(String relativePath, String fieldPath) {
        return new SourceSpan(relativePath, 0, 0, fieldPath);
    }

    /** A span for the whole file. */
    public static SourceSpan file(String relativePath) {
        return new SourceSpan(relativePath, 0, 0, "");
    }

    /** Whether {@link #line()} and {@link #column()} carry a real position. */
    public boolean hasPosition() {
        return line > 0;
    }

    /** Same position, different field path. */
    public SourceSpan withFieldPath(String newFieldPath) {
        return new SourceSpan(relativePath, line, column, newFieldPath);
    }
}
