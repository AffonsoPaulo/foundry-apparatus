package dev.affonso.foundryapparatus.core.arch;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Every message the mod writes with a literal key has an English entry (T039): {@code tr("key", "fallback")} and
 * {@code translatableWithFallback("key", "fallback")} must exist in {@code en_us.json} with the same text as the
 * fallback, and {@code translatable("key")} must exist. Keys built at runtime are not checked here.
 */
class LocalizationKeysTest {

    // A Java string literal; group 1 is its raw content.
    private static final String LIT = "\"((?:[^\"\\\\\\n]|\\\\.)*)\"";
    private static final String LIT_NC = "\"(?:[^\"\\\\\\n]|\\\\.)*\"";
    private static final Pattern WITH_FALLBACK = Pattern.compile("\\b(tr|translatableWithFallback)\\(\\s*\"([a-z0-9_.]+)\"\\s*,\\s*((?:"
            + LIT_NC + "\\s*\\+\\s*)*" + LIT_NC + ")", Pattern.DOTALL);
    private static final Pattern PLAIN = Pattern.compile("\\btranslatable\\(\\s*\"([a-z0-9_.]+)\"\\s*[,)]");
    private static final Pattern ONE_LITERAL = Pattern.compile(LIT);

    private static Path modRoot() {
        return CoreIsolationTest.repoRootForTests().resolve("mod");
    }

    @Test
    void everyLiteralKeyHasAnEnglishEntryMatchingItsFallback() throws IOException {
        Path lang = modRoot().resolve("src/main/resources/assets/foundry_apparatus/lang/en_us.json");
        JsonValue.JsonObject en = (JsonValue.JsonObject) JsoncParser.parse("en_us.json", Files.readString(lang, StandardCharsets.UTF_8), 8).value().orElseThrow();
        List<String> problems = new ArrayList<>();
        int checked = 0;
        try (Stream<Path> files = Files.walk(modRoot().resolve("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String src = Files.readString(file, StandardCharsets.UTF_8);
                Matcher m = WITH_FALLBACK.matcher(src);
                while (m.find()) {
                    String key = (m.group(1).equals("tr") ? "command.foundry_apparatus." : "") + m.group(2);
                    StringBuilder raw = new StringBuilder();
                    Matcher part = ONE_LITERAL.matcher(m.group(3));
                    while (part.find()) {
                        raw.append(part.group(1));
                    }
                    String fallback = ((JsonValue.JsonString) JsoncParser.parse("literal", "\"" + raw + "\"", 2).value().orElseThrow()).value();
                    checked++;
                    if (en.get(key).isEmpty()) {
                        problems.add(file.getFileName() + ": missing " + key);
                    } else if (!(en.get(key).get() instanceof JsonValue.JsonString text && text.value().equals(fallback))) {
                        problems.add(file.getFileName() + ": " + key + " differs from its fallback");
                    }
                }
                Matcher plain = PLAIN.matcher(src);
                while (plain.find()) {
                    checked++;
                    if (en.get(plain.group(1)).isEmpty()) {
                        problems.add(file.getFileName() + ": missing " + plain.group(1));
                    }
                }
            }
        }
        assertTrue(checked > 100, "the scan found the mod's messages: " + checked);
        assertTrue(problems.isEmpty(), String.join("\n", problems));
    }

    /** Keys the screen and tooltips build from enum names at runtime. */
    @Test
    void everyStateReasonAndPlaceholderHasAnEnglishEntry() throws IOException {
        Path lang = modRoot().resolve("src/main/resources/assets/foundry_apparatus/lang/en_us.json");
        JsonValue.JsonObject en = (JsonValue.JsonObject) JsoncParser.parse("en_us.json", Files.readString(lang, StandardCharsets.UTF_8), 8).value().orElseThrow();
        List<String> missing = new ArrayList<>();
        for (var state : dev.affonso.foundryapparatus.core.runtime.ApparatusOperationalState.values()) {
            expect(en, "gui.foundry_apparatus.state." + state.name().toLowerCase(java.util.Locale.ROOT), missing);
        }
        expect(en, "gui.foundry_apparatus.state.protected", missing);
        for (var reason : dev.affonso.foundryapparatus.core.runtime.StatusReasonCode.values()) {
            if (reason != dev.affonso.foundryapparatus.core.runtime.StatusReasonCode.NONE) {
                expect(en, "gui.foundry_apparatus.reason." + reason.name().toLowerCase(java.util.Locale.ROOT), missing);
            }
        }
        for (var reason : dev.affonso.foundryapparatus.core.runtime.lifecycle.PlaceholderPlan.Reason.values()) {
            expect(en, "message.foundry_apparatus.placeholder." + reason.name().toLowerCase(java.util.Locale.ROOT), missing);
        }
        for (String type : List.of("items", "fluids", "energy", "xp")) {
            expect(en, "tooltip.foundry_apparatus.break.type." + type, missing);
        }
        assertTrue(missing.isEmpty(), "missing: " + missing);
    }

    private static void expect(JsonValue.JsonObject en, String key, List<String> missing) {
        if (en.get(key).isEmpty()) {
            missing.add(key);
        }
    }
}
