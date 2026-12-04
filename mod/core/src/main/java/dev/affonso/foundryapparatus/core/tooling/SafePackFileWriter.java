package dev.affonso.foundryapparatus.core.tooling;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;

/**
 * The only way in-game commands write into the pack folder. Destinations are limited to {@code exports/} and
 * {@code machines/}, files to {@code .json}; paths that leave the pack folder (traversal, links) are refused; an existing
 * file is replaced only with an explicit overwrite; writes are atomic. On a dedicated server, writes asked by players are
 * refused (the console may write), so a server's files never change because of a player's command. Every attempt is
 * logged under {@code [FoundryApparatus/WriteAudit]}.
 */
public final class SafePackFileWriter {

    private static final Logger AUDIT = Logger.getLogger("FoundryApparatus/WriteAudit");
    private static final Set<String> DESTINATIONS = Set.of("exports", "machines");

    /** Who asked for the write. */
    public record Requester(String name, boolean player, boolean dedicatedServer, boolean serverWriteEnabled) {
        /** A requester on a server where {@code commands.server_write_enabled} is off (the default). */
        public Requester(String name, boolean player, boolean dedicatedServer) {
            this(name, player, dedicatedServer, false);
        }

        public static Requester console(boolean dedicatedServer) {
            return new Requester("console", false, dedicatedServer);
        }
    }

    public enum Outcome {
        WRITTEN,
        /** The file exists and no overwrite was asked for. */
        EXISTS_NEEDS_OVERWRITE,
        /** A player asked for a write on a dedicated server. */
        REJECTED_DEDICATED_SERVER_DISABLED,
        /** The destination is not allowed (folder, extension, traversal or link). */
        REJECTED_PATH,
        FAILED
    }

    public record Result(Outcome outcome, Path path, String detail) {
    }

    private final Path packRoot;
    private final java.util.function.Consumer<String> audit;

    /** Audits through {@code java.util.logging} (command-line tools). */
    public SafePackFileWriter(Path packRoot) {
        this(packRoot, line -> AUDIT.info("[FoundryApparatus/WriteAudit] " + line));
    }

    /** @param audit where each audit line goes; the game passes its own logger so lines reach its log file */
    public SafePackFileWriter(Path packRoot, java.util.function.Consumer<String> audit) {
        this.packRoot = packRoot.toAbsolutePath().normalize();
        this.audit = audit;
    }

    /**
     * @param relative path inside the pack folder with '/' separators, for example {@code exports/report.json}
     */
    public Result write(String relative, String content, boolean overwrite, Requester requester) {
        Result result = attempt(relative, content, overwrite, requester);
        audit.accept(String.format(Locale.ROOT, "%s by %s (%s): %s%s", result.outcome(), requester.name(),
                requester.player() ? "player" : "console", relative, result.detail().isEmpty() ? "" : " - " + result.detail()));
        return result;
    }

    private Result attempt(String relative, String content, boolean overwrite, Requester requester) {
        if (requester.player() && requester.dedicatedServer() && !requester.serverWriteEnabled()) {
            return new Result(Outcome.REJECTED_DEDICATED_SERVER_DISABLED, null, "players cannot write files on a dedicated server; run it from the console, or set commands.server_write_enabled = true in the server config");
        }
        String normalized = relative.replace('\\', '/');
        int slash = normalized.indexOf('/');
        if (slash < 0 || !DESTINATIONS.contains(normalized.substring(0, slash)) || !normalized.endsWith(".json")
                || normalized.contains("..") || normalized.startsWith("/") || normalized.contains(":")) {
            return new Result(Outcome.REJECTED_PATH, null, "only .json files under exports/ or machines/ can be written");
        }
        Path target = packRoot.resolve(normalized).normalize();
        if (!target.startsWith(packRoot)) {
            return new Result(Outcome.REJECTED_PATH, null, "the path leaves the pack folder");
        }
        try {
            Path parent = target.getParent();
            // The deepest folder that already exists must really be inside the pack folder (no link out of it), checked
            // before anything is created, so a link can never make this create folders elsewhere.
            Path realRoot = packRoot.toRealPath();
            Path existing = parent;
            while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
                existing = existing.getParent();
            }
            if (existing == null || !existing.toRealPath().startsWith(realRoot)) {
                return new Result(Outcome.REJECTED_PATH, null, "the destination folder links outside the pack folder");
            }
            Files.createDirectories(parent);
            if (!parent.toRealPath().startsWith(realRoot)) {
                return new Result(Outcome.REJECTED_PATH, null, "the destination folder links outside the pack folder");
            }
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(target) || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    return new Result(Outcome.REJECTED_PATH, target, "the destination is not a regular file");
                }
                if (!overwrite) {
                    return new Result(Outcome.EXISTS_NEEDS_OVERWRITE, target, "the file exists; repeat with overwrite to replace it");
                }
            }
            Path temp = Files.createTempFile(parent, ".foundry-write-", ".tmp");
            try {
                Files.writeString(temp, content, StandardCharsets.UTF_8);
                try {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
            return new Result(Outcome.WRITTEN, target, "");
        } catch (IOException e) {
            return new Result(Outcome.FAILED, target, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }
}
