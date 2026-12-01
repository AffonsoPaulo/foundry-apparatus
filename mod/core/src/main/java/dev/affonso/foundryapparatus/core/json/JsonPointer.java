package dev.affonso.foundryapparatus.core.json;

/** Helpers to build RFC 6901 JSON Pointers. */
public final class JsonPointer {

    private JsonPointer() {
    }

    /** Appends an object member name to a pointer, escaping {@code ~} and {@code /}. */
    public static String child(String parent, String memberName) {
        return parent + "/" + memberName.replace("~", "~0").replace("/", "~1");
    }

    /** Appends an array index to a pointer. */
    public static String child(String parent, int index) {
        return parent + "/" + index;
    }
}
