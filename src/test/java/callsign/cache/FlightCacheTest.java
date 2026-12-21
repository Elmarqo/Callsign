package callsign.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FlightCacheTest {
    private static final LocalDate SAVED = LocalDate.of(2026, 12, 20);

    @TempDir
    Path dir;

    private FlightCache savedOn20th() throws Exception {
        FlightCache cache = new FlightCache(dir);
        cache.write("WSSS", "departure", "[1]");
        Files.setLastModifiedTime(dir.resolve("WSSS-departure.json"),
                FileTime.from(SAVED.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant()));
        return cache;
    }

    @Test
    void usedUntilSevenDaysAfterTheQueryDay() throws Exception {
        FlightCache cache = savedOn20th();
        assertEquals(Optional.of("[1]"), cache.read("WSSS", "departure", LocalDate.of(2026, 12, 27)));
        assertEquals(Optional.empty(), cache.read("WSSS", "departure", LocalDate.of(2026, 12, 28)));
        assertEquals(Optional.empty(), cache.read("WSSS", "arrival", SAVED));
    }

    @Test
    void purgeDeletesOnlyOldFiles() throws Exception {
        FlightCache cache = savedOn20th();
        cache.purge(LocalDate.of(2026, 12, 27));
        assertTrue(Files.exists(dir.resolve("WSSS-departure.json")));
        cache.purge(LocalDate.of(2026, 12, 28));
        assertFalse(Files.exists(dir.resolve("WSSS-departure.json")));
    }

    @Test
    void purgeLeavesOtherFilesInTheFolderAlone() throws Exception {
        FlightCache cache = savedOn20th();
        FileTime old = Files.getLastModifiedTime(dir.resolve("WSSS-departure.json"));
        for (String name : new String[] {"notes.txt", "report.tmp", "KPHX-departure.json.bak"}) {
            Files.setLastModifiedTime(Files.writeString(dir.resolve(name), "x"), old);
        }
        Files.writeString(dir.resolve("write123.tmp"), "half");
        cache.purge(LocalDate.of(2026, 12, 28));
        assertFalse(Files.exists(dir.resolve("WSSS-departure.json")));
        assertFalse(Files.exists(dir.resolve("write123.tmp")));
        assertTrue(Files.exists(dir.resolve("notes.txt")));
        assertTrue(Files.exists(dir.resolve("report.tmp")));
        assertTrue(Files.exists(dir.resolve("KPHX-departure.json.bak")));
    }

    @Test
    void oddCodesAreNotCached() {
        FlightCache cache = new FlightCache(dir);
        cache.write("../X", "departure", "[1]");
        assertEquals(Optional.empty(), cache.read("../X", "departure", SAVED));
    }

    @Test
    void usesTheChosenFolderOnlyWhenItExists() {
        assertEquals(dir, FlightCache.dirFor(Optional.of(dir.toString())));
        assertFalse(FlightCache.chosenMissing(Optional.of(dir.toString())));
        String gone = dir.resolve("unplugged").toString();
        assertEquals(FlightCache.DEFAULT_DIR, FlightCache.dirFor(Optional.of(gone)));
        assertTrue(FlightCache.chosenMissing(Optional.of(gone)));
        assertEquals(FlightCache.DEFAULT_DIR, FlightCache.dirFor(Optional.empty()));
        assertFalse(FlightCache.chosenMissing(Optional.empty()));
    }
}
