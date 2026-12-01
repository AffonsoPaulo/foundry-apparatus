package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Discovers the files of a {@code foundry_apparatus/} folder and rejects unsafe paths before anything is read.
 *
 * <ul>
 *   <li>Every path segment starting with {@code .} is skipped (never parsed, hashed or reported).</li>
 *   <li>The top-level {@code exports/} folder is output-only and never read.</li>
 *   <li>Symlinks resolving outside the root, or forming a cycle → {@code FA-SEC-001}.</li>
 *   <li>Invalid characters (backslash, control characters, {@code <>:"|?*}), trailing dot/space, or OS
 *       reserved names such as {@code CON} or {@code NUL} → {@code FA-SEC-002}.</li>
 *   <li>Paths that collide when letter case is ignored → {@code FA-SEC-003} on every file of the group.</li>
 *   <li>Files above {@code maxFileSizeBytes} → {@code FA-SYN-004}.</li>
 * </ul>
 * Accepted files are returned in ordinal order of their normalized relative path.
 */
public final class PathSecurityGuard {

    /** One accepted file. */
    public record PackFile(String relativePath, Path absolutePath, long size) {
    }

    /** Scan outcome: accepted files (sorted) and diagnostics. */
    public record ScanResult(List<PackFile> files, List<ValidationDiagnostic> diagnostics) {
        public ScanResult {
            files = List.copyOf(files);
            diagnostics = List.copyOf(diagnostics);
        }
    }

    private static final Pattern RESERVED_NAME =
            Pattern.compile("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?");
    private static final String FORBIDDEN_CHARS = "\\<>:\"|?*";
    private static final String OUTPUT_ONLY_FOLDER = "exports";

    private final DiagnosticCatalog catalog;
    private final DefensiveLimits limits;

    public PathSecurityGuard(DiagnosticCatalog catalog, DefensiveLimits limits) {
        this.catalog = catalog;
        this.limits = limits;
    }

    /** Whether a single path segment is safe; see the class description. */
    public static boolean isSafeSegment(String segment) {
        if (segment.isEmpty() || segment.endsWith(".") || segment.endsWith(" ")) {
            return false;
        }
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            if (c < 0x20 || c == 0x7F || FORBIDDEN_CHARS.indexOf(c) >= 0) {
                return false;
            }
        }
        return !RESERVED_NAME.matcher(segment).matches();
    }

    /** Scans {@code root}; a missing root yields an empty result. */
    public ScanResult scan(Path root) {
        List<ValidationDiagnostic> diagnostics = new ArrayList<>();
        Map<String, PackFile> accepted = new TreeMap<>();
        if (!Files.isDirectory(root)) {
            return new ScanResult(List.of(), List.of());
        }
        Path realRoot;
        try {
            realRoot = root.toRealPath();
        } catch (IOException e) {
            diagnostics.add(catalog.create(DiagnosticCodes.FA_SYN_006, new SourceSpan("", 1, 1, ""),
                    Map.of("detail", "the pack folder could not be read")));
            return new ScanResult(List.of(), diagnostics);
        }
        Deque<Path> realDirStack = new ArrayDeque<>();
        walk(root, "", realRoot, realDirStack, accepted, diagnostics);
        List<PackFile> files = rejectCaseCollisions(accepted, diagnostics);
        return new ScanResult(files, diagnostics);
    }

    private void walk(Path dir, String relativeDir, Path realRoot, Deque<Path> realDirStack,
            Map<String, PackFile> accepted, List<ValidationDiagnostic> diagnostics) {
        Path realDir;
        try {
            realDir = dir.toRealPath();
        } catch (IOException e) {
            diagnostics.add(unreadable(relativeDir));
            return;
        }
        realDirStack.push(realDir);
        List<Path> children = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            stream.forEach(children::add);
        } catch (IOException e) {
            diagnostics.add(unreadable(relativeDir));
            realDirStack.pop();
            return;
        }
        // Deterministic traversal regardless of the file system listing order.
        children.sort((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString()));
        for (Path child : children) {
            String name = child.getFileName().toString();
            if (name.startsWith(".")) {
                continue;
            }
            String relative = relativeDir.isEmpty() ? name : relativeDir + "/" + name;
            if (relativeDir.isEmpty() && name.equals(OUTPUT_ONLY_FOLDER)) {
                continue;
            }
            if (!isSafeSegment(name)) {
                diagnostics.add(catalog.create(DiagnosticCodes.FA_SEC_002, SourceSpan.file(relative),
                        Map.of("path", relative)));
                continue;
            }
            // Every entry is resolved, not only those reported as symbolic links: NTFS junctions and other
            // reparse points are not symlinks for java.nio but can still escape the root or form a cycle.
            Path real;
            try {
                real = child.toRealPath();
            } catch (IOException e) {
                // Dangling or circular link.
                diagnostics.add(catalog.create(DiagnosticCodes.FA_SEC_001, SourceSpan.file(relative),
                        Map.of("path", relative)));
                continue;
            }
            if (!real.startsWith(realRoot) || (Files.isDirectory(real) && realDirStack.contains(real))) {
                diagnostics.add(catalog.create(DiagnosticCodes.FA_SEC_001, SourceSpan.file(relative),
                        Map.of("path", relative)));
                continue;
            }
            if (Files.isDirectory(child)) {
                walk(child, relative, realRoot, realDirStack, accepted, diagnostics);
            } else if (Files.isRegularFile(child)) {
                long size;
                try {
                    size = Files.size(child);
                } catch (IOException e) {
                    diagnostics.add(unreadable(relative));
                    continue;
                }
                if (size > limits.maxFileSizeBytes()) {
                    diagnostics.add(catalog.create(DiagnosticCodes.FA_SYN_004, new SourceSpan(relative, 1, 1, ""),
                            Map.of("size", size, "limit", limits.maxFileSizeBytes())));
                    continue;
                }
                accepted.put(relative, new PackFile(relative, child, size));
            } else if (!Files.exists(child, LinkOption.NOFOLLOW_LINKS)) {
                diagnostics.add(unreadable(relative));
            }
        }
        realDirStack.pop();
    }

    /**
     * Groups paths that collide when letter case is ignored ({@link Locale#ROOT} lowercase). Returns, for every
     * colliding path, the first other path of its group in ordinal order; the result is sorted by path.
     */
    public static Map<String, String> caseCollisions(Collection<String> paths) {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String path : new TreeSet<>(paths)) {
            groups.computeIfAbsent(path.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(path);
        }
        Map<String, String> result = new TreeMap<>();
        for (List<String> group : groups.values()) {
            if (group.size() < 2) {
                continue;
            }
            for (String path : group) {
                result.put(path, group.stream().filter(p -> !p.equals(path)).findFirst().orElseThrow());
            }
        }
        return result;
    }

    private List<PackFile> rejectCaseCollisions(Map<String, PackFile> accepted, List<ValidationDiagnostic> diagnostics) {
        Map<String, String> collisions = caseCollisions(accepted.keySet());
        collisions.forEach((path, other) -> diagnostics.add(catalog.create(DiagnosticCodes.FA_SEC_003,
                SourceSpan.file(path), Map.of("path", path, "other", other))));
        return accepted.values().stream().filter(f -> !collisions.containsKey(f.relativePath())).toList();
    }

    private ValidationDiagnostic unreadable(String relative) {
        return catalog.create(DiagnosticCodes.FA_SYN_006, new SourceSpan(relative, 1, 1, ""),
                Map.of("detail", "the file or folder could not be read"));
    }
}
