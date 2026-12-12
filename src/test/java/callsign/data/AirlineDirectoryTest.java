package callsign.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    void mapsCallsignToAirlineAndFlightNumber() throws Exception {
        AirlineDirectory d = dir();
        assertEquals("American Airlines", d.airline("AAL1234").orElseThrow().name());
        assertEquals("AA1234", d.flightNumber("AAL1234"));
        assertEquals("AA123", d.flightNumber("AAL0123"));
        assertEquals("British Airways, the \"flag\" carrier", d.airline("BAW12AB").orElseThrow().name());
    }

    @Test
    void leavesFlightNumberEmptyWhenItCannotBeDerived() throws Exception {
        AirlineDirectory d = dir();
        assertEquals("Envoy Air", d.airline("ENY3951").orElseThrow().name());
        assertNull(d.flightNumber("ENY3951")); // no IATA code
        assertNull(d.flightNumber("BAW12AB")); // alphanumeric callsign is not the flight number
        assertTrue(d.airline("N300NJ").isEmpty()); // registration, not an airline callsign
        assertTrue(d.airline("XYZ123").isEmpty());
        assertTrue(d.airline(null).isEmpty());
        assertNull(d.flightNumber(null));
    }

    @Test
    void bundledFileLoads() {
        assertEquals("AA1234", AirlineDirectory.bundled().flightNumber("AAL1234"));
    }
}
