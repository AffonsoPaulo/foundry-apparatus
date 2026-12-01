package dev.affonso.foundryapparatus.core.loader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PathSecurityGuardTest {

    @TempDir
    Path temp;

    private PathSecurityGuard guard(DefensiveLimits limits) {
        return new PathSecurityGuard(DiagnosticCatalog.bundled(), limits);
    }

    private PathSecurityGuard guard() {
        return guard(DefensiveLimits.defaults());
    }

    private Path write(String relative, String content) throws IOException {
        Path file = temp.resolve("pack").resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static List<String> codes(PathSecurityGuard.ScanResult result) {
        return result.diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    @Test
    void limitsComeFromBundledLimitsJson() throws IOException {
        Path source = Path.of(System.getProperty("foundry.repoRoot", "../..")).resolve("schemas/v1/limits.json");
        DefensiveLimits fromRepo = DefensiveLimits.fromLimitsJson(source);
        assertEquals(fromRepo, DefensiveLimits.defaults());
        assertEquals(64, fromRepo.maxJsonNestingDepth());
        assertEquals(6000, fromRepo.runtimeDefaults().maxDelayTicks());
    }

    @Test
    void acceptsFilesInDeterministicOrderAndSkipsDotPaths() throws IOException {
        write("machines/b.json", "{}");
        write("machines/a.json", "{}");
        write("machines/nested/c.json", "{}");
        write(".registry-manifest.json", "{}");
        write(".backups/machines/a.json", "{}");
        write("machines/.hidden.json", "{}");
        write("exports/report.json", "{}");
        PathSecurityGuard.ScanResult result = guard().scan(temp.resolve("pack"));
        assertTrue(result.diagnostics().isEmpty(), () -> "diagnostics: " + result.diagnostics());
        assertEquals(List.of("machines/a.json", "machines/b.json", "machines/nested/c.json"),
                result.files().stream().map(PathSecurityGuard.PackFile::relativePath).toList());
    }

    @Test
    void oversizedFileIsSyn004() throws IOException {
        write("machines/big.json", "x".repeat(100));
        DefensiveLimits d = DefensiveLimits.defaults();
        DefensiveLimits tiny = new DefensiveLimits(10, d.maxJsonNestingDepth(), d.maxMultiblockAxisSize(),
                d.maxMultiblockVolume(), d.maxGraphNodes(), d.maxGraphEdges(), d.maxFuzzySuggestions(),
                d.maxFuzzyEditDistance(), d.maxCatalogFileBytes(), d.maxCatalogEntries(), d.runtimeDefaults());
        PathSecurityGuard.ScanResult result = guard(tiny).scan(temp.resolve("pack"));
        assertEquals(List.of("FA-SYN-004"), codes(result));
        assertEquals("machines/big.json", result.diagnostics().get(0).location().relativePath());
        assertEquals(1, result.diagnostics().get(0).location().line());
        assertTrue(result.files().isEmpty());
    }

    @Test
    void unsafeSegments() {
        assertTrue(PathSecurityGuard.isSafeSegment("furnace.json"));
        assertTrue(PathSecurityGuard.isSafeSegment("console.json"));
        assertFalse(PathSecurityGuard.isSafeSegment("CON"));
        assertFalse(PathSecurityGuard.isSafeSegment("nul.json"));
        assertFalse(PathSecurityGuard.isSafeSegment("com1.json"));
        assertFalse(PathSecurityGuard.isSafeSegment("LPT9"));
        assertFalse(PathSecurityGuard.isSafeSegment("a\\b.json"));
        assertFalse(PathSecurityGuard.isSafeSegment("a\u0000b"));
        assertFalse(PathSecurityGuard.isSafeSegment("tab\there"));
        assertFalse(PathSecurityGuard.isSafeSegment("what?.json"));
        assertFalse(PathSecurityGuard.isSafeSegment("trailing."));
        assertFalse(PathSecurityGuard.isSafeSegment("trailing "));
    }

    @Test
    void invalidNameOnDiskIsSec002() throws IOException {
        Path file;
        try {
            file = write("machines/bad?name.json", "{}");
        } catch (IOException | java.nio.file.InvalidPathException e) {
            assumeTrue(false, "file system rejects '?' in names");
            return;
        }
        assumeTrue(Files.exists(file));
        PathSecurityGuard.ScanResult result = guard().scan(temp.resolve("pack"));
        assertEquals(List.of("FA-SEC-002"), codes(result));
    }

    @Test
    void caseInsensitiveCollisionIsSec003OnEveryFile() throws IOException {
        write("machines/Altar.json", "{}");
        Path lower = temp.resolve("pack/machines/altar.json");
        assumeTrue(!Files.exists(lower), "case-insensitive file system");
        write("machines/altar.json", "{}");
        write("machines/other.json", "{}");
        PathSecurityGuard.ScanResult result = guard().scan(temp.resolve("pack"));
        assertEquals(List.of("FA-SEC-003", "FA-SEC-003"), codes(result));
        assertEquals(List.of("machines/other.json"),
                result.files().stream().map(PathSecurityGuard.PackFile::relativePath).toList());
    }

    @Test
    void symlinkEscapingRootIsSec001() throws IOException {
        Path outside = temp.resolve("outside.json");
        Files.writeString(outside, "{}");
        write("machines/ok.json", "{}");
        Path link = temp.resolve("pack/machines/escape.json");
        try {
            Files.createSymbolicLink(link, outside);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "symlinks not available: " + e.getMessage());
        }
        PathSecurityGuard.ScanResult result = guard().scan(temp.resolve("pack"));
        assertEquals(List.of("FA-SEC-001"), codes(result));
        assertEquals("machines/escape.json", result.diagnostics().get(0).location().relativePath());
        assertEquals(1, result.files().size());
    }

    @Test
    void circularSymlinkIsSec001() throws IOException {
        write("machines/ok.json", "{}");
        Path link = temp.resolve("pack/machines/loop");
        try {
            Files.createSymbolicLink(link, temp.resolve("pack/machines"));
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "symlinks not available: " + e.getMessage());
        }
        PathSecurityGuard.ScanResult result = guard().scan(temp.resolve("pack"));
        assertEquals(List.of("FA-SEC-001"), codes(result));
    }

    @Test
    void collisionGroupingIsIndependentOfTheFileSystem() {
        assertEquals(java.util.Map.of("machines/Altar.json", "machines/altar.json",
                        "machines/altar.json", "machines/Altar.json"),
                PathSecurityGuard.caseCollisions(List.of("machines/altar.json", "machines/other.json", "machines/Altar.json")));
        assertTrue(PathSecurityGuard.caseCollisions(List.of("a.json", "b.json")).isEmpty());
    }

    /** Creates an NTFS junction (no privileges needed); skipped outside Windows. */
    private static void junction(Path link, Path target) throws IOException, InterruptedException {
        assumeTrue(System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win"), "Windows only");
        Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                .redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        assumeTrue(p.waitFor() == 0 && Files.exists(link), "mklink /J failed");
    }

    @Test
    void junctionEscapingRootIsSec001() throws Exception {
        Path outside = temp.resolve("outside");
        Files.createDirectories(outside);
        Files.writeString(outside.resolve("x.json"), "{}");
        write("machines/ok.json", "{}");
        junction(temp.resolve("pack/machines/esc"), outside);
        PathSecurityGuard.ScanResult result = guard().scan(temp.resolve("pack"));
        assertEquals(List.of("FA-SEC-001"), codes(result));
        assertEquals(List.of("machines/ok.json"),
                result.files().stream().map(PathSecurityGuard.PackFile::relativePath).toList());
    }

    @Test
    void junctionCycleIsSec001() throws Exception {
        write("machines/ok.json", "{}");
        junction(temp.resolve("pack/machines/loop"), temp.resolve("pack/machines"));
        PathSecurityGuard.ScanResult result = guard().scan(temp.resolve("pack"));
        assertEquals(List.of("FA-SEC-001"), codes(result));
        assertEquals(1, result.files().size());
    }

    @Test
    void missingRootIsEmpty() {
        PathSecurityGuard.ScanResult result = guard().scan(temp.resolve("absent"));
        assertTrue(result.files().isEmpty());
        assertTrue(result.diagnostics().isEmpty());
    }
}
