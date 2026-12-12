package callsign.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class OpenSkySourceTest {
    @Test
    void parsesDeparturesTrimmingCallsignsAndKeepingNulls() throws Exception {
        String json;
        try (InputStream in = getClass().getResourceAsStream("/opensky/departures-KPHX.json")) {
            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        List<FlightRecord> flights = OpenSkySource.parseDepartures(json);

        assertEquals(3, flights.size());
        assertEquals(new FlightRecord("AAL1234", "a4b1c2", null, null, "KPHX", "KORD",
                Instant.ofEpochSecond(1765324800)), flights.get(0));
        assertEquals("SWA77", flights.get(1).callsign());
        assertNull(flights.get(1).destination());
        assertNull(flights.get(2).callsign());
    }

    @Test
    void parsesEmptyArray() throws Exception {
        assertEquals(List.of(), OpenSkySource.parseDepartures("[]"));
    }
}
