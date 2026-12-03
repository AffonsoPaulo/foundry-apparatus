package dev.affonso.foundryapparatus.mod.menu;

/** Numbers as players read them in machine screens. */
public final class RuntimeMenuNumbers {

    private RuntimeMenuNumbers() {
    }

    /** No trailing {@code .0}, at most two decimals. */
    public static String plain(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            return Long.toString((long) value);
        }
        return new java.math.BigDecimal(value).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}
