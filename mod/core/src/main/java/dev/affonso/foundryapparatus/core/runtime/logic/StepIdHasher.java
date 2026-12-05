package dev.affonso.foundryapparatus.core.runtime.logic;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * The stable id of a logic step: the first 8 bytes of {@code SHA-256("<logic_id>|<step path>")} as 16 lowercase hex
 * characters. A scheduled step is saved by this id, so editing other steps of the same logic keeps it.
 */
public final class StepIdHasher {

    private StepIdHasher() {
    }

    public static String stepId(String logicId, String stepPath) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest((logicId + "|" + stepPath).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
