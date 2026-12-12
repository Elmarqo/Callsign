package callsign.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import org.junit.jupiter.api.Test;

class AirlineDirectoryTest {
    private static AirlineDirectory dir() throws Exception {
        return AirlineDirectory.parse(new StringReader("""
                # comment
                icao,iata,name
                AAL,AA,American Airlines
                ENY,,Envoy Air
                BAW,BA,British Airways, the "flag" carrier
                """));
    }

    @Test
    void mapsCallsignToAirline() throws Exception {
        AirlineDirectory d = dir();
        assertEquals("American Airlines", d.airline("AAL1234").orElseThrow().name());
        assertEquals("British Airways, the \"flag\" carrier", d.airline("BAW12AB").orElseThrow().name());
    }

    @Test
    void noAirlineForNonAirlineCallsigns() throws Exception {
        AirlineDirectory d = dir();
        assertEquals("Envoy Air", d.airline("ENY3951").orElseThrow().name());
        assertTrue(d.airline("N300NJ").isEmpty()); // registration, not an airline callsign
        assertTrue(d.airline("XYZ123").isEmpty());
        assertTrue(d.airline(null).isEmpty());
    }

    @Test
    void bundledFileLoads() {
        assertEquals("AA", AirlineDirectory.bundled().airline("AAL1234").orElseThrow().iata());
    }
}
