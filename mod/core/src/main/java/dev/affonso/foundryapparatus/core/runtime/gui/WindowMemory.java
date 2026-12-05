package dev.affonso.foundryapparatus.core.runtime.gui;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Where the player left each window, kept on the client only, one line per window:
 * {@code <key>\t<dx>\t<dy>\t<pinned>\t<open>}. Keys are {@code <machine id>#<panel id>}. The oldest entries are dropped
 * past {@link #MAX_ENTRIES}, and malformed lines are skipped, so a damaged file only forgets positions.
 */
public final class WindowMemory {

    public static final int MAX_ENTRIES = 512;
    private static final int MAX_KEY = 200;
    private static final int MAX_OFFSET = 8192;

    private final LinkedHashMap<String, PanelState.Memory> entries = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, PanelState.Memory> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    public static String key(String machine, String panel) {
        String k = machine + "#" + panel;
        return k.length() > MAX_KEY ? k.substring(0, MAX_KEY) : k;
    }

    public java.util.Optional<PanelState.Memory> get(String key) {
        return java.util.Optional.ofNullable(entries.get(key));
    }

    public void put(String key, PanelState.Memory memory) {
        if (key.isEmpty() || key.length() > MAX_KEY || key.contains("\t") || key.contains("\n")) {
            return;
        }
        entries.put(key, memory);
    }

    public int size() {
        return entries.size();
    }

    public String encode() {
        StringBuilder sb = new StringBuilder();
        entries.forEach((k, m) -> sb.append(k).append('\t').append(m.dx()).append('\t').append(m.dy()).append('\t')
                .append(m.pinned() ? 1 : 0).append('\t').append(m.open() ? 1 : 0).append('\n'));
        return sb.toString();
    }

    public static WindowMemory decode(String text) {
        WindowMemory memory = new WindowMemory();
        for (String line : text.split("\n")) {
            String[] f = line.split("\t");
            if (f.length != 5) {
                continue;
            }
            try {
                int dx = Integer.parseInt(f[1]);
                int dy = Integer.parseInt(f[2]);
                if (Math.abs(dx) > MAX_OFFSET || Math.abs(dy) > MAX_OFFSET) {
                    continue;
                }
                memory.put(f[0], new PanelState.Memory(dx, dy, f[3].equals("1"), f[4].equals("1")));
            } catch (NumberFormatException e) {
                // skip the damaged line
            }
        }
        return memory;
    }
}
