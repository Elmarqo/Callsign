package callsign.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import callsign.data.AircraftDatabase.Aircraft;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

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
        // registration without a type is kept
        assertEquals(Optional.of(new Aircraft(null, "N999XX")), db.find("a0f3e1"));
    }

    @Test
    void skipsRowsWithNeitherTypeNorRegistration() throws Exception {
        AircraftDatabase db = sample();
        assertTrue(db.find("000000").isEmpty());
        assertTrue(db.find("ffffff").isEmpty());
        assertTrue(db.find(null).isEmpty());
        assertEquals(3, db.size());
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
    void rejectsUnknownFormat() {
        assertThrows(IOException.class, () -> AircraftDatabase.parse(new StringReader("\"icao24\",\"model\"\n")));
    }
}
