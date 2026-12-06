package dev.affonso.foundryapparatus.core.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.PackIdentity;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The pack folder's identity and how its content is credited (T053, FR-043). */
class PackIdentityTest {

    @TempDir
    Path temp;

    private int counter;

    private LoadSnapshot load(String... files) throws IOException {
        Path root = temp.resolve("pack" + counter++);
        Files.createDirectories(root);
        for (int i = 0; i < files.length; i += 2) {
            Path f = root.resolve(files[i]);
            Files.createDirectories(f.getParent());
            Files.writeString(f, files[i + 1], StandardCharsets.UTF_8);
        }
        return new FoundryPackLoader().loadStartup(root, LoadEnvironment.defaults(), DefensiveLimits.defaults());
    }

    private static List<String> pointers(LoadSnapshot s, String code) {
        return s.diagnostics().stream().filter(d -> d.code().equals(code)).map(d -> d.location().fieldPath()).toList();
    }

    @Test
    void creditsFollowTheNameAndTheAttributionChoice() {
        PackIdentity none = PackIdentity.NONE;
        assertEquals("Foundry Apparatus", none.credit("mypack"));
        assertEquals("Foundry Apparatus", none.tabTitle());
        assertTrue(none.tooltipLine("mypack"));

        PackIdentity named = new PackIdentity(java.util.Optional.of("My Pack"), java.util.Optional.empty(), List.of(), true,
                PackIdentity.DEFAULT_FORMAT, true);
        assertEquals("My Pack · Foundry Apparatus", named.credit("mypack"));
        assertEquals("My Pack · Foundry Apparatus", named.tabTitle());
        assertEquals("Foundry Apparatus", named.credit("foundry_apparatus"), "the mod's own namespace is never the pack's");

        PackIdentity off = new PackIdentity(java.util.Optional.of("My Pack"), java.util.Optional.empty(), List.of("mypack"), false,
                PackIdentity.DEFAULT_FORMAT, true);
        assertEquals("My Pack", off.credit("mypack"));
        assertEquals("mypack", off.creatorModId("mypack"), "named, attribution off: viewers keep the namespace");
        assertEquals("foundry_apparatus", off.creatorModId("other"));
        assertEquals("foundry_apparatus", named.creatorModId("mypack"), "viewers show the mod's name for pack content");
        assertEquals("foundry_apparatus", none.creatorModId("mypack"));
        assertEquals("Foundry Apparatus", off.credit("other"), "a namespace the pack does not list stays credited to the mod");
        assertFalse(off.tooltipLine("mypack"), "attribution off drops the tooltip line");

        PackIdentity offUnnamed = new PackIdentity(java.util.Optional.empty(), java.util.Optional.empty(), List.of(), false,
                PackIdentity.DEFAULT_FORMAT, true);
        assertEquals("Foundry Apparatus", offUnnamed.credit("mypack"), "never the raw namespace");
    }

    @Test
    void theFileIsRead() throws IOException {
        LoadSnapshot s = load("pack.json", """
                {"schema_version": 1, "name": "My Pack", "author": "Someone", "namespaces": ["mypack"],
                 "attribution": {"format": "{pack} (Foundry Apparatus)", "tooltip": false}}
                """);
        assertEquals(List.of(), pointers(s, "FA-PF-015"), "pack.json is a known root file");
        PackIdentity p = s.startupModels().pack();
        assertEquals("My Pack", p.name().orElseThrow());
        assertEquals("Someone", p.author().orElseThrow());
        assertEquals("My Pack (Foundry Apparatus)", p.credit("mypack"));
        assertFalse(p.tooltipLine("mypack"));
        assertEquals(List.of(), s.diagnostics().stream().filter(d -> d.severity().name().equals("ERROR")).toList());
    }

    @Test
    void badFieldsAreReportedAndLeftAtTheirDefaults() throws IOException {
        LoadSnapshot s = load("pack.json", """
                {"schema_version": 1, "attribution": {"enabled": false, "format": "no placeholder"},
                 "namespaces": ["minecraft", "mypack", "mypack"], "colour": 1}
                """);
        List<String> domain = pointers(s, "FA-SCH-004");
        assertTrue(domain.contains("/attribution/format"), domain::toString);
        assertTrue(domain.contains("/attribution"), "attribution off without a name: " + domain);
        assertEquals(2, domain.stream().filter(d -> d.equals("/namespaces")).count(), domain::toString);
        assertFalse(s.diagnostics().stream().noneMatch(d -> d.location().fieldPath().equals("/colour")), "unknown key reported");
        PackIdentity p = s.startupModels().pack();
        assertEquals(List.of("mypack"), p.namespaces());
        assertEquals(PackIdentity.DEFAULT_FORMAT, p.format());
        assertEquals("Foundry Apparatus", p.credit("mypack"));
    }

    @Test
    void anotherRootFileIsStillReported() throws IOException {
        LoadSnapshot s = load("stray.json", "{}");
        assertEquals(List.of(""), pointers(s, "FA-PF-015").stream().map(x -> "").toList());
    }
}
