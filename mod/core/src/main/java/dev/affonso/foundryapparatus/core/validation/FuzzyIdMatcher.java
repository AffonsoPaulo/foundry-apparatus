package dev.affonso.foundryapparatus.core.validation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * "Did you mean ...?" suggestions using the optimal-string-alignment Damerau-Levenshtein distance.
 *
 * <p>Candidates within {@code maxEditDistance} are ranked by distance, then by ordinal order, and at most
 * {@code maxSuggestions} are returned. Both limits come from {@code limits.json}.
 */
public final class FuzzyIdMatcher {

    private final int maxEditDistance;
    private final int maxSuggestions;

    public FuzzyIdMatcher(int maxEditDistance, int maxSuggestions) {
        if (maxEditDistance < 0 || maxSuggestions < 0) {
            throw new IllegalArgumentException("limits must be >= 0");
        }
        this.maxEditDistance = maxEditDistance;
        this.maxSuggestions = maxSuggestions;
    }

    /** Suggestions for {@code input} among {@code candidates}; never contains {@code input} itself. */
    public List<String> suggest(String input, Collection<String> candidates) {
        record Scored(String candidate, int distance) {
        }
        List<Scored> scored = new ArrayList<>();
        for (String candidate : candidates.stream().distinct().toList()) {
            if (candidate.equals(input) || Math.abs(candidate.length() - input.length()) > maxEditDistance) {
                continue;
            }
            int d = distance(input, candidate);
            if (d <= maxEditDistance) {
                scored.add(new Scored(candidate, d));
            }
        }
        scored.sort(Comparator.comparingInt(Scored::distance).thenComparing(Scored::candidate));
        return scored.stream().limit(maxSuggestions).map(Scored::candidate).toList();
    }

    /**
     * Formats suggestions for the {@code {candidates}} placeholder: {@code 'a'}, {@code 'a' or 'b'},
     * {@code 'a', 'b' or 'c'}. Empty when there is no candidate.
     */
    public static Optional<String> formatCandidates(List<String> suggestions) {
        if (suggestions.isEmpty()) {
            return Optional.empty();
        }
        List<String> quoted = suggestions.stream().map(s -> "'" + s + "'").toList();
        if (quoted.size() == 1) {
            return Optional.of(quoted.get(0));
        }
        String head = quoted.subList(0, quoted.size() - 1).stream().collect(Collectors.joining(", "));
        return Optional.of(head + " or " + quoted.get(quoted.size() - 1));
    }

    /** Optimal string alignment distance (adjacent transpositions count as one edit). */
    static int distance(String a, String b) {
        int n = a.length();
        int m = b.length();
        int[][] d = new int[n + 1][m + 1];
        for (int i = 0; i <= n; i++) {
            d[i][0] = i;
        }
        for (int j = 0; j <= m; j++) {
            d[0][j] = j;
        }
        for (int i = 1; i <= n; i++) {
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                int value = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    value = Math.min(value, d[i - 2][j - 2] + 1);
                }
                d[i][j] = value;
            }
        }
        return d[n][m];
    }
}
