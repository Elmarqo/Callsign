package callsign.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import org.junit.jupiter.api.Test;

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
        var r = Updater.parse(release("v1.0.2", url), "1.0.1", false).orElseThrow();
        assertEquals("1.0.2", r.version());
        assertEquals(URI.create(url), r.installer());
    }

    @Test
    void ignoresSameOrOlderRelease() throws Exception {
        assertTrue(Updater.parse(release("v1.0.1", ""), "1.0.1", false).isEmpty());
    }

    @Test
    void refusesInstallerFromElsewhere() throws Exception {
        var r = Updater.parse(release("v1.0.2", "https://example.com/Callsign-Setup-1.0.2.exe"), "1.0.1", false);
        assertNull(r.orElseThrow().installer()); // the tile then only opens the release page
        var file = Updater.parse(release("v1.0.2", "file:///C:/dev-updates/Callsign-Setup-1.0.2.exe"), "1.0.1", false);
        assertNull(file.orElseThrow().installer()); // local files only from update.source
        var local = Updater.parse(release("v1.0.2", "file:///C:/dev-updates/Callsign-Setup-1.0.2.exe"), "1.0.1", true);
        assertEquals("file", local.orElseThrow().installer().getScheme());
    }
}
