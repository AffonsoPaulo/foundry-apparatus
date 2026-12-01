package dev.affonso.foundryapparatus.core.loader;

import static dev.affonso.foundryapparatus.core.loader.LoaderTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** SC-004: loading, validating and indexing 200 definitions takes less than one second. */
class PerformanceBenchmarkTest {

    @TempDir
    Path temp;

    @Test
    void twoHundredDefinitionsLoadInUnderOneSecond() throws IOException {
        Path root = temp.resolve("pack");
        for (int i = 0; i < 100; i++) {
            write(root, "machines/m" + i + ".json", """
                    {"schema_version": 1, "id": "bench:m%d", "display_name": "M%d",
                     "carrier": {"type": "multiblock", "mode": "controller", "controller_properties": {},
                       "allowed_rotations": ["horizontal"], "allow_mirror": true,
                       "pattern": {"layers": [["CCC", "CKC", "CCC"], ["CCC", "C C", "CCC"], ["CCC", "CCC", "CCC"]]},
                       "key": {"C": {"block": "minecraft:stone"}, "K": {"controller": true}}},
                     "storages": [{"id": "in", "resource_type": "foundry_apparatus:item", "capacity": 64},
                                  {"id": "out", "resource_type": "foundry_apparatus:item", "capacity": 64}],
                     "variables": [{"name": "heat", "type": "number", "min": 0, "max": 100, "default": 0}],
                     "logic": {"rules": [{"id": "r", "trigger": {"type": "recipe_completed"},
                       "actions": [{"type": "add_variable", "params": {"variable": "heat", "amount": 1}}]}]}}
                    """.formatted(i, i));
            write(root, "recipes/r" + i + ".json", """
                    {"schema_version": 1, "id": "bench:r%d", "type": "foundry_apparatus:machine_recipe",
                     "machines": ["bench:m%d"], "duration": 20, "priority": %d,
                     "inputs": [{"type": "foundry_apparatus:item", "id": "minecraft:iron_ingot", "amount": 1}],
                     "outputs": [{"type": "foundry_apparatus:item", "id": "minecraft:gold_ingot", "amount": 1, "chance": 50}]}
                    """.formatted(i, i, i % 3));
        }
        LoadEnvironment env = LoadEnvironment.defaults();
        DefensiveLimits limits = DefensiveLimits.defaults();
        new FoundryPackLoader().loadStartup(root, env, limits); // warm-up (class loading, JIT)
        long start = System.nanoTime();
        LoadSnapshot s = new FoundryPackLoader().loadStartup(root, env, limits);
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(LoaderTestSupport.notInfo(s).isEmpty(), () -> LoaderTestSupport.notInfo(s).toString());
        assertEquals(100, s.startupModels().machines().size());
        assertEquals(100, s.reloadable().recipes().size());
        assertTrue(millis < 1000, "200 definitions took " + millis + " ms");
        System.out.println("[benchmark] 200 definitions loaded in " + millis + " ms");
    }
}
