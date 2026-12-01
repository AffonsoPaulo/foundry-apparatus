package dev.affonso.foundryapparatus.core.runtime.sync;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * What a client must share with the server to join (M4): the startup-scoped content fingerprint and the placeholder set.
 * Compared on the server; a mismatch refuses the connection with {@code FA-RT-011}, naming which part differs.
 */
public record RegistrationFingerprint(String contentFingerprint, SortedSet<Identifier> placeholderIds) {

    /** Part of the fingerprint that differs. */
    public enum Part { CONTENT, PLACEHOLDERS }

    public RegistrationFingerprint {
        placeholderIds = java.util.Collections.unmodifiableSortedSet(new TreeSet<>(placeholderIds));
    }

    /** Differing parts between the server ({@code this}) and a client; empty when they match. */
    public List<Part> differences(RegistrationFingerprint client) {
        List<Part> parts = new ArrayList<>();
        if (!contentFingerprint.equals(client.contentFingerprint())) {
            parts.add(Part.CONTENT);
        }
        if (!placeholderIds.equals(client.placeholderIds())) {
            parts.add(Part.PLACEHOLDERS);
        }
        return parts;
    }

    /** Readable detail for the refusal message, or empty when they match. */
    public Optional<String> mismatchDetail(RegistrationFingerprint client) {
        List<Part> parts = differences(client);
        if (parts.isEmpty()) {
            return Optional.empty();
        }
        StringBuilder sb = new StringBuilder();
        if (parts.contains(Part.CONTENT)) {
            sb.append("startup content differs (server ").append(abbreviate(contentFingerprint)).append(", client ")
                    .append(abbreviate(client.contentFingerprint())).append(')');
        }
        if (parts.contains(Part.PLACEHOLDERS)) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            SortedSet<Identifier> onlyServer = new TreeSet<>(placeholderIds);
            onlyServer.removeAll(client.placeholderIds());
            SortedSet<Identifier> onlyClient = new TreeSet<>(client.placeholderIds());
            onlyClient.removeAll(placeholderIds);
            sb.append("placeholders differ (server only: ").append(onlyServer).append(", client only: ").append(onlyClient).append(')');
        }
        return Optional.of(sb.toString());
    }

    private static String abbreviate(String hash) {
        return hash.length() > 12 ? hash.substring(0, 12) : hash;
    }
}
