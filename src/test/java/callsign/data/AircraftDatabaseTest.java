package callsign.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import callsign.data.AircraftDatabase.Aircraft;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AircraftDatabaseTest {
    static AircraftDatabase sample() throws IOException {
        try (Reader in = new InputStreamReader(
                AircraftDatabaseTest.class.getResourceAsStream("/opensky/aircraft-database-sample.csv"),
                StandardCharsets.UTF_8)) {
            return AircraftDatabase.parse(in);
        }
    }

    @Test
    void looksUpTypeAndRegistrationCaseInsensitively() throws Exception {
        AircraftDatabase db = sample();
        assertEquals(Optional.of(new Aircraft("A321", "N155ZZ")), db.find("a4b1c2"));
        assertEquals(Optional.of(new Aircraft("A321", "N155ZZ")), db.find("A4B1C2"));
        // quoted field with '' and an embedded newline must not shift the columns
        assertEquals(Optional.of(new Aircraft("RV12", "N331ZZ")), db.find("a00adc"));
    }

    @Test
    void skipsRowsWithoutType() throws Exception {
        AircraftDatabase db = sample();
        assertTrue(db.find("000000").isEmpty());
        assertTrue(db.find("a0f3e1").isEmpty()); // registration only: its flights are never listed
        assertTrue(db.find("ffffff").isEmpty());
        assertTrue(db.find(null).isEmpty());
        assertEquals(2, db.size());
    }

    @Test
    void slimCopyKeepsTheSameAircraft(@TempDir Path dir) throws Exception {
        Path full = dir.resolve("full.csv");
        Path slim = dir.resolve("slim.csv");
        try (InputStream in = AircraftDatabaseTest.class.getResourceAsStream("/opensky/aircraft-database-sample.csv")) {
            Files.copy(in, full);
        }
        AircraftDatabase first = AircraftDatabase.load(full, slim);
        assertTrue(Files.exists(slim));
        Files.writeString(full, "not a csv"); // proves the second load reads only the slim copy
        Files.setLastModifiedTime(full, Files.getLastModifiedTime(slim));
        AircraftDatabase second = AircraftDatabase.load(full, slim);
        assertEquals(first.size(), second.size());
        assertEquals(Optional.of(new Aircraft("A321", "N155ZZ")), second.find("A4B1C2"));
        assertEquals(Optional.of(new Aircraft("RV12", "N331ZZ")), second.find("a00adc"));
    }

    @Test
    void newerFullDumpReplacesTheSlimCopy(@TempDir Path dir) throws Exception {
        Path full = dir.resolve("full.csv");
        Path slim = dir.resolve("slim.csv");
        Files.writeString(full, "'icao24','registration','typecode'\n'aaaaaa','N1ZZ','B738'\n");
        AircraftDatabase.load(full, slim);
        Files.writeString(full, "'icao24','registration','typecode'\n'bbbbbb','N2ZZ','A20N'\n"); // a new download
        Files.setLastModifiedTime(full, FileTime.from(Files.getLastModifiedTime(slim).toInstant().plusSeconds(60)));
        AircraftDatabase db = AircraftDatabase.load(full, slim);
        assertTrue(db.find("aaaaaa").isEmpty());
        assertEquals(Optional.of(new Aircraft("A20N", "N2ZZ")), db.find("bbbbbb"));
        assertEquals(Optional.of(new Aircraft("A20N", "N2ZZ")), AircraftDatabase.readSlim(Files.newBufferedReader(slim)).find("bbbbbb"));
    }

    @Test
    void slimValuesNeverBreakTheColumns(@TempDir Path dir) throws Exception {
        Path full = dir.resolve("full.csv");
        Path slim = dir.resolve("slim.csv");
        Files.writeString(full, "'icao24','registration','typecode'\n'cccccc','N3,Z\nZ','C172'\n");
        AircraftDatabase.load(full, slim);
        assertEquals(Optional.of(new Aircraft("C172", "N3 Z Z")),
                AircraftDatabase.readSlim(Files.newBufferedReader(slim)).find("cccccc"));
    }

    @Test
    void readsQuotedFieldsAndEscapes() throws Exception {
        Reader in = new StringReader("a,'b,c','d''e',\r\n'x\ny',z");
        assertEquals(List.of("a", "b,c", "d'e", ""), AircraftDatabase.readRecord(in));
        assertEquals(List.of("x\ny", "z"), AircraftDatabase.readRecord(in));
        assertEquals(null, AircraftDatabase.readRecord(in));
    }

    @Test
    void fixesA380TypeCode() throws Exception {
        AircraftDatabase db = AircraftDatabase.parse(new StringReader("'icao24','registration','typecode'\n'89abcd','A6-ZZZ','A380'\n"));
        assertEquals(Optional.of(new Aircraft("A388", "A6-ZZZ")), db.find("89abcd"));
    }

    @Test
    void stopsWhenTheThreadIsInterrupted() {
        Thread.currentThread().interrupt(); // what cancelling the loading task does
        try {
            assertThrows(InterruptedIOException.class, AircraftDatabaseTest::sample);
            assertThrows(InterruptedIOException.class, () -> AircraftDatabase.readSlim(
                    new BufferedReader(new StringReader("icao24,typecode,registration\naaaaaa,B738,N1ZZ\n"))));
        } finally {
            Thread.interrupted(); // clear the flag for the other tests
        }
    }

    @Test
    void damagedSlimCopyIsRebuiltFromTheFullDump(@TempDir Path dir) throws Exception {
        Path full = dir.resolve("full.csv");
        Path slim = dir.resolve("slim.csv");
        Files.writeString(full, "'icao24','registration','typecode'\n'aaaaaa','N1ZZ','B738'\n");
        Files.writeString(slim, "garbage\n");
        Files.setLastModifiedTime(slim, FileTime.from(Files.getLastModifiedTime(full).toInstant().plusSeconds(60)));
        assertEquals(Optional.of(new Aircraft("B738", "N1ZZ")), AircraftDatabase.load(full, slim).find("aaaaaa"));
        assertEquals(Optional.of(new Aircraft("B738", "N1ZZ")),
                AircraftDatabase.readSlim(Files.newBufferedReader(slim)).find("aaaaaa"));
    }

    @Test
    void slimCopyIsEnoughWithoutTheFullDump(@TempDir Path dir) throws Exception {
        Path full = dir.resolve("full.csv");
        Path slim = dir.resolve("slim.csv");
        Files.writeString(full, "'icao24','registration','typecode'\n'aaaaaa','N1ZZ','B738'\n");
        AircraftDatabase.load(full, slim);
        Files.delete(full);
        assertEquals(Optional.of(new Aircraft("B738", "N1ZZ")), AircraftDatabase.load(full, slim).find("aaaaaa"));
    }

    @Test
    void cancelledLoadFromFilesStopsAndKeepsTheSlimCopy(@TempDir Path dir) throws Exception {
        Path full = dir.resolve("full.csv");
        Path slim = dir.resolve("slim.csv");
        Files.writeString(full, "'icao24','registration','typecode'\n'aaaaaa','N1ZZ','B738'\n");
        AircraftDatabase.load(full, slim);
        String before = Files.readString(slim);
        Thread.currentThread().interrupt();
        try {
            assertThrows(IOException.class, () -> AircraftDatabase.load(full, slim));
        } finally {
            Thread.interrupted();
        }
        assertEquals(before, Files.readString(slim));
    }

    @Test
    void rejectsUnknownFormat() {
        assertThrows(IOException.class, () -> AircraftDatabase.parse(new StringReader("\"icao24\",\"model\"\n")));
    }
}
