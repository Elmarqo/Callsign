package callsign.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import callsign.data.AircraftDatabase;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class OpenSkySourceTest {
    private static AircraftDatabase aircraft;

    @BeforeAll
    static void loadAircraft() throws Exception {
        try (Reader in = new InputStreamReader(
                OpenSkySourceTest.class.getResourceAsStream("/opensky/aircraft-database-sample.csv"),
                StandardCharsets.UTF_8)) {
            aircraft = AircraftDatabase.parse(in);
        }
    }

    @Test
    void parsesDeparturesAndFillsTypeFromAircraftDatabase() throws Exception {
        String json;
        try (InputStream in = OpenSkySourceTest.class.getResourceAsStream("/opensky/departures-KPHX.json")) {
            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        List<FlightRecord> flights = OpenSkySource.parseDepartures(json, aircraft);

        assertEquals(3, flights.size());
        assertEquals(new FlightRecord("AAL1234", "a4b1c2", "A321", "N155ZZ", "KPHX", "KORD",
                Instant.ofEpochSecond(1765324800), Instant.ofEpochSecond(1765335600)), flights.get(0));
        // trimmed callsign, unknown destination; an aircraft without a type is not kept, so no registration
        assertEquals(new FlightRecord("SWA77", "a0f3e1", null, null, "KPHX", null,
                Instant.ofEpochSecond(1765328400), Instant.ofEpochSecond(1765332000)), flights.get(1));
        // aircraft missing from the database: type stays unknown, flight is kept
        assertNull(flights.get(2).callsign());
        assertNull(flights.get(2).typeCode());
        assertNull(flights.get(2).registration());
    }

    @Test
    void destinationSameAsOriginIsUnknown() throws Exception {
        String json = "[{\"icao24\":\"a4b1c2\",\"callsign\":\"DAL999  \",\"estDepartureAirport\":\"KSEA\","
                + "\"estArrivalAirport\":\"KSEA\",\"firstSeen\":1765324800,\"lastSeen\":1765371600}]";
        assertNull(OpenSkySource.parseDepartures(json, aircraft).get(0).destination());
    }

    @Test
    void ourAirportsIdentBecomesIcaoCode() throws Exception {
        String json = "[{\"icao24\":\"a4b1c2\",\"callsign\":\"UAE500  \",\"estDepartureAirport\":\"OMDB\","
                + "\"estArrivalAirport\":\"IN-0276\",\"firstSeen\":1765324800,\"lastSeen\":1765335600}]";
        assertEquals("VANM", OpenSkySource.parseDepartures(json, aircraft).get(0).destination());
    }

    @Test
    void destinationOutsideAirportListIsUnknown() throws Exception {
        String json = "[{\"icao24\":\"a4b1c2\",\"callsign\":\"UAE322  \",\"estDepartureAirport\":\"OMDB\","
                + "\"estArrivalAirport\":\"KR-0299\",\"firstSeen\":1765324800,\"lastSeen\":1765335600}]";
        assertNull(OpenSkySource.parseDepartures(json, aircraft).get(0).destination());
    }

    @Test
    void arrivalsCheckTheOriginInsteadOfTheDestination() throws Exception {
        String json = "[{\"icao24\":\"a4b1c2\",\"callsign\":\"AAL1234 \",\"estDepartureAirport\":\"KORD\","
                + "\"estArrivalAirport\":\"KPHX\",\"firstSeen\":1765324800,\"lastSeen\":1765335600},"
                + "{\"icao24\":\"a4b1c2\",\"callsign\":\"DAL999  \",\"estDepartureAirport\":\"KPHX\","
                + "\"estArrivalAirport\":\"KPHX\",\"firstSeen\":1765324800,\"lastSeen\":1765371600},"
                + "{\"icao24\":\"a4b1c2\",\"callsign\":\"UAE322  \",\"estDepartureAirport\":\"KR-0299\","
                + "\"estArrivalAirport\":\"KPHX\",\"firstSeen\":1765324800,\"lastSeen\":1765335600}]";
        List<FlightRecord> flights = OpenSkySource.parseArrivals(json, aircraft);
        assertEquals("KORD", flights.get(0).origin());
        assertEquals("KPHX", flights.get(0).destination());
        assertNull(flights.get(1).origin()); // same as the queried airport
        assertEquals("KPHX", flights.get(1).destination());
        assertNull(flights.get(2).origin()); // not on the airport list
    }

    @Test
    void parsesEmptyArray() throws Exception {
        assertEquals(List.of(), OpenSkySource.parseDepartures("[]", aircraft));
    }
}
