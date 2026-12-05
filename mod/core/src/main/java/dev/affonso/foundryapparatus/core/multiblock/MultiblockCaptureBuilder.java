package dev.affonso.foundryapparatus.core.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.json.StrictJsonWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Turns blocks captured in the world into a multiblock pattern (contract §1, {@code /foundry capture export}): a new
 * machine skeleton, or the same machine file with only its {@code pattern} and {@code key} replaced.
 *
 * <p>Each distinct block gets one letter; air becomes a space (any block). Block state properties are left out, so the
 * pattern still matches when the structure is built rotated; authors add {@code properties} where they matter.
 */
public final class MultiblockCaptureBuilder {

    /** Letters in the order blocks receive them; {@code C} is kept for the controller in controller mode. */
    static final String SYMBOLS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    static final char CONTROLLER = 'C';

    /** One captured block; {@code block} is empty for air. */
    public record Cell(Optional<Identifier> block) {
        public static final Cell AIR = new Cell(Optional.empty());

        public static Cell of(Identifier block) {
            return new Cell(Optional.of(block));
        }
    }

    /**
     * The captured box, {@code cells[x + sizeX * (z + sizeZ * y)]}, and the marked cell (the controller, or the block
     * that opens a controllerless machine's screen), if any.
     */
    public record Capture(int sizeX, int sizeY, int sizeZ, List<Cell> cells, Optional<int[]> mark) {
        public Capture {
            if (sizeX < 1 || sizeY < 1 || sizeZ < 1 || cells.size() != sizeX * sizeY * sizeZ) {
                throw new IllegalArgumentException("cells do not fill a " + sizeX + "x" + sizeY + "x" + sizeZ + " box");
            }
            cells = List.copyOf(cells);
        }

        Cell at(int x, int y, int z) {
            return cells.get(x + sizeX * (z + sizeZ * y));
        }

        boolean marked(int x, int y, int z) {
            return mark.isPresent() && mark.get()[0] == x && mark.get()[1] == y && mark.get()[2] == z;
        }
    }

    /** Why a capture cannot become a pattern. */
    public static final class CaptureException extends Exception {
        public CaptureException(String message) {
            super(message);
        }
    }

    private MultiblockCaptureBuilder() {
    }

    /** The {@code pattern} and {@code key} members as strict JSON: {@code {"pattern": {...}, "key": {...}}}. */
    public static String patternJson(Capture capture, boolean controllerless) throws CaptureException {
        if (!controllerless && capture.mark().isEmpty()) {
            throw new CaptureException("Mark the controller block first (sneak and use the wand on it).");
        }
        Map<String, Character> symbols = new LinkedHashMap<>();
        Map<Character, String> key = new LinkedHashMap<>();
        Character interact = null;
        int next = 0;
        List<List<String>> layers = new ArrayList<>();
        for (int y = 0; y < capture.sizeY(); y++) {
            List<String> rows = new ArrayList<>();
            for (int z = 0; z < capture.sizeZ(); z++) {
                StringBuilder row = new StringBuilder();
                for (int x = 0; x < capture.sizeX(); x++) {
                    Cell cell = capture.at(x, y, z);
                    boolean marked = capture.marked(x, y, z);
                    if (marked && !controllerless) {
                        row.append(CONTROLLER);
                        key.putIfAbsent(CONTROLLER, "{\"controller\":true}");
                        continue;
                    }
                    if (cell.block().isEmpty()) {
                        if (marked) {
                            throw new CaptureException("The marked block is air.");
                        }
                        row.append(' ');
                        continue;
                    }
                    String id = cell.block().get().toString();
                    String symbolKey = marked ? "interact|" + id : id;
                    Character symbol = symbols.get(symbolKey);
                    if (symbol == null) {
                        do {
                            if (next >= SYMBOLS.length()) {
                                throw new CaptureException("The structure has more than " + (SYMBOLS.length() - 1)
                                        + " different blocks; capture a smaller part.");
                            }
                            symbol = SYMBOLS.charAt(next++);
                        } while (!controllerless && symbol == CONTROLLER);
                        symbols.put(symbolKey, symbol);
                        StringBuilder entry = new StringBuilder("{\"block\":");
                        StrictJsonWriter.writeString(id, entry);
                        key.put(symbol, entry.append(marked ? ",\"interact\":true}" : "}").toString());
                        if (marked) {
                            interact = symbol;
                        }
                    }
                    row.append(symbol);
                }
                rows.add(row.toString());
            }
            layers.add(rows);
        }
        if (key.isEmpty()) {
            throw new CaptureException("The selection holds only air.");
        }
        Objects.requireNonNull(layers);
        StringBuilder out = new StringBuilder("{\"pattern\":{\"layers\":[");
        for (int y = 0; y < layers.size(); y++) {
            out.append(y > 0 ? "," : "").append('[');
            for (int z = 0; z < layers.get(y).size(); z++) {
                if (z > 0) {
                    out.append(',');
                }
                StrictJsonWriter.writeString(layers.get(y).get(z), out);
            }
            out.append(']');
        }
        out.append("]},\"key\":{");
        boolean first = true;
        for (Map.Entry<Character, String> e : key.entrySet()) {
            out.append(first ? "" : ",");
            first = false;
            StrictJsonWriter.writeString(String.valueOf(e.getKey()), out);
            out.append(':').append(e.getValue());
        }
        return out.append("}}").toString();
    }

