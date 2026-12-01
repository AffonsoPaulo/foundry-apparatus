package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.StartupEntry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Single-pass file reader with an incremental cache keyed by {@code path + size + mtime + sha256}.
 *
 * <p>A file whose size and modification time did not change is reused without being read. A file that was
 * touched but whose content hash is unchanged reuses its parse result. Only definition files keep their parse
 * result; assets keep hashes only (no binary retention).
 */
public final class IncrementalPackCache {

    /**
     * One cached file.
     *
     * @param normalizedSha256 SHA-256 of the content with BOM removed and CRLF normalized (text files) or of the raw
     *     bytes (binary assets)
     * @param parsed parse result for definition files, empty for assets
     * @param asset inspection of a file under {@code assets/}, empty for definitions
     */
    public record CachedFile(String relativePath, long size, long mtime, String sha256, String normalizedSha256,
            Optional<JsoncParser.ParseResult> parsed, Optional<AssetContent> asset) {
    }

    /** Outcome of {@link #read}: the entry, whether it was reused, or the read failure. */
    public record ReadResult(Optional<CachedFile> file, boolean reused) {
    }

    private final Map<String, CachedFile> entries = new HashMap<>();

    /**
     * Reads (or reuses) a file.
     *
     * @param parse whether the file is a definition to parse (otherwise only hashed)
     * @return an empty file when the file cannot be read
     */
    public ReadResult read(PathSecurityGuard.PackFile file, boolean parse, int maxDepth) {
        long mtime;
        try {
            mtime = Files.getLastModifiedTime(file.absolutePath()).toMillis();
        } catch (IOException e) {
            return new ReadResult(Optional.empty(), false);
        }
        CachedFile cached = entries.get(file.relativePath());
        if (cached != null && cached.size() == file.size() && cached.mtime() == mtime
                && cached.parsed().isPresent() == parse) {
            return new ReadResult(Optional.of(cached), true);
        }
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file.absolutePath());
        } catch (IOException e) {
            return new ReadResult(Optional.empty(), false);
        }
        String sha = sha256(bytes);
        if (cached != null && cached.sha256().equals(sha) && cached.parsed().isPresent() == parse) {
            CachedFile touched = new CachedFile(cached.relativePath(), bytes.length, mtime, sha, cached.normalizedSha256(), cached.parsed(),
                    cached.asset());
            entries.put(file.relativePath(), touched);
            return new ReadResult(Optional.of(touched), true);
        }
        boolean text = parse || file.relativePath().endsWith(".json");
        String normalized = text ? sha256(JsoncParser.normalize(new String(bytes, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8)) : sha;
        Optional<JsoncParser.ParseResult> parsed = parse
                ? Optional.of(JsoncParser.parse(file.relativePath(), bytes, maxDepth)) : Optional.empty();
        Optional<AssetContent> asset = !parse && file.relativePath().startsWith("assets/")
                ? Optional.of(AssetContent.inspect(file.relativePath(), bytes, maxDepth)) : Optional.empty();
        CachedFile fresh = new CachedFile(file.relativePath(), bytes.length, mtime, sha, normalized, parsed, asset);
        entries.put(file.relativePath(), fresh);
        return new ReadResult(Optional.of(fresh), false);
    }

    /** Drops entries of files that no longer exist. */
    public void retainOnly(java.util.Set<String> relativePaths) {
        entries.keySet().retainAll(relativePaths);
    }

    /**
     * Startup-scoped content fingerprint: SHA-256 over every startup entry ({@code kind|id|digest}, sorted by kind then
     * id) followed by every asset ({@code ASSET|path|normalized hash}, sorted by path).
     */
    public static String fingerprint(List<StartupEntry> startupEntries, java.util.SortedMap<String, String> assets) {
        StringBuilder sb = new StringBuilder();
        startupEntries.stream()
                .sorted(Comparator.comparing((StartupEntry e) -> e.kind().name()).thenComparing(e -> e.id().toString()))
                .forEach(e -> sb.append(e.kind()).append('|').append(e.id()).append('|').append(e.startupFieldsDigest()).append('\n'));
        assets.forEach((path, hash) -> sb.append("ASSET|").append(path).append('|').append(hash).append('\n'));
        return sha256(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
