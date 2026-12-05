package dev.affonso.foundryapparatus.core.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor;
import dev.affonso.foundryapparatus.core.api.ParameterDescriptor.ReferenceKind;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.VocabularyDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.WidgetDescriptor;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * The built-in logic vocabulary (spec 003) and the {@code $defs} of {@code logic.schema.json} that offline editors use
 * describe the same types and the same parameters, with the same types, ranges and allowed values.
 */
class LogicVocabularySchemaTest {

    private static final String C = "common.schema.json#/$defs/";
    private static final List<String> STATES = List.of("idle", "running", "paused", "errored");
    private static final List<String> COMPARISONS = List.of("eq", "ne", "lt", "le", "gt", "ge");

    @Test
    void everyBuiltinLogicTypeHasMatchingSchemaDefinition() throws IOException {
        JsonObject defs = (JsonObject) logicSchema().get("$defs").orElseThrow();
        Set<String> expected = new TreeSet<>();
        for (VocabularyDescriptor d : BuiltinVocabulary.descriptors()) {
            if (d instanceof WidgetDescriptor) {
                continue;
            }
            String key = d.kindName() + "." + d.id().path();
            expected.add(key);
            JsonObject def = (JsonObject) defs.get(key).orElseThrow(() -> new AssertionError("logic.schema.json has no $defs/" + key));
            JsonObject params = (JsonObject) ((JsonObject) def.get("properties").orElseThrow()).get("params").orElseThrow();
            Map<String, Object> schemaProps = new TreeMap<>(asMap((JsonObject) params.get("properties").orElseThrow()));
            Map<String, Object> wantedProps = new TreeMap<>();
            Set<String> required = new TreeSet<>();
            for (ParameterDescriptor p : d.parameterSchema()) {
                wantedProps.put(p.name(), expectedSchema(d.kindName(), d.id().path(), p));
                if (p.required()) {
                    required.add(p.name());
                }
            }
            assertEquals(wantedProps, schemaProps, key + " parameters");
            Set<String> schemaRequired = new TreeSet<>();
            params.get("required").ifPresent(r -> ((JsonArray) r).elements().forEach(e -> schemaRequired.add(((JsonString) e).value())));
            assertEquals(required, schemaRequired, key + " required parameters");
        }
        Set<String> extra = new TreeSet<>();
        for (String key : defs.members().keySet()) {
            if ((key.startsWith("trigger.") || key.startsWith("condition.") || key.startsWith("action.")) && !expected.contains(key)) {
                extra.add(key);
            }
        }
        assertTrue(extra.isEmpty(), "schema definitions without a built-in type: " + extra);
    }

    @Test
    void rulesAndNodesUseTheTypedDefinitions() throws IOException {
        JsonObject defs = (JsonObject) logicSchema().get("$defs").orElseThrow();
        Map<String, Object> rule = asMap((JsonObject) ((JsonObject) defs.get("rule").orElseThrow()).get("properties").orElseThrow());
        assertEquals(Map.of("$ref", "#/$defs/trigger_entry"), rule.get("trigger"));
        assertEquals(Map.of("$ref", "#/$defs/condition_entry"), ((Map<?, ?>) rule.get("conditions")).get("items"));
        assertEquals(Map.of("$ref", "#/$defs/action_entry"), ((Map<?, ?>) rule.get("actions")).get("items"));
        assertEquals(Map.of("$ref", "#/$defs/action_entry"), ((Map<?, ?>) rule.get("else_actions")).get("items"));
        long nodeBranches = ((JsonArray) ((JsonObject) defs.get("node").orElseThrow()).get("allOf").orElseThrow()).elements().size();
        long builtins = BuiltinVocabulary.descriptors().stream().filter(d -> !(d instanceof WidgetDescriptor)).count();
        assertEquals(builtins, nodeBranches, "every built-in type checks its params inside a node graph");
    }

    /** What the schema must say for one parameter, from the descriptor. */
    private static Object expectedSchema(String kind, String type, ParameterDescriptor p) {
        if (kind.equals("condition") && (type.equals("all") || type.equals("any")) && p.name().equals("conditions")) {
            return map("type", "array", "minItems", 1, "maxItems", 16, "items", Map.of("$ref", "#/$defs/condition_entry"));
        }
        if (kind.equals("condition") && type.equals("not") && p.name().equals("condition")) {
            return Map.of("$ref", "#/$defs/condition_entry");
        }
        if (p.referenceKind().orElse(null) == ReferenceKind.VARIABLE && p.name().equals("variable")) {
            return ref("local_name");
        }
        if (p.name().equals("event") && (type.equals("custom_event") || type.equals("emit_event"))) {
            return map("type", "string", "pattern", "^[a-z0-9_]{1,32}$");
        }
        if (p.name().equals("anchor")) {
            return ref("anchor");
        }
        if (!p.allowedValues().isEmpty()) {
            if (p.allowedValues().equals(STATES)) {
                return ref("machine_state");
            }
            if (p.allowedValues().equals(COMPARISONS)) {
                return ref("comparison");
            }
            return Map.of("enum", p.allowedValues());
        }
        Map<String, Object> s = new LinkedHashMap<>(switch (p.valueType()) {
            case NUMBER -> Map.of("type", "number");
            case INTEGER -> Map.of("type", "integer");
            case BOOLEAN -> Map.of("type", "boolean");
            case STRING -> Map.of("type", "string");
            case IDENTIFIER -> ref("identifier");
            case RESOURCE_AMOUNT -> ref("resource_amount");
            case OBJECT -> Map.of("type", "object");
            case LIST -> Map.of("type", "array");
            case SCALAR -> ref("scalar_or_var");
            case REL_POS -> ref("rel_pos");
            case AREA -> ref("area");
            case NUMBER_OR_VAR -> ref("number_or_var");
        });
        p.min().ifPresent(v -> s.put("minimum", v));
        p.max().ifPresent(v -> s.put("maximum", v));
        return s;
    }

    private static Map<String, Object> ref(String name) {
        return Map.of("$ref", C + name);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1] instanceof Integer n ? (double) n : kv[i + 1]);
        }
        return m;
    }

    private static JsonObject logicSchema() throws IOException {
        String text = Files.readString(SchemaContractTest.repoRoot().resolve("schemas/v1/logic.schema.json"));
        return (JsonObject) JsoncParser.parse("logic.schema.json", text, 64).value().orElseThrow();
    }

    /** JSON to plain Java values; every number becomes a double so 1 and 1.0 compare equal. */
    private static Object plain(JsonValue v) {
        return switch (v) {
            case JsonObject o -> asMap(o);
            case JsonArray a -> {
                List<Object> list = new ArrayList<>();
                a.elements().forEach(e -> list.add(plain(e)));
                yield list;
            }
            case JsonString s -> s.value();
            case JsonNumber n -> n.value().doubleValue();
            case JsonBoolean b -> b.value();
            default -> null;
        };
    }

    private static Map<String, Object> asMap(JsonObject o) {
        Map<String, Object> m = new LinkedHashMap<>();
        o.members().values().forEach(member -> m.put(member.name(), plain(member.value())));
        return m;
    }

}