    /** A new machine file: id, a display name from the path, the captured multiblock carrier and no storages yet. */
    public static String newMachine(Identifier id, Capture capture, boolean controllerless) throws CaptureException {
        JsonObject parts = object(patternJson(capture, controllerless));
        StringBuilder json = new StringBuilder("{\"schema_version\":1,\"id\":");
        StrictJsonWriter.writeString(id.toString(), json);
        json.append(",\"display_name\":");
        StrictJsonWriter.writeString(displayName(id), json);
        json.append(",\"carrier\":{\"type\":\"multiblock\",\"mode\":\"").append(controllerless ? "controllerless" : "controller").append("\",")
                .append("\"pattern\":").append(StrictJsonWriter.write(parts.members().get("pattern").value()))
                .append(",\"key\":").append(StrictJsonWriter.write(parts.members().get("key").value()))
                .append("},\"storages\":[]}");
        return StrictJsonWriter.writePretty(object(json.toString()));
    }

    /**
     * The existing machine file with only {@code carrier.pattern} and {@code carrier.key} replaced; every other field is
     * kept in its order. Comments are not kept (the result is strict JSON).
     */
    public static String replacePattern(String fileName, byte[] source, Capture capture) throws CaptureException {
        JsoncParser.ParseResult parsed = JsoncParser.parse(fileName, source, 64);
        if (parsed.value().isEmpty() || !(parsed.value().get() instanceof JsonObject root)) {
            throw new CaptureException(fileName + " is not a JSON object: " + parsed.problems());
        }
        JsonObject.Member carrierMember = root.members().get("carrier");
        if (carrierMember == null || !(carrierMember.value() instanceof JsonObject carrier)
                || !(carrier.members().get("type") != null && carrier.members().get("type").value() instanceof JsonValue.JsonString t
                        && t.value().equals("multiblock"))) {
            throw new CaptureException(fileName + " is not a multiblock machine.");
        }
        boolean controllerless = carrier.members().get("mode") != null && carrier.members().get("mode").value() instanceof JsonValue.JsonString m
                && m.value().equals("controllerless");
        JsonObject parts = object(patternJson(capture, controllerless));
        Map<String, JsonObject.Member> members = new LinkedHashMap<>(carrier.members());
        for (String name : List.of("pattern", "key")) {
            JsonObject.Member replacement = parts.members().get(name);
            JsonObject.Member old = members.get(name);
            members.put(name, new JsonObject.Member(name, old == null ? replacement.keySpan() : old.keySpan(), replacement.value()));
        }
        Map<String, JsonObject.Member> top = new LinkedHashMap<>(root.members());
        top.put("carrier", new JsonObject.Member("carrier", carrierMember.keySpan(), new JsonObject(members, carrier.span())));
        return StrictJsonWriter.writePretty(new JsonObject(top, root.span()));
    }

    private static JsonObject object(String json) {
        return (JsonObject) JsoncParser.parse("capture.json", json, 64).value().orElseThrow();
    }

    /** {@code mypack:big_furnace} → {@code Big Furnace}. */
    static String displayName(Identifier id) {
        String path = id.path().substring(id.path().lastIndexOf('/') + 1);
        StringBuilder out = new StringBuilder();
        for (String word : path.split("_")) {
            if (!word.isEmpty()) {
                out.append(out.isEmpty() ? "" : " ").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
            }
        }
        return out.isEmpty() ? id.path() : out.toString();
    }
}
