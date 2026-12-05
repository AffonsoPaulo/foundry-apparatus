package dev.affonso.foundryapparatus.core.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.VocabularyDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.WidgetDescriptor;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * The built-in logic vocabulary (spec 003) and the {@code $defs} of {@code logic.schema.json} that offline editors use
 * describe the same types and parameters, so neither drifts from the other.
 */
class LogicVocabularySchemaTest {

    @Test
    void everyBuiltinLogicTypeHasMatchingSchemaDefinition() throws IOException {
        String text = Files.readString(SchemaContractTest.repoRoot().resolve("schemas/v1/logic.schema.json"));
        JsonObject defs = (JsonObject) ((JsonObject) JsoncParser.parse("logic.schema.json", text, 64).value().orElseThrow())
                .get("$defs").orElseThrow();
        Set<String> expected = new TreeSet<>();
        for (VocabularyDescriptor d : BuiltinVocabulary.descriptors()) {
            if (d instanceof WidgetDescriptor) {
                continue;
            }
            String key = d.kindName() + "." + d.id().path();
            expected.add(key);
            JsonObject def = (JsonObject) defs.get(key).orElseThrow(() -> new AssertionError("logic.schema.json has no $defs/" + key));
            JsonObject params = (JsonObject) ((JsonObject) def.get("properties").orElseThrow()).get("params").orElseThrow();
            Set<String> names = new TreeSet<>(((JsonObject) params.get("properties").orElseThrow()).members().keySet());
            Set<String> wanted = new TreeSet<>();
            Set<String> required = new TreeSet<>();
            for (ParameterDescriptor p : d.parameterSchema()) {
                wanted.add(p.name());
                if (p.required()) {
                    required.add(p.name());
                }
            }
            assertEquals(wanted, names, key + " parameters");
            List<String> schemaRequired = new ArrayList<>();
            params.get("required").ifPresent(r -> ((JsonValue.JsonArray) r).elements()
                    .forEach(e -> schemaRequired.add(((JsonValue.JsonString) e).value())));
            assertEquals(required, new TreeSet<>(schemaRequired), key + " required parameters");
        }
        Set<String> extra = new TreeSet<>();
        for (String key : defs.members().keySet()) {
            if ((key.startsWith("trigger.") || key.startsWith("condition.") || key.startsWith("action.")) && !expected.contains(key)) {
                extra.add(key);
            }
        }
        assertTrue(extra.isEmpty(), "schema definitions without a built-in type: " + extra);
    }
}
