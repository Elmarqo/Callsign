package callsign.data;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.StringReader;
import org.junit.jupiter.api.Test;

class AirportDirectoryTest {
    @Test
    void describesKnownAndUnknownAirports() throws Exception {
        AirportDirectory d = AirportDirectory.parse(new StringReader("""
                # comment
                icao,label
                LIRF,Rome–Fiumicino Leonardo da Vinci
                XXXX,Name, with comma
                """));
        assertEquals("LIRF – Rome–Fiumicino Leonardo da Vinci", d.describe("LIRF"));
        assertEquals("XXXX – Name, with comma", d.describe("XXXX"));
        assertEquals("ZZZZ", d.describe("ZZZZ"));
    }

    @Test
    void bundledListHasMajorAirports() {
        assertEquals("KPHX – Phoenix Sky Harbor", AirportDirectory.bundled().describe("KPHX"));
    }
}
