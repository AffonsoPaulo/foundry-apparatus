package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.HatchSpec;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code auto_eject}, {@code auto_pull} and {@code auto_interval} on hatches (T042). */
class HatchAutoValidationTest {

    @TempDir
    Path temp;

    private int counter;

    private LoadSnapshot load(String hatch) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        Files.createDirectories(root.resolve("blocks"));
        Files.writeString(root.resolve("blocks/hatch.json"), """
                {"schema_version": 1, "id": "mypack:hatch", "display_name": "Hatch", "kind": "hatch",
                 "hatch": {%s}}
                """.formatted(hatch), StandardCharsets.UTF_8);
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private static List<String> problems(LoadSnapshot s) {
        return s.diagnostics().stream().map(d -> d.code() + " " + d.location().fieldPath() + " " + d.message()).toList();
    }

    @Test
    void theFieldsAreRead() throws IOException {
        LoadSnapshot s = load("\"resource_type\": \"foundry_apparatus:item\", \"direction\": \"both\", \"auto_eject\": true, \"auto_pull\": true, \"auto_interval\": 5");
        assertEquals(List.of(), problems(s));
        HatchSpec hatch = s.startupModels().blocks().get(Identifier.parse("mypack:hatch")).hatch().orElseThrow();
        assertTrue(hatch.autoEject() && hatch.autoPull() && hatch.autoInterval() == 5 && hatch.automatic());
    }

    @Test
    void optionsWithoutEffectAreReported() throws IOException {
        List<String> in = problems(load("\"resource_type\": \"foundry_apparatus:item\", \"direction\": \"in\", \"auto_eject\": true"));
        assertTrue(in.size() == 1 && in.get(0).contains("/hatch/auto_eject"), in.toString());
        List<String> out = problems(load("\"resource_type\": \"foundry_apparatus:item\", \"direction\": \"out\", \"auto_pull\": true"));
        assertTrue(out.size() == 1 && out.get(0).contains("/hatch/auto_pull"), out.toString());
        List<String> xp = problems(load("\"resource_type\": \"foundry_apparatus:xp\", \"direction\": \"out\", \"auto_eject\": true"));
        assertTrue(xp.size() == 1 && xp.get(0).contains("experience"), xp.toString());
    }
}
