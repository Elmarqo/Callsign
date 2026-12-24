package callsign.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UpdaterTest {
    private static String release(String tag, String url) {
        return """
                {"tag_name": "%s", "html_url": "https://github.com/Elmarqo/Callsign/releases/tag/%s",
                 "assets": [{"name": "Callsign-Setup-1.0.2.exe", "browser_download_url": "%s"}]}
                """.formatted(tag, tag, url);
    }

    @Test
    void comparesVersionsAsNumbers() {
        assertTrue(Updater.newer("1.0.10", "1.0.9"));
        assertTrue(Updater.newer("1.1.0", "1.0.9"));
        assertFalse(Updater.newer("1.0.1", "1.0.1"));
        assertFalse(Updater.newer("1.0.0", "1.0.1"));
        assertFalse(Updater.newer("abc", "1.0.1"));
    }

    @Test
    void findsTheInstallerOfANewerRelease() throws Exception {
        String url = Updater.DOWNLOADS + "v1.0.2/Callsign-Setup-1.0.2.exe";
        var r = Updater.parse(release("v1.0.2", url), "1.0.1", null, false).orElseThrow();
        assertEquals("1.0.2", r.version());
        assertEquals(URI.create(url), r.installer());
    }

    @Test
    void ignoresSameOrOlderRelease() throws Exception {
        assertTrue(Updater.parse(release("v1.0.1", ""), "1.0.1", null, false).isEmpty());
    }

    @Test
    void refusesInstallerFromElsewhere() throws Exception {
        var r = Updater.parse(release("v1.0.2", "https://example.com/Callsign-Setup-1.0.2.exe"), "1.0.1", null, false);
        assertNull(r.orElseThrow().installer()); // the tile then only opens the release page
        var file = Updater.parse(release("v1.0.2", "file:///C:/x/Callsign-Setup-1.0.2.exe"), "1.0.1", null, false);
        assertNull(file.orElseThrow().installer()); // local files only from update.source
    }

    /** latest.json as build-installer.ps1 writes it, with the files of both systems. */
    private static String published(String sha256) {
        return """
                {"tag_name": "v1.0.2", "html_url": "https://github.com/Elmarqo/Callsign/releases", "assets": [
                 {"name": "Callsign-Setup-1.0.2.exe", "digest": "sha256:%1$s"},
                 {"name": "Callsign-1.0.2.jar", "digest": "sha256:%1$s"}]}
                """.formatted(sha256);
    }

    @Test
    void takesTheFileOfThisSystemFromTheUpdateFolder(@TempDir Path folder) throws Exception {
        var mac = Updater.parse(published("ab"), "1.0.1", folder, true).orElseThrow();
        assertEquals(folder.resolve("Callsign-1.0.2.jar").toUri(), mac.installer());
        assertEquals("ab", mac.sha256());
        var windows = Updater.parse(published("ab"), "1.0.1", folder, false).orElseThrow();
        assertEquals(folder.resolve("Callsign-Setup-1.0.2.exe").toUri(), windows.installer());
    }

    @Test
    void waitsUntilTheWholeFileIsSynchronized(@TempDir Path folder) throws Exception {
        String sha256OfAbc = "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD"; // upper case: PowerShell
        var release = Updater.parse(published(sha256OfAbc), "1.0.1", folder, true).orElseThrow();
        assertFalse(Updater.complete(release)); // not there yet
        Path jar = folder.resolve("Callsign-1.0.2.jar");
        Files.writeString(jar, "ab");
        assertFalse(Updater.complete(release)); // only a part
        Files.writeString(jar, "abc");
        assertTrue(Updater.complete(release));
    }

    @Test
    void refusesADamagedFile(@TempDir Path folder) throws Exception {
        Files.writeString(folder.resolve("Callsign-1.0.2.jar"), "abc");
        var release = Updater.parse(published("00"), "1.0.1", folder, true).orElseThrow();
        assertThrows(IOException.class, () -> Updater.download(release, p -> { }));
    }

    @Test
    void ignoresAVersionThatIsNotJustNumbers(@TempDir Path folder) throws Exception { // it goes into paths and a script
        for (String tag : new String[] {"v9.9/../x", "v9.9 x", "v9.9;x", "v9.9'x", "v../9.9", "v9.9$(x)"}) {
            assertTrue(Updater.parse(release(tag, ""), "1.0.1", folder, true).isEmpty(), tag);
        }
    }

    @Test
    void reportsAFailedInstallationOnce(@TempDir Path dir) throws Exception {
        assertFalse(Updater.takeFailure(dir));
        Files.createFile(dir.resolve("failed")); // by install-mac.sh
        assertTrue(Updater.takeFailure(dir));
        assertFalse(Updater.takeFailure(dir));
    }
}
