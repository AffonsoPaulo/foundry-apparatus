package dev.affonso.foundryapparatus.core.runtime.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Spec 004 T005d: the server integration keys of contract viewer-hud-script-bridges §5.3, with their defaults and ranges. */
class IntegrationKeysTest {

    private static void key(RuntimeConfigModel model, String path, int def, int min, int max) {
        RuntimeConfigModel.IntKey k = model.integrationKey(path);
        assertEquals(List.of(def, min, max), List.of(k.defaultValue(), k.min(), k.max()), path);
        assertEquals(RuntimeConfigModel.Scope.SERVER, k.scope(), path + " is per world");
    }

    @Test
    void theFiveServerKeysMatchTheContract() {
        RuntimeConfigModel model = RuntimeConfigModel.defaults();
        assertEquals(5, model.integrationKeys.size());
        key(model, "integrations.ars_nouveau.source_transfer_interval_ticks", 10, 1, 200);
        key(model, "integrations.ars_nouveau.source_provider_radius", 6, 1, 16);
        key(model, "integrations.recipe_transfer.min_interval_ticks", 4, 1, 100);
        key(model, "integrations.jade.cache_ticks", 2, 1, 20);
        key(model, "integrations.jade.max_requests_per_second_per_player", 10, 1, 20);
        assertEquals(true, model.intKeys().containsAll(model.integrationKeys), "the integration keys are listed with the others");
        assertThrows(IllegalArgumentException.class, () -> model.integrationKey("integrations.nothing"));
    }
}
